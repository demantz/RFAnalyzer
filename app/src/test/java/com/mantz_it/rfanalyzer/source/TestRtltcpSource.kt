package com.mantz_it.rfanalyzer.source

import android.content.Context
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.Mockito.mock
import java.io.DataInputStream
import java.net.ServerSocket
import java.net.Socket
import java.nio.ByteBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.random.Random

/**
 * <h1>RF Analyzer - rtl_tcp Source Tests</h1>
 *
 * Module:      TestRtltcpSource.kt
 * Description: The rtl_tcp client against a fake server: handshake, the settings sent on connect,
 *              samples, commands, shutdown; the wait for a late, partial or missing header.
 *
 * @author Dennis Mantz
 * Copyright (C) 2026 Dennis Mantz
 * License: http://www.gnu.org/licenses/gpl.html GPL version 2 or higher
 */
class TestRtltcpSource {

    /**
     * Speaks rtl_tcp's server side: the 12-byte header (magic, tuner type, gain count) as
     * [sendHeader] writes it, then 5-byte commands in, samples out.
     */
    private class FakeRtlTcpServer(sendHeader: (Socket) -> Unit = { it.getOutputStream().write(HEADER) }) : AutoCloseable {
        val server = ServerSocket(0)
        val commands = LinkedBlockingQueue<Pair<Int, Int>>()
        @Volatile var client: Socket? = null
        private val connected = CountDownLatch(1)

        init {
            thread(isDaemon = true) {
                val socket = runCatching { server.accept() }.getOrNull() ?: return@thread
                client = socket
                runCatching { sendHeader(socket) }
                connected.countDown()
                val input = DataInputStream(socket.getInputStream())
                runCatching { while (true) commands.put(input.readUnsignedByte() to input.readInt()) }
            }
        }

        fun send(bytes: ByteArray) {
            assertTrue(connected.await(5, TimeUnit.SECONDS))
            client!!.getOutputStream().apply { write(bytes); flush() }
        }

        fun nextCommand(): Pair<Int, Int> = commands.poll(5, TimeUnit.SECONDS) ?: throw AssertionError("no command")

        override fun close() { client?.close(); server.close() }
    }

    companion object {
        /** rtl_tcp's header for an R820T with 29 gain steps. */
        val HEADER: ByteArray = ByteBuffer.allocate(12).put("RTL0".toByteArray()).putInt(5).putInt(29).array()
    }

    private var server = FakeRtlTcpServer()
    private val ready = CountDownLatch(1)
    private val errors = LinkedBlockingQueue<String>()
    private val information = LinkedBlockingQueue<String>()
    private val callback = object : IQSourceInterface.Callback {
        override fun onIQSourceReady(source: IQSourceInterface) { ready.countDown() }
        override fun onIQSourceError(source: IQSourceInterface, message: String) { errors.add(message) }
        override fun onIQSourceInformation(source: IQSourceInterface, message: String) { information.add(message) }
    }

    /** Replaces the default server with one that sends the header as [sendHeader] does. */
    private fun serverSendingHeader(sendHeader: (Socket) -> Unit) {
        server.close()
        server = FakeRtlTcpServer(sendHeader)
    }

    @After fun tearDown() = server.close()

    @Test
    fun connectsSendsItsSettingsStreamsAndShutsTheServerDown() {
        val source = RtltcpSource("127.0.0.1", server.server.localPort)
        source.frequency = 100_000_000L
        source.sampleRate = 1_024_000
        source.frequencyCorrection = 3
        assertTrue(source.open(mock(Context::class.java), callback))
        assertTrue(ready.await(5, TimeUnit.SECONDS))
        assertEquals("RTL-SDR (R820T) at 127.0.0.1:${server.server.localPort}", source.name)
        assertEquals(16384, source.packetSize)
        assertEquals(2, source.bytesPerSample)

        // what the client sends after connecting: frequency, rate, gain mode, gain, correction, AGC, direct sampling
        assertEquals(0x01 to 100_000_000, server.nextCommand())
        assertEquals(0x02 to 1_024_000, server.nextCommand())
        assertEquals(0x03 to 1, server.nextCommand())
        assertEquals(0x04 to 0, server.nextCommand())
        assertEquals(0x05 to 3, server.nextCommand())
        assertEquals(0x08 to 0, server.nextCommand())
        assertEquals(0x09 to 0, server.nextCommand())

        source.startSampling()
        val samples = Random(9).nextBytes(16384 * 3)
        server.send(samples)
        for (i in 0 until 3) {
            val packet = source.getPacket(2000)
            assertNotNull("packet $i", packet)
            assertArrayEquals(samples.copyOfRange(i * 16384, (i + 1) * 16384), packet)
            source.returnPacket(packet!!)
        }

        source.frequency = 145_000_000L
        assertEquals(0x01 to 145_000_000, server.nextCommand())
        source.gain = 197
        assertEquals(0x04 to 197, server.nextCommand())

        source.stopSampling() // with no samples arriving: no error
        assertTrue(source.close())
        assertEquals(0x7e to 0, server.nextCommand()) // the shutdown command
        assertEquals(emptyList<String>(), errors.toList())
    }

