package com.mantz_it.rfanalyzer.source

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import com.mantz_it.rfanalyzer.ui.tabs.FilesourceFileFormat
import com.mantz_it.rfanalyzer.util.LogPrivacy
import com.mantz_it.rfanalyzer_ipc.SamplePacket
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream
import java.util.Locale
import kotlin.math.min

/**
 * <h1>RF Analyzer - File Source of IQ samples</h1>
 *
 * Module:      FileIQSource.kt
 * Description: Plays an IQ recording (a file or a content Uri) as if it were received: packets of
 *              1/20 s (at most MAX_PACKET_SAMPLES), paced in real time, stamped with the
 *              recording's start time plus their place in the file. Optionally starts over at
 *              the end (repeat).
 *
 * @author Dennis Mantz
 * Copyright (C) 2025 Dennis Mantz
 * License: http://www.gnu.org/licenses/gpl.html GPL version 2 or higher
 */
class FileIQSource : IQSourceInterface {
    private var callback: IQSourceInterface.Callback? = null
    private var uri: Uri? = null
    private var contentResolver: ContentResolver? = null
    private var inputStream: BufferedInputStream? = null
    private var buffer = ByteArray(0)
    private var fileSampleRate = 1_000_000
    private var fileFrequency = 1L
    private var recordingStartTimestamp = 0L // UTC time (ms) of the file's first sample
    private var iqConverter: IQConverter? = null
    private var startTime = 0L               // System.nanoTime() when sampling started
    private var bytesRead = 0L               // bytes read since sampling started
    private var filePosition = 0L            // byte offset in the file of the next read
    private var packetFilePosition = 0L      // byte offset in the file of the packet in the buffer
    // The end (or a file too short to play) is reported once: the Scheduler asks again until the
    // stop it causes arrives.
    @Volatile private var ended = false
    private var lastTooSlowLogMs = 0L        // the "too slow for the sample rate" log line, at most every 5 s
    private var tooSlowLogsSuppressed = 0

    /** Starts over at the end of the file. */
    var isRepeat = false

    /** The sample encoding of the file. */
    var fileFormat: FilesourceFileFormat = FilesourceFileFormat.RTLSDR
        set(value) {
            field = value
            val converter = when (value) {
                FilesourceFileFormat.HACKRF -> Signed8BitIQConverter()
                FilesourceFileFormat.RTLSDR -> Unsigned8BitIQConverter()
                FilesourceFileFormat.AIRSPY, FilesourceFileFormat.HYDRASDR -> Signed16BitIQConverter()
                FilesourceFileFormat.AIRSPYHF -> Float32IQConverter()
            }
            converter.frequency = fileFrequency
            converter.sampleRate = fileSampleRate
            iqConverter?.close() // free the old converter's native resources
            iqConverter = converter
        }

    /**
     * @param recordingStartTimestamp UTC time (ms) at which the file's first sample was received:
     *                                packets are stamped with it plus their position in the file
     */
    fun init(uri: Uri, contentResolver: ContentResolver, sampleRate: Int, frequency: Long, repeat: Boolean,
             fileFormat: FilesourceFileFormat, recordingStartTimestamp: Long): Boolean {
        this.uri = uri
        this.contentResolver = contentResolver
        this.isRepeat = repeat
        this.fileSampleRate = sampleRate
        this.fileFrequency = frequency
        this.fileFormat = fileFormat
        this.recordingStartTimestamp = recordingStartTimestamp
        // The rate comes from the user or the file's name: one beyond any source would size the
        // buffers to an overflowing (negative) or exhausting length.
        if (sampleRate !in 1..MAX_SAMPLE_RATE) {
            initError = "Sample rate $sampleRate Sps is not supported (at most ${MAX_SAMPLE_RATE / 1_000_000} MSps)"
            return false
        }
        initError = null
        this.packetSize = (sampleRate / 20).coerceIn(1, MAX_PACKET_SAMPLES) * bytesPerSample // 20 packets per second, or more
        this.buffer = ByteArray(packetSize)
        return true
    }

    /** Why [init] refused its parameters; reported by [open], when the callback is known. */
    private var initError: String? = null

    private fun reportError(msg: String) {
        callback?.onIQSourceError(this, msg) ?: Log.e(LOGTAG, "Callback is null when reporting Error ($msg)")
    }

