package com.mantz_it.rfanalyzer

import android.content.Context
import android.os.Build
import android.util.Log
import java.io.BufferedWriter
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.io.OutputStreamWriter
import java.io.RandomAccessFile
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * <h1>RF Analyzer - Logcat Logger</h1>
 *
 * Module:      LogcatLogger.kt
 * Description: Writes the app's logcat into a file the user can share (Settings → Logging).
 *
 *  - It runs for the whole process while the setting is on (RFAnalyzerApplication), so it neither
 *    stops nor restarts when the service or the activity goes away.
 *  - A new process resumes after the last line in the file (logcat -T), so the lines a dying
 *    process could not write any more (its crash among them) follow at the next start, and none
 *    is written twice. The very first start writes logcat's whole buffer: the history from before
 *    logging was switched on.
 *  - A crash in a Java thread is written synchronously by the uncaught-exception handler, before
 *    the process dies.
 *  - At [ROTATE_AT_BYTES] the file becomes [previousLogfileName] and a new one starts: viewing,
 *    sharing and saving use both, oldest first.
 *
 * @author Dennis Mantz
 * Copyright (C) 2025 Dennis Mantz
 * License: http://www.gnu.org/licenses/gpl.html GPL version 2 or higher
 */
object LogcatLogger {
    private const val TAG = "LogcatLogger"
    const val logfileName = "rfanalyzer.log"
    /** The file before the last rotation. */
    const val previousLogfileName = "rfanalyzer.previous.log"
    internal const val ROTATE_AT_BYTES = 4L * 1024 * 1024
    /** The in-app viewer shows this many of the last lines. */
    const val VIEW_MAX_LINES = 20_000

    private val lock = ReentrantLock()
    // guarded by lock: a thread of an older generation stops writing
    private var generation = 0
    private var file: LogFile? = null
    private var process: Process? = null

    @Volatile
    var isLogging = false
        private set

    fun start(context: Context) {
        val dir = context.applicationContext.filesDir
        lock.withLock {
            if (isLogging) return
            isLogging = true
            val gen = ++generation
            Thread({ run(dir, gen) }, "LogcatLogger").apply { isDaemon = true }.start()
        }
    }

    fun stop() {
        lock.withLock {
            if (!isLogging) return
            isLogging = false
            generation++
            file?.let {
                it.write(banner("logging stopped"))
                it.close()
            }
            file = null
            process?.destroy()
            process = null
        }
        Log.i(TAG, "stop: logging stopped")
    }

