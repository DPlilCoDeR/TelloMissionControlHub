package server

import kotlinx.coroutines.runBlocking
import java.io.IOException
import kotlin.system.exitProcess

private const val REAL_DRONE_IP = "192.168.10.1"
private const val SIMULATOR_IP = "127.0.0.1"
private const val COMMAND_PORT = 8889
private const val TELEMETRY_PORT = 8890
private const val LOCAL_COMMAND_PORT = 9000 // sempre el mateix: el Tello només respon a un port

/**
 * Engega el servidor. Si es passa una IP com a argument, s'usa directament.
 * Si no, intenta detectar un Tello real; si no respon, arrenca el simulador local.
 */
fun main(args: Array<String>) {
    val manualHost = args.firstOrNull()
    val simulator = if (manualHost == null && !DronDetector.isDronAvailable(REAL_DRONE_IP, COMMAND_PORT, localPort = LOCAL_COMMAND_PORT)) {
        log("No s'ha detectat cap dron real. Arrencant simulador local...")
        TelloSimulatorProcess().also { it.start(COMMAND_PORT, TELEMETRY_PORT) }
    } else {
        null
    }

    val droneHost = manualHost ?: if (simulator != null) SIMULATOR_IP else REAL_DRONE_IP
    val config = BrokerConfig(droneHost = droneHost, localCommandPort = LOCAL_COMMAND_PORT)

    try {
        val broker = Broker(config)
        // IMPORTANT: primer aturar el broker (aterra el dron) i DESPRÉS tancar el simulador.
        Runtime.getRuntime().addShutdownHook(Thread {
            try {
                runBlocking { broker.stop() }
            } finally {
                simulator?.close()
            }
        })

        log("Connectant amb el dron a ${config.droneHost}...")
        runBlocking { broker.start() }
        log("Mode: ${if (simulator != null) "SIMULADOR" else "DRON REAL"} (${config.droneHost})")
    } catch (e: IOException) {
        simulator?.close()
        log("No s'ha pogut engegar: ${e.message}")
        exitProcess(1)
    }
    Thread.currentThread().join()
}
