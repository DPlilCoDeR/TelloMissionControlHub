import kotlinx.coroutines.runBlocking
import server.DronDetector


fun main() = runBlocking {

    println("Buscando dron ${Constants.IP}:${Constants.CMD_PORT}")
    val detector = DronDetector()
    val isRealDron = detector.isDronAvailable()

    val mode = if (isRealDron) OperationMode.REAL else OperationMode.SIMULATION

    when (mode){
        OperationMode.REAL -> {
            println("Dron detectado: ${Constants.IP}:${Constants.CMD_PORT}")
            println("activando MODO PILOTO");
        }
        OperationMode.SIMULATION -> {
            print("No se detecto dron en la red")
            println("activando MODO SIMULACION")
        }
    }

    Thread.currentThread().join()
}