    /** Installs the handler that writes a crash into the file before the process dies (a no-op
     *  while logging is off), then passes the crash on to the previous handler. */
    fun installCrashHandler() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            writeCrash(thread, throwable)
            previous?.uncaughtException(thread, throwable)
        }
    }

    private fun writeCrash(thread: Thread, throwable: Throwable) {
        try {
            // A dying process must not hang on a lock some other thread never gives back.
            if (!lock.tryLock(500, TimeUnit.MILLISECONDS)) return
            try {
                val f = file ?: return
                f.write("${timestamp(LocalDateTime.now())} ===== FATAL EXCEPTION in thread \"${thread.name}\" (pid ${android.os.Process.myPid()}) =====")
                throwable.stackTraceToString().lineSequence().forEach { f.write(it) }
                f.flush()
            } finally {
                lock.unlock()
            }
        } catch (_: Throwable) {
            // nothing may keep the previous handler from running
        }
    }

    private fun run(dir: File, gen: Int) {
        val logFile = LogFile(dir)
        val resume = resumePoint(logFile.current, ZoneId.systemDefault(), LocalDateTime.now())
        val command = mutableListOf("logcat", "-v", "threadtime", "-v", "year")
        if (resume != null) command += listOf("-T", resume.sinceArgument)
        val logcat = try {
            ProcessBuilder(command).redirectErrorStream(true).start()
        } catch (e: IOException) {
            Log.e(TAG, "run: cannot start logcat", e)
            lock.withLock { if (generation == gen) isLogging = false }
            return
        }
        lock.withLock {
            if (generation != gen) {
                logcat.destroy()
                return
            }
            if (!logFile.open()) {
                Log.e(TAG, "run: cannot open ${logFile.current} - logging stays off until the next start")
                logcat.destroy()
                isLogging = false
                return
            }
            logFile.write(banner(if (resume == null) "logging started (logcat's buffer follows: the history before this line)" else "logging started"))
            logFile.flush()
            file = logFile
            process = logcat
        }
        Log.i(TAG, "run: logging to ${logFile.current} (resuming after ${resume?.timestamp ?: "nothing: whole buffer"})")

        var skipping = resume != null
        var endedByItself = false
        try {
            logcat.inputStream.bufferedReader().use { reader ->
                while (true) {
                    val line = reader.readLine() ?: break
                    // logcat -T repeats the lines of the resume point's millisecond
                    if (skipping && resume != null) {
                        if (line.startsWith(resume.timestamp)) {
                            if (line in resume.lines) continue
                        } else if (TIMESTAMP.containsMatchIn(line)) {
                            skipping = false
                        }
                    }
                    val stillCurrent = lock.withLock {
                        if (generation == gen) {
                            logFile.write(line)
                            // reopening after a rotation failed (a full disk): nowhere to write to
                            if (!logFile.isOpen) throw IOException("the log file could not be reopened")
                            if (!reader.ready()) logFile.flush()
                            true
                        } else false
                    }
                    if (!stillCurrent) return
                }
                endedByItself = true
            }
        } catch (e: IOException) {
            endedByItself = true
            if (lock.withLock { generation == gen }) Log.w(TAG, "run: reading logcat failed: $e") // not a stop()
        } finally {
            if (endedByItself) lock.withLock {
                if (generation == gen) { // not a stop(): logcat ended by itself
                    logFile.write(banner("logcat ended unexpectedly - logging stopped"))
                    logFile.close()
                    file = null
                    process = null
                    isLogging = false
                }
            }
        }
    }

    // ---- the files ----

    /** Whether there is anything to view, share or save. */
    fun hasLog(dir: File): Boolean = logFiles(dir).any { it.length() > 0 }

    /** Writes the previous and the current log file into [out], oldest first, then [appendix]
     *  (e.g. the settings) under a banner. */
    fun exportTo(dir: File, out: OutputStream, appendix: List<String> = emptyList(), appendixTitle: String = "") {
        lock.withLock { file?.flush() }
        for (f in logFiles(dir)) f.inputStream().use { it.copyTo(out) }
        if (appendix.isNotEmpty()) {
            val text = buildString {
                append(banner(appendixTitle)).append('\n')
                appendix.forEach { append(it).append('\n') }
            }
            out.write(text.toByteArray(Charsets.UTF_8))
        }
    }

    /** The last [maxLines] lines of both files, oldest first, for the in-app viewer. */
    fun readTail(dir: File, maxLines: Int = VIEW_MAX_LINES): List<String> {
        lock.withLock { file?.flush() }
        val lines = ArrayDeque<String>(maxLines)
        for (f in logFiles(dir)) {
            f.bufferedReader().useLines { seq ->
                seq.forEach {
                    if (lines.size == maxLines) lines.removeFirst()
                    lines.addLast(it)
                }
            }
        }
        return lines.toList()
    }

    /** Deletes both files; while logging, the file starts over (the writer would otherwise go on
     *  writing into the deleted file). */
    fun clear(dir: File) {
        lock.withLock {
            val f = file
            if (f != null) {
                f.clear()
                f.write(banner("log cleared"))
                f.flush()
            } else {
                logFiles(dir).forEach { it.delete() }
            }
        }
    }

    private fun logFiles(dir: File) = listOf(File(dir, previousLogfileName), File(dir, logfileName)).filter { it.exists() }

    // A banner line starts with a timestamp like logcat's lines, so a later start resumes after it.
    private fun banner(what: String): String {
        val device = if (Build.MODEL?.startsWith(Build.MANUFACTURER ?: "", ignoreCase = true) == true) Build.MODEL
            else "${Build.MANUFACTURER} ${Build.MODEL}"
        return "${timestamp(LocalDateTime.now())} ===== $what: RF Analyzer ${BuildConfig.VERSION_NAME} " +
            "(${BuildConfig.VERSION_CODE}, ${BuildConfig.FLAVOR} ${BuildConfig.BUILD_TYPE}), $device, " +
            "Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT}), pid ${android.os.Process.myPid()} ====="
    }

    // ---- resuming after the last line written ----

    // logcat -v threadtime -v year writes "2026-12-06 14:38:39.139  1234  1250 I Tag: ..."; files of
    // 2.3 and older have -v time lines without the year ("12-06 14:38:39.139 I/Tag( 1234): ...").
    private val TIMESTAMP = Regex("""^(\d{4}-)?\d{2}-\d{2} \d{2}:\d{2}:\d{2}\.\d{3}""")
    private val WITH_YEAR = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS", Locale.ROOT)

    internal fun timestamp(time: LocalDateTime): String = time.format(WITH_YEAR)

    /** Where a new logcat resumes: the last timestamp in the file, and the lines written with it. */
    internal class ResumePoint(val timestamp: String, val epochMillis: Long, val lines: Set<String>) {
        /** logcat -T takes seconds.millis since the epoch: unlike a local time it is unambiguous. */
        val sinceArgument: String get() = String.format(Locale.ROOT, "%d.%03d", epochMillis / 1000, epochMillis % 1000)
    }

    internal fun resumePoint(file: File, zone: ZoneId, now: LocalDateTime): ResumePoint? {
        if (!file.exists() || file.length() == 0L) return null
        val tail = try { readLastLines(file, 64 * 1024) } catch (e: IOException) { return null }
        for (line in tail.asReversed()) {
            val stamp = TIMESTAMP.find(line)?.value ?: continue
            val time = try {
                if (stamp.length > 18) LocalDateTime.parse(stamp, WITH_YEAR)
                else LocalDateTime.parse("${now.year}-$stamp", WITH_YEAR).let { if (it.isAfter(now.plusDays(1))) it.minusYears(1) else it }
            } catch (e: DateTimeParseException) {
                continue
            }
            // The clock was set back: resume now instead of waiting for the old time to come again.
            val epochMillis = minOf(time.atZone(zone).toInstant().toEpochMilli(), now.atZone(zone).toInstant().toEpochMilli())
            return ResumePoint(stamp, epochMillis, tail.filter { it.startsWith(stamp) }.toSet())
        }
        return null
    }

    private fun readLastLines(file: File, maxBytes: Int): List<String> {
        RandomAccessFile(file, "r").use { raf ->
            val start = maxOf(0L, raf.length() - maxBytes)
            val bytes = ByteArray((raf.length() - start).toInt())
            raf.seek(start)
            raf.readFully(bytes)
            val lines = String(bytes, Charsets.UTF_8).split('\n')
            return (if (start > 0) lines.drop(1) else lines).filter { it.isNotEmpty() } // the first one may be cut
        }
    }
}

