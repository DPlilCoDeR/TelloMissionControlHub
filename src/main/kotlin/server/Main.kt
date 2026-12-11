package server

import
import kotlinx.coroutines.runBlocking

fun main () = runBlocking {
    println("iniciando server")

    val detector = DronDetector()
    val isReal = detector.isDronAvailable()

    val mode = if (isReal) OPERATION.REAL else OPERATION.SIMULATION

    when (mode) {
        OPERATION.REAL -> {
            println("Dron detectado en: ${Constant.IP}")
            println("Activando modo REAL")
        }
        OPERATION.SIMULATION -> {}
    }
}