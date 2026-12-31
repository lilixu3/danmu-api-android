package com.example.danmuapiapp.data.service

import java.net.InetAddress
import java.net.ServerSocket
import kotlin.concurrent.thread
import org.junit.Assert.assertEquals
import org.junit.Test

class NodeRuntimeMonitorTest {
    @Test fun closedLocalPortIsDistinctFromAnUnrelatedHttpServer() {
        val closedPort = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }
        assertEquals(LocalPing.Unreachable, NodeRuntimeMonitor.ping(closedPort, 123))
        assertEquals(LocalPing.Unknown, probe("""{"pid":124,"active":true}"""))
    }

    @Test fun `screen off and idle probes reduce frequency`() {
        assertEquals(90_000L, nextProbeDelayMs(true, true))
        assertEquals(600_000L, nextProbeDelayMs(true, false))
        assertEquals(900_000L, nextProbeDelayMs(false, true))
        assertEquals(900_000L, nextProbeDelayMs(false, false))
    }

    @Test fun `crash loops back off up to sixteen minutes`() {
        assertEquals(listOf(1L, 2L, 4L, 8L, 16L, 16L), (1..6).map { recoveryCooldownMs(it) / 60_000L })
    }

    private fun probe(body: String, code: Int = 200): LocalPing {
        ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { server ->
            server.soTimeout = 3_000
            val responder = thread {
                server.accept().use { socket ->
                    val lines = socket.getInputStream().bufferedReader()
                    while (!lines.readLine().isNullOrEmpty()) { /* consume request headers */ }
                    socket.getOutputStream().write(("HTTP/1.1 $code Test\r\nContent-Length: ${body.length}\r\n" +
                        "Connection: close\r\n\r\n$body").toByteArray())
                }
            }
            return NodeRuntimeMonitor.ping(server.localPort, 123).also { responder.join(3_000L) }
        }
    }

    @Test fun `only matching PID and local ping response are accepted`() {
        assertEquals(LocalPing.Active, probe("""{"pid":123,"active":true}"""))
        assertEquals(LocalPing.Idle, probe("""{"pid":123,"active":false}"""))
        assertEquals(LocalPing.Unknown, probe("""{"pid":345,"active":true}"""))
        assertEquals(LocalPing.Unknown, probe("not json"))
        assertEquals(LocalPing.Unknown, probe("upstream unavailable", 503))
    }
}