/** The log file and the previous one in [dir]: appends lines and rotates at [rotateAtBytes].
 *  Not thread-safe: LogcatLogger holds its lock. */
internal class LogFile(private val dir: File, private val rotateAtBytes: Long = LogcatLogger.ROTATE_AT_BYTES) {
    val current: File get() = File(dir, LogcatLogger.logfileName)
    val previous: File get() = File(dir, LogcatLogger.previousLogfileName)
    private var writer: BufferedWriter? = null
    private var bytes = 0L

    /** False after the file couldn't be opened: writes go nowhere. */
    val isOpen: Boolean get() = writer != null

    /** False when the file can't be opened (a full disk, a read-only file system). Never throws. */
    fun open(append: Boolean = true): Boolean {
        bytes = if (append) current.length() else 0L
        writer = try {
            BufferedWriter(OutputStreamWriter(FileOutputStream(current, append), Charsets.UTF_8), 64 * 1024)
        } catch (e: IOException) {
            null
        }
        return writer != null
    }

    fun write(line: String) {
        if (writer != null && bytes >= rotateAtBytes) rotate()
        val w = writer ?: return
        try {
            w.write(line)
            w.write('\n'.code)
        } catch (e: IOException) {
            return // a full disk: nothing to log it to
        }
        bytes += line.length + 1
    }

    fun flush() {
        try { writer?.flush() } catch (_: IOException) { }
    }

    fun close() {
        try { writer?.close() } catch (_: IOException) { }
        writer = null
    }

    private fun rotate() {
        close()
        previous.delete()
        if (current.length() > 2 * rotateAtBytes) keepTail(current, previous, rotateAtBytes) // a 100 MB file of 2.3
        else current.renameTo(previous)
        current.delete()
        open(append = false)
        write("${LogcatLogger.timestamp(LocalDateTime.now())} ===== continued from ${LogcatLogger.previousLogfileName} =====")
    }

    private fun keepTail(source: File, destination: File, byteCount: Long) {
        try {
            RandomAccessFile(source, "r").use { raf ->
                raf.seek(raf.length() - byteCount)
                raf.readLine() // the line it starts in is cut
                FileOutputStream(destination).use { out ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val n = raf.read(buffer)
                        if (n < 0) break
                        out.write(buffer, 0, n)
                    }
                }
            }
        } catch (_: IOException) {
        }
    }

    fun clear() {
        close()
        previous.delete()
        current.delete()
        open(append = false)
    }
}
