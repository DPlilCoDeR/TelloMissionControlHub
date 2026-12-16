package server

import client.BrokerConnection
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Timeout
import org.junit.jupiter.api.io.TempDir
import shared.Message
import java.io.File
import java.net.HttpURLConnection
import java.net.Socket
import java.net.URI
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Proves del sistema sencer: clients TLS, cua, dron fals per UDP i API HTTP. */
@Timeout(40)
class BrokerTest {

    @TempDir
    lateinit var folder: File

    private lateinit var broker: Broker
    private val tello: FakeTello = FakeTello {
        // Si el servidor no està engegat, enviem les dades a un port que ningú escolta.
        if (::broker.isInitialized) broker.telemetryPort.takeIf { it > 0 } ?: 9 else 9
    }
    private val clients = mutableListOf<TestClient>()

    private fun startBroker(sessionMillis: Long = 60_000, keepAliveMillis: Long = 10_000) {
        broker = Broker(
            BrokerConfig(
                droneHost = "127.0.0.1",
                commandPort = tello.port,
                localCommandPort = 0,
                telemetryPort = 0,
                tcpPort = 0,
                httpPort = 0,
                sessionMillis = sessionMillis,
                telemetryTimeoutMillis = 1_000,
                keepAliveMillis = keepAliveMillis,
                dataFolder = folder,
            ),
        )
        runBlocking { broker.start() }
    }

    @AfterEach
    fun cleanUp() {
        clients.forEach { it.close() }
        if (::broker.isInitialized) runBlocking { broker.stop() }
        tello.close()
    }

    private inner class TestClient(name: String) {
        private val connection = BrokerConnection("localhost", broker.tcpPort, File(folder, "server.cer"))
        private val messages = LinkedBlockingQueue<Message>()

        init {
            clients += this
            thread(isDaemon = true) {
                runCatching { while (true) messages += connection.receive() ?: break }
            }
            send("REGISTER:$name;PASSWORD:contra;senya")
            waitFor("AUTHENTICATED")
        }

        fun send(line: String) = connection.send(line)
        fun close() = connection.close()

        /** Espera un missatge del tipus indicat i descarta els anteriors. */
        fun waitFor(type: String, seconds: Long = 10): Message {
            val limit = System.nanoTime() + seconds * 1_000_000_000
            while (true) {
                val message = messages.poll(limit - System.nanoTime(), TimeUnit.NANOSECONDS)
                assertNotNull(message, "No ha arribat cap $type")
                if (message.type == type) return message
            }
        }

        fun takeControl(): String {
            send("REQUEST")
            return waitFor("TOKEN").value
        }
    }

    private fun http(path: String, method: String = "GET"): Pair<Int, String> {
        val connection = URI("http://localhost:${broker.httpPort}$path").toURL().openConnection() as HttpURLConnection
        connection.requestMethod = method
        val status = connection.responseCode
        val stream = if (status < 400) connection.inputStream else connection.errorStream
        return status to stream.bufferedReader().readText()
    }

    private fun waitUntil(what: String, condition: () -> Boolean) {
        val limit = System.nanoTime() + 10_000_000_000
        while (!condition()) {
            assertTrue(System.nanoTime() < limit, "No ha passat: $what")
            Thread.sleep(20)
        }
    }

    @Test
    fun `el pilot pot volar i l'ordre queda a l'historial`() {
        startBroker()
        val ana = TestClient("ana")
        val token = ana.takeControl()

        ana.send("COMMAND:takeoff;TOKEN:$token")
        assertEquals("ok", ana.waitFor("RESULT").extra)
        ana.send("COMMAND:up 50;TOKEN:$token")
        assertEquals("up 50", ana.waitFor("RESULT").value)

        val (status, body) = http("/api/v1/history")
        assertEquals(200, status)
        assertTrue("\"command\":\"up 50\"" in body)
        assertFalse(token in body)
    }

    @Test
    fun `sense torn o amb un token fals no s'envia res al dron`() {
        startBroker()
        val ana = TestClient("ana")
        val marc = TestClient("marc")
        val token = ana.takeControl()

        marc.send("COMMAND:takeoff;TOKEN:fals")
        marc.waitFor("ERROR")
        // Ni tan sols amb el token bo: és d'una altra connexió.
        marc.send("COMMAND:takeoff;TOKEN:$token")
        marc.waitFor("ERROR")
        ana.send("COMMAND:wifi nou contrasenya;TOKEN:$token")
        ana.waitFor("ERROR")

        assertEquals(listOf("command"), tello.received.toList())
    }

    @Test
    fun `la cua respecta l'ordre d'arribada`() {
        startBroker()
        val ana = TestClient("ana")
        val marc = TestClient("marc")
        val laia = TestClient("laia")
        val anaToken = ana.takeControl()
        marc.send("REQUEST")
        assertEquals("1", marc.waitFor("QUEUE").value)
        laia.send("REQUEST")
        assertEquals("2", laia.waitFor("QUEUE").value)

        val (_, body) = http("/api/v1/queue")
        assertTrue("\"pilot\":{\"username\":\"ana\"" in body, body)
        assertTrue("[{\"position\":1,\"username\":\"marc\"},{\"position\":2,\"username\":\"laia\"}]" in body, body)

        ana.send("RELEASE;TOKEN:$anaToken")
        ana.waitFor("REVOKED")
        assertNotEquals(anaToken, marc.waitFor("TOKEN").value)
        assertEquals("1", laia.waitFor("QUEUE").value)
    }

