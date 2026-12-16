package server

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Servidor central: uneix el dron, la cua de torns, els clients TCP i l'API HTTP.
 *
 * Qui el crea decideix a quin dron es connecta, al real o al simulador, segons
 * [BrokerConfig.droneHost].
 */
class Broker(private val config: BrokerConfig) {

    // SupervisorJob: si falla la corrutina d'un client, les altres continuen.
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    // Cada client ocupa fins a dos fils (llegir i escriure), separats de la resta del servidor.
    private val clientThreads = Dispatchers.IO.limitedParallelism(MAX_CLIENTS * 2)

    private val drone = DroneClient(config.droneHost, config.commandPort, config.localCommandPort)
    private val telemetry = TelemetryReceiver(config.droneHost, config.telemetryPort)
    private val history = CommandHistory()
    private val users = UserStore(File(config.dataFolder, "users.json"))
    private val turns = TurnManager(config.sessionMillis, ::landDrone)
    private val api = ApiServer(config.httpPort, turns, history, telemetry)
    private val serverSocket = TlsConfig(config.dataFolder).createServerSocket(config.tcpPort)
    private val sessions = ConcurrentHashMap.newKeySet<ClientSession>()
    private val stopped = AtomicBoolean(false)

    val tcpPort: Int get() = serverSocket.localPort
    val httpPort: Int get() = api.localPort
    val telemetryPort: Int get() = telemetry.localPort

    /** Entra en mode SDK i engega totes les parts del servidor. */
    suspend fun start() {
        connectDrone()
        scope.launch { telemetry.run() }
        scope.launch { turns.run() }
        scope.launch { watchdog() }
        scope.launch { keepAlive() }
        scope.launch(Dispatchers.IO) { acceptClients() }
        api.start()
        log("Servidor a punt. TCP/TLS: $tcpPort, HTTP: $httpPort")
    }

    private suspend fun connectDrone() {
        repeat(CONNECT_ATTEMPTS) {
            if (drone.execute("command") == "ok") return
            delay(500)
        }
        throw IOException("El dron no respon a ${config.droneHost}:${config.commandPort}")
    }

    private fun acceptClients() {
        while (true) {
            val socket = try {
                serverSocket.accept()
            } catch (e: IOException) {
                if (serverSocket.isClosed) return
                log("Error acceptant un client: ${e.message}")
                continue
            }
            if (sessions.size >= MAX_CLIENTS) {
                socket.close()
                continue
            }
            val session = ClientSession(socket, users, turns, drone, telemetry, history)
            sessions += session
            scope.launch(clientThreads) {
                try {
                    session.run()
                } finally {
                    sessions -= session
                }
            }
        }
    }

    /** Si el dron vola i deixa d'enviar telemetria, acaba el torn. Això el fa aterrar. */
    private suspend fun watchdog() {
        while (true) {
            delay(CHECK_INTERVAL_MS)
            val silence = telemetry.millisSinceLast() ?: continue
            if (drone.isFlying && silence > config.telemetryTimeoutMillis) {
                turns.endCurrentTurn("S'ha perdut la comunicació amb el dron")
            }
        }
    }

    /**
     * El Tello aterra sol si passa 15 segons sense ordres. Mentre hi ha un pilot,
     * preguntem la bateria perquè es mantingui a l'aire.
     */
    private suspend fun keepAlive() {
        while (true) {
            delay(CHECK_INTERVAL_MS)
            val idleMillis = (System.nanoTime() - drone.lastCommandNanos) / 1_000_000
            if (drone.isFlying && idleMillis > config.keepAliveMillis && turns.hasPilot()) {
                drone.execute("battery?")
            }
        }
    }

    private suspend fun landDrone() {
        val wasFlying = drone.isFlying
        val landed = drone.landIfFlying()
        if (!landed) log("El dron no confirma l'aterratge. Sense ordres, hauria d'aterrar sol en 15 segons.")
        else if (wasFlying) log("Dron a terra")
    }

    /** Aterra el dron i tanca-ho tot. Es pot cridar més d'un cop. */
    suspend fun stop() {
        if (!stopped.compareAndSet(false, true)) return
        log("Aturant el servidor...")
        serverSocket.close()
        turns.endCurrentTurn("El servidor s'atura")
        landDrone()
        sessions.forEach { it.close() }
        api.close()
        telemetry.close()
        scope.cancel()
        drone.close()
    }

    private companion object {
        const val MAX_CLIENTS = 50
        const val CONNECT_ATTEMPTS = 3
        const val CHECK_INTERVAL_MS = 500L
    }
}