    /** Behind a QO-100 LNB (AnalyzerService.applyFrequency: the offset first, then the frequency). */
    @Test
    fun behindAConverterTheServerIsTunedToTheFrequencyMinusTheOffset() {
        val source = RtltcpSource("127.0.0.1", server.server.localPort)
        source.frequencyOffset = 9_750_000_000
        source.frequency = 10_489_500_000
        source.sampleRate = 1_024_000
        assertEquals(RtltcpSource.MIN_FREQUENCY + 9_750_000_000, source.minFrequency)
        assertEquals(RtltcpSource.MAX_FREQUENCY + 9_750_000_000, source.maxFrequency)
        assertTrue(source.open(mock(Context::class.java), callback))
        assertTrue(ready.await(5, TimeUnit.SECONDS))
        assertEquals(0x01 to 739_500_000, server.nextCommand())

        // a trimmed offset only relabels; the moved frequency (AppStateRepository) then tunes the same
        source.frequencyOffset = 9_749_990_000
        assertEquals(10_489_490_000L, source.frequency)
        source.frequency = 10_489_490_000
        while (true) {
            val command = server.nextCommand()
            if (command.first == 0x01) { assertEquals(0x01 to 739_500_000, command); break }
        }
        source.close()
    }

    @Test
    fun aNetworkStallLongerThanTheSocketTimeoutIsRiddenOut() {
        val source = RtltcpSource("127.0.0.1", server.server.localPort)
        source.sampleRate = 1_024_000
        source.open(mock(Context::class.java), callback)
        assertTrue(ready.await(5, TimeUnit.SECONDS))
        source.startSampling()
        server.send(ByteArray(16384) { 1 })
        assertNotNull(source.getPacket(2000)?.also { source.returnPacket(it) })
        Thread.sleep(2500) // 2.5 s without samples (the socket times out after 1 s)
        server.send(ByteArray(16384) { 2 })
        val after = source.getPacket(2000)
        assertNotNull("the stream goes on after the stall", after)
        assertEquals(2.toByte(), after!![0])
        assertEquals(emptyList<String>(), errors.toList())
        source.stopSampling()
        source.close()
    }

    @Test
    fun aServerThatIsntThereIsReported() {
        val port = ServerSocket(0).use { it.localPort } // nothing listens here any more
        val source = RtltcpSource("127.0.0.1", port)
        source.open(mock(Context::class.java), callback)
        assertEquals("Couldn't connect to rtl_tcp at 127.0.0.1:$port (connection refused)", errors.poll(10, TimeUnit.SECONDS))
        source.close()
    }

    @Test
    fun anUnknownHostIsReportedAtOnceNotAsATimeout() {
        val source = RtltcpSource("no-such-host.invalid", 1234)
        val startMs = System.currentTimeMillis()
        source.open(mock(Context::class.java), callback)
        assertEquals("Unknown host: no-such-host.invalid", errors.poll(10, TimeUnit.SECONDS))
        val tookMs = System.currentTimeMillis() - startMs
        assertTrue("reported after $tookMs ms", tookMs < 4000) // the connect timeout is 5 s
        source.close()
    }

    @Test
    fun aServerThatClosesWhileStreamingIsReportedAtOnce() {
        val source = RtltcpSource("127.0.0.1", server.server.localPort)
        source.sampleRate = 1_024_000
        source.open(mock(Context::class.java), callback)
        assertTrue(ready.await(5, TimeUnit.SECONDS))
        source.startSampling()
        server.send(ByteArray(16384))
        assertNotNull(source.getPacket(2000)?.also { source.returnPacket(it) })
        server.client!!.close()
        assertEquals("rtl_tcp at 127.0.0.1:${server.server.localPort} closed the connection", errors.poll(5, TimeUnit.SECONDS))
        source.stopSampling()
        source.close()
    }