    @Test
    fun `quan s'esgota el temps el dron aterra i passa el seguent`() {
        startBroker(sessionMillis = 1_500)
        val ana = TestClient("ana")
        val marc = TestClient("marc")
        val token = ana.takeControl()
        marc.send("REQUEST")
        ana.send("COMMAND:takeoff;TOKEN:$token")

        assertEquals("Temps esgotat", ana.waitFor("REVOKED").value)
        marc.waitFor("TOKEN")
        assertEquals("land", tello.received.last())

        ana.send("COMMAND:up 50;TOKEN:$token")
        ana.waitFor("ERROR")
        assertFalse("up 50" in tello.received)
    }

    @Test
    fun `si el pilot es desconnecta el dron aterra`() {
        startBroker()
        val ana = TestClient("ana")
        val token = ana.takeControl()
        ana.send("COMMAND:takeoff;TOKEN:$token")
        ana.waitFor("RESULT")

        ana.close()
        waitUntil("aterrar") { "land" in tello.received }
    }

    @Test
    fun `si es perd la telemetria el watchdog fa aterrar el dron`() {
        startBroker()
        val ana = TestClient("ana")
        ana.waitFor("TELEMETRY")
        val token = ana.takeControl()
        ana.send("COMMAND:takeoff;TOKEN:$token")
        ana.waitFor("RESULT")

        tello.sendsTelemetry = false
        assertTrue("comunicació" in ana.waitFor("REVOKED").value)
        waitUntil("aterrar") { "land" in tello.received }
    }

    @Test
    fun `emergency no espera que acabi l'ordre anterior`() {
        startBroker()
        tello.moveMillis = 5_000
        val ana = TestClient("ana")
        val token = ana.takeControl()
        ana.send("COMMAND:up 50;TOKEN:$token")
        waitUntil("rebre up") { "up 50" in tello.received }

        ana.send("COMMAND:emergency;TOKEN:$token")
        assertEquals("emergency", ana.waitFor("RESULT", seconds = 2).value)
    }

    @Test
    fun `si el pilot no fa res es manté el dron a l'aire`() {
        startBroker(keepAliveMillis = 500)
        val ana = TestClient("ana")
        val token = ana.takeControl()
        ana.send("COMMAND:takeoff;TOKEN:$token")
        ana.waitFor("RESULT")
        // Una consulta és la d'abans d'enlairar-se; la resta, per mantenir-lo a l'aire.
        waitUntil("mantenir el vol") { tello.received.count { it == "battery?" } >= 3 }
    }

    @Test
    fun `no s'enlaira amb poca bateria`() {
        startBroker()
        tello.battery = 10
        val ana = TestClient("ana")
        val token = ana.takeControl()
        ana.send("COMMAND:takeoff;TOKEN:$token")
        assertTrue("10%" in ana.waitFor("ERROR").value)
        assertFalse("takeoff" in tello.received)
    }

    @Test
    fun `tothom rep telemetria i l'API la mostra`() {
        startBroker()
        val ana = TestClient("ana")
        val marc = TestClient("marc")
        assertTrue("\"battery\":87" in ana.waitFor("TELEMETRY").value)
        assertTrue("\"battery\":87" in marc.waitFor("TELEMETRY").value)

        val (status, body) = http("/api/v1/telemetry")
        assertEquals(200, status)
        assertTrue("\"temperature\":{\"low\":60,\"high\":63}" in body, body)
    }

    @Test
    fun `l'API respon segons el contracte`() {
        tello.sendsTelemetry = false
        startBroker()
        assertEquals(200 to "{\"pilot\":null,\"waiting\":[]}", http("/api/v1/queue"))
        assertEquals(200 to "[]", http("/api/v1/history"))
        assertEquals(503, http("/api/v1/telemetry").first)
        assertEquals(405, http("/api/v1/queue", "DELETE").first)
        assertEquals(404, http("/api/v1/queue/res").first)
    }

    @Test
    fun `un client sense xifrar no pot entrar`() {
        startBroker()
        Socket("localhost", broker.tcpPort).use { socket ->
            socket.soTimeout = 5_000
            socket.getOutputStream().write("REGISTER:ana;PASSWORD:contrasenya\n".toByteArray())
            val answer = runCatching { socket.getInputStream().readBytes().decodeToString() }.getOrDefault("")
            assertFalse("AUTHENTICATED" in answer)
        }
        assertFalse(File(folder, "users.json").exists())
    }

    @Test
    fun `en aturar el servidor el dron aterra`() {
        startBroker()
        val ana = TestClient("ana")
        val token = ana.takeControl()
        ana.send("COMMAND:takeoff;TOKEN:$token")
        ana.waitFor("RESULT")
        runBlocking { broker.stop() }
        assertEquals("land", tello.received.last())
    }
}
