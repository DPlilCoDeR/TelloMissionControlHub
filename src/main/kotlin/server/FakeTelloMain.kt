package server

/**
 * Punt d'entrada per executar el simulador com a procés separat.
 * Args: [commandPort] [telemetryPort]
 */
fun main(args: Array<String>) {
    val commandPort = args.getOrNull(0)?.toIntOrNull() ?: 8889
    val telemetryPort = args.getOrNull(1)?.toIntOrNull() ?: 8890
    val tello = TelloSimulator(commandPort, telemetryPort)
    println("Dron fals engegat (cmd:$commandPort, tel:$telemetryPort)")
    var shown = 0
    Runtime.getRuntime().addShutdownHook(Thread { tello.close() })
    while (true) {
        while (shown < tello.received.size) {
            println("Rebut: ${tello.received[shown++]}")
        }
        Thread.sleep(100)
    }
}
