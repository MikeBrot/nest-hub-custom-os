package de.mikebrot.nesthubos

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlin.io.path.createTempDirectory

class NestHubCoreTest {

    @Test
    fun testCastV2ProtoRoundTripAndFraming() {
        val payload = JSONObject()
            .put("url", "http://192.168.178.10:8765/")
            .put("force", true)
            .put("reload", false)
            .put("reload_time", 0)
            .toString()

        val original = CastV2Message(
            protocolVersion = CastV2Proto.PROTOCOL_VERSION_CASTV2_1_0,
            sourceId = "sender-0",
            destinationId = "dashcast-transport-1",
            namespace = NestHubCastClient.NS_DASHCAST,
            payloadType = CastV2Proto.PAYLOAD_TYPE_STRING,
            payloadUtf8 = payload,
        )

        val baos = ByteArrayOutputStream()
        CastV2Proto.writeFramed(DataOutputStream(baos), original)
        val decoded = CastV2Proto.readFramed(DataInputStream(ByteArrayInputStream(baos.toByteArray())))

        assertEquals(original.protocolVersion, decoded.protocolVersion)
        assertEquals(original.sourceId, decoded.sourceId)
        assertEquals(original.destinationId, decoded.destinationId)
        assertEquals(original.namespace, decoded.namespace)
        assertEquals(original.payloadType, decoded.payloadType)
        assertEquals(original.payloadUtf8, decoded.payloadUtf8)
    }

    @Test
    fun testDebugLogStorePersistsAndNotifies() {
        val dir = createTempDirectory("nesthub-log-test").toFile()
        try {
            val store = DebugLogStore(File(dir, "debug.log"))
            val received = mutableListOf<String>()
            store.addListener { received.add(it) }

            store.log("DashCast gestartet", "INFO", "CAST")
            assertEquals(1, received.size)
            assertTrue(received[0].contains("DashCast gestartet"))
            assertEquals(1, store.readRecent().size)

            store.clear()
            assertTrue(store.readRecent().isEmpty())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun testDashHubHttpServerLiveEndpoints() {
        val dir = createTempDirectory("nesthub-http-test").toFile()
        val store = DebugLogStore(File(dir, "debug.log"))
        val server = DashHubHttpServer(store)
        server.title = "Android DashHub Test"
        server.start(0)
        try {
            val base = "http://127.0.0.1:${server.boundPort}"

            val htmlConn = URL("$base/").openConnection() as HttpURLConnection
            assertEquals(200, htmlConn.responseCode)
            val html = htmlConn.inputStream.bufferedReader().readText()
            assertTrue(html.contains("Android DashHub Test"))
            assertTrue(html.contains("LIVE DASHHUB"))

            val statsConn = URL("$base/api/stats").openConnection() as HttpURLConnection
            assertEquals(200, statsConn.responseCode)
            val stats = JSONObject(statsConn.inputStream.bufferedReader().readText())
            assertTrue(stats.has("time"))
            assertTrue(stats.has("lan_ip"))

            val healthConn = URL("$base/health").openConnection() as HttpURLConnection
            assertEquals(200, healthConn.responseCode)
            val health = JSONObject(healthConn.inputStream.bufferedReader().readText())
            assertEquals("ok", health.getString("status"))
        } finally {
            server.stop()
            dir.deleteRecursively()
        }
    }
}