    private fun openFile(): Boolean {
        val uri = uri ?: return false
        return try {
            val stream: InputStream = if (uri.scheme == "content")
                contentResolver?.openInputStream(uri) ?: throw IOException("no stream for $uri")
            else
                FileInputStream(uri.path ?: throw IOException("no file path in $uri")) // a recording of the app's own
            inputStream = BufferedInputStream(stream)
            true
        } catch (e: IOException) {
            Log.e(LOGTAG, "openFile: Error while opening file: $e")
            reportError("Error while opening file: ${e.message}")
            false
        } catch (e: RuntimeException) {
            // SecurityException, or whatever the file's provider throws
            Log.e(LOGTAG, "openFile: ${e.javaClass.simpleName}: ${e.message}")
            reportError("Error while opening file: ${e.message}")
            false
        }
    }

    override fun open(context: Context, callback: IQSourceInterface.Callback): Boolean {
        this.callback = callback // before reporting: reportError() only logs without it
        initError?.let { reportError(it); return false }
        if (uri == null || contentResolver == null) {
            Log.e(LOGTAG, "open: Error: Uri or contentResolver are null")
            reportError("Error: File Source not correctly initialized")
            return false
        }
        filePosition = 0
        if (!openFile()) return false
        val size = fileSize()
        Log.i(LOGTAG, "open: ${LogPrivacy.uri(uri, filename)}, " +
                (if (size != null) String.format(Locale.ROOT, "%.1f MB (%.1f s)", size / 1e6, size.toDouble() / bytesPerSample / fileSampleRate) else "size unknown") +
                ", format $fileFormat ($bytesPerSample bytes per sample), $fileSampleRate Sps, $fileFrequency Hz, repeat ${if (isRepeat) "on" else "off"}")
        callback.onIQSourceReady(this)
        return true
    }

    /** The file's size in bytes, null if its provider doesn't say. */
    private fun fileSize(): Long? {
        val uri = uri ?: return null
        return try {
            if (uri.scheme != "content") uri.path?.let { File(it).length() }
            else contentResolver?.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { cursor ->
                val index = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (index != -1 && cursor.moveToFirst() && !cursor.isNull(index)) cursor.getLong(index) else null
            }
        } catch (e: RuntimeException) {
            null
        }
    }

    // Open while there is a stream (not by available(): that is 0 at the end of the file and for
    // content streams that don't know their size).
    override fun isOpen(): Boolean = inputStream != null

    override fun close(): Boolean {
        iqConverter?.close()
        return try {
            inputStream?.close()
            true
        } catch (e: IOException) {
            Log.e(LOGTAG, "close: Error while closing file: $e")
            reportError("Unexpected error while closing file: ${e.message}")
            false
        }
    }

    override val name: String
        get() = filename?.let { "IQ-File: $it" } ?: "IQ-File (uninitialized)"

    /** The file name of the recording, null if unknown. */
    val filename: String?
        get() {
            val uri = uri ?: return null
            val resolver = contentResolver
            if (uri.scheme != "content" || resolver == null) return uri.lastPathSegment
            // Also read while reporting that the file could not be opened, so a file that is gone
            // (empty cursor) or no longer accessible must not throw here.
            return try {
                resolver.query(uri, null, null, null, null)?.use { cursor ->
                    val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (nameIndex != -1 && cursor.moveToFirst()) cursor.getString(nameIndex) else null
                }
            } catch (e: RuntimeException) {
                Log.e(LOGTAG, "filename: Cannot query file name: $e")
                null
            }
        }

    // Set by the app at every start like any source's: a file keeps its own (not an error).
    override var sampleRate: Int
        get() = fileSampleRate
        set(value) { if (value != fileSampleRate) Log.d(LOGTAG, "sampleRate: a file plays at its own rate ($fileSampleRate, not $value)") }

    override var frequency: Long
        get() = fileFrequency
        set(value) { if (value != fileFrequency) Log.d(LOGTAG, "frequency: a file stays at its own frequency ($fileFrequency, not $value)") }

    override val maxFrequency: Long get() = fileFrequency

    override val minFrequency: Long get() = fileFrequency

    override val supportedSampleRates: IntArray get() = intArrayOf(fileSampleRate)

    override var packetSize: Int = 0
        private set

    override val bytesPerSample: Int get() = fileFormat.bytesPerSample

