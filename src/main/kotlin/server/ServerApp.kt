package server

import kotlinx.coroutines.runBlocking
import java.io.IOException
import kotlin.system.exitProcess

/**
 * Engega el servidor. Es pot indicar la IP del dron com a argument.
 *
 * La detecció automàtica i el llançament del simulador s'han de connectar aquí:
 * només cal decidir quina IP es passa a [BrokerConfig].
 */
fun main(args: Array<String>) {
    val config = args.firstOrNull()?.let { BrokerConfig(droneHost = it) } ?: BrokerConfig()
    try {
        val broker = Broker(config)
        // S'executa en tancar el programa, també amb Ctrl+C.
        Runtime.getRuntime().addShutdownHook(Thread { runBlocking { broker.stop() } })

        log("Connectant amb el dron a ${config.droneHost}...")
        runBlocking { broker.start() }
    } catch (e: IOException) {
        log("No s'ha pogut engegar: ${e.message}")
        exitProcess(1)
    }
    Thread.currentThread().join()
}