    @Test
    fun aServerThatIsntRtlTcpIsReported() {
        // e.g. a web server on that port: its answer is no rtl_tcp header
        serverSendingHeader { it.getOutputStream().write("HTTP/1.1 400".toByteArray()) }
        val source = RtltcpSource("127.0.0.1", server.server.localPort)
        source.open(mock(Context::class.java), callback)
        assertEquals("127.0.0.1:${server.server.localPort} is not an rtl_tcp server, or one this app doesn't know (tuner type 49)",
            errors.poll(10, TimeUnit.SECONDS))
        source.close()
    }

    @Test
    fun aHeaderThatComesLateAndInPiecesIsWaitedFor() {
        // rtl_tcp 2.0.x sends its header only after a reverse DNS lookup of the client, which can
        // take seconds (GitHub issue #97: one second was the limit, "Read timed out")
        serverSendingHeader { socket ->
            val out = socket.getOutputStream()
            Thread.sleep(3500) // past the notice after 3 s
            out.write(HEADER, 0, 6); out.flush()
            Thread.sleep(100)
            out.write(HEADER, 6, 6); out.flush()
        }
        val source = RtltcpSource("127.0.0.1", server.server.localPort)
        source.sampleRate = 1_024_000
        assertTrue(source.open(mock(Context::class.java), callback))
        assertTrue(ready.await(10, TimeUnit.SECONDS))
        assertEquals("RTL-SDR (R820T) at 127.0.0.1:${server.server.localPort}", source.name)
        assertEquals(0x01 to 0, server.nextCommand()) // the settings follow as usual
        assertEquals(listOf("rtl_tcp at 127.0.0.1:${server.server.localPort} is slow to answer - waiting up to 30 s"),
            information.toList())
        assertEquals(emptyList<String>(), errors.toList())
        source.close()
    }

    @Test
    fun aQuickHeaderBringsNoNotice() {
        serverSendingHeader { socket -> Thread.sleep(1500); socket.getOutputStream().write(HEADER) }
        val source = RtltcpSource("127.0.0.1", server.server.localPort)
        source.open(mock(Context::class.java), callback)
        assertTrue(ready.await(10, TimeUnit.SECONDS))
        assertEquals(emptyList<String>(), information.toList())
        assertEquals(emptyList<String>(), errors.toList())
        source.close()
    }

    @Test
    fun noHeaderIsReportedAfterTheTimeout() {
        // rtl_tcp serves one client at a time: while another is connected, the next one's
        // connection is accepted by the system, but rtl_tcp says nothing
        serverSendingHeader { Thread.sleep(60_000) }
        val source = RtltcpSource("127.0.0.1", server.server.localPort)
        source.headerTimeoutMs = 2000
        val startMs = System.currentTimeMillis()
        source.open(mock(Context::class.java), callback)
        assertEquals("rtl_tcp at 127.0.0.1:${server.server.localPort} sent no device info within 2 s - is another client connected?",
            errors.poll(10, TimeUnit.SECONDS))
        val tookMs = System.currentTimeMillis() - startMs
        assertTrue("reported after $tookMs ms", tookMs in 2000..3500)
        assertEquals(1, ready.count)
        assertTrue(source.close())
        assertEquals(emptyList<String>(), errors.toList()) // reported once
    }

    @Test
    fun aStopEndsTheWaitForTheHeaderAtOnce() {
        serverSendingHeader { Thread.sleep(60_000) }
        val source = RtltcpSource("127.0.0.1", server.server.localPort)
        source.open(mock(Context::class.java), callback)
        Thread.sleep(1000)
        val startMs = System.currentTimeMillis()
        assertTrue(source.close())
        val tookMs = System.currentTimeMillis() - startMs
        assertTrue("close() took $tookMs ms", tookMs < 1000)
        assertNull(errors.poll(500, TimeUnit.MILLISECONDS))
        assertEquals(1, ready.count)
    }

    @Test
    fun aServerThatClosesBeforeTheHeaderIsReported() {
        serverSendingHeader { it.getOutputStream().write(HEADER, 0, 4); it.close() }
        val source = RtltcpSource("127.0.0.1", server.server.localPort)
        source.open(mock(Context::class.java), callback)
        assertEquals("rtl_tcp at 127.0.0.1:${server.server.localPort} closed the connection", errors.poll(10, TimeUnit.SECONDS))
        source.close()
    }
}