    override fun getPacket(timeout: Int): ByteArray? {
        val stream = inputStream ?: return null
        if (ended) {
            try { Thread.sleep(min(timeout.toLong(), 100L)) } catch (_: InterruptedException) {}
            return null
        }
        var packet: ByteArray? = null
        try {
            if (readFully(stream, buffer) == buffer.size) {
                bytesRead += buffer.size
                packetFilePosition = filePosition
                filePosition += buffer.size
                packet = buffer
            } else if (isRepeat) {
                // rewind and try again:
                Log.i(LOGTAG, "getPacket: End of File after $filePosition bytes - from the start")
                stream.close()
                if (!openFile()) {
                    Log.e(LOGTAG, "getPacket: Error while reopening file.")
                    reportError("Error while re-opening file")
                    return null
                }
                if (readFully(inputStream!!, buffer) == buffer.size) {
                    bytesRead += buffer.size
                    packetFilePosition = 0
                    filePosition = buffer.size.toLong()
                    packet = buffer
                } else {
                    // shorter than one packet: rewinding again on every call would only spin
                    Log.e(LOGTAG, "getPacket: the file holds less than one packet ($packetSize bytes)")
                    ended = true
                    reportError("The file is too short to play (less than ${packetSize / bytesPerSample} samples)")
                    return null
                }
            } else {
                Log.i(LOGTAG, "getPacket: End of File after $filePosition bytes " +
                        "(${String.format(Locale.ROOT, "%.1f", filePosition.toDouble() / bytesPerSample / fileSampleRate)} s of signal)")
                ended = true
                reportError(END_OF_FILE)
                return null
            }

            // Simulate sample rate of real hardware:
            val timePerSample = 1_000_000_000.0 / fileSampleRate
            val expectedTime = startTime + (timePerSample * bytesRead / bytesPerSample).toLong()
            val sleep = min(expectedTime - System.nanoTime(), timeout * 1_000_000L)
            if (sleep > 0) {
                Thread.sleep(sleep / 1_000_000, (sleep % 1_000_000).toInt())
            } else if (System.currentTimeMillis() - lastTooSlowLogMs > 5000) {
                Log.w(LOGTAG, "getPacket: Too slow for the sample rate! sleep=$sleep (bytesRead: $bytesRead) [suppressed log lines: $tooSlowLogsSuppressed]")
                tooSlowLogsSuppressed = 0
                lastTooSlowLogMs = System.currentTimeMillis()
            } else {
                tooSlowLogsSuppressed++
            }
        } catch (e: IOException) {
            Log.e(LOGTAG, "getPacket: Error while reading from file: $e")
            reportError("Unexpected error while reading file: ${e.message}")
        } catch (e: InterruptedException) {
            Log.w(LOGTAG, "getPacket: Interrupted while sleeping!")
        }
        return packet
    }

    override fun returnPacket(buffer: ByteArray) {
        // one buffer, refilled by the next getPacket()
    }

    override fun startSampling() {
        startTime = System.nanoTime()
        bytesRead = 0
        ended = false
    }

    override fun stopSampling() {
        // nothing to do here...
    }

    override fun fillPacketIntoInterleavedBuffer(packet: ByteArray, interleavedBuffer: FloatArray): Boolean =
        iqConverter?.fillPacketIntoInterleavedBuffer(packet, interleavedBuffer) ?: false

    override fun mixPacketIntoSamplePacket(packet: ByteArray, samplePacket: SamplePacket, channelFrequency: Long): Int =
        restamp(samplePacket, iqConverter?.mixPacketIntoSamplePacket(packet, samplePacket, channelFrequency) ?: 0)

    /** The packet's samples were received at the recording's start plus their position in the file (not when they are played). */
    private fun restamp(samplePacket: SamplePacket, appended: Int): Int {
        val bytesPerSample = bytesPerSample
        if (appended > 0 && bytesPerSample > 0 && fileSampleRate > 0)
            IQConverter.stampFromSource(samplePacket, appended,
                recordingStartTimestamp + packetFilePosition / bytesPerSample * 1000 / fileSampleRate)
        return appended
    }

    companion object {
        private const val LOGTAG = "FileIQSource"

        /** The error that ends a file's playback (not a failure: AnalyzerService logs it as INFO). */
        const val END_OF_FILE = "End of File"

        /** The fastest rate a file is played at - that of the fastest source (HackRF, 20 MSps). */
        const val MAX_SAMPLE_RATE = 20_000_000L

        /**
         * The most samples in one packet: that of the RTL-SDR and HackRF drivers (262144 bytes of
         * 8-bit IQ). Every sample buffer of the analyzer is sized by the source's packet: with
         * 1/20 s at 20 MSps (1 M samples) it took 290 MB of heap instead of 90 MB (with WFM).
         */
        const val MAX_PACKET_SAMPLES = 131_072

        /**
         * Reads until buffer is full or the stream ends. A single read() may return fewer bytes
         * without being at the end (BufferedInputStream stops when available() is 0, e.g. for a
         * pipe- or network-backed content provider); only a short count from here means end of file.
         */
        internal fun readFully(stream: InputStream, buffer: ByteArray): Int {
            var total = 0
            while (total < buffer.size) {
                val n = stream.read(buffer, total, buffer.size - total)
                if (n < 0) break
                total += n
            }
            return total
        }
    }
}
