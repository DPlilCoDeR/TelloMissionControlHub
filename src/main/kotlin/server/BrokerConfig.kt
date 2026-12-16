package server

import java.io.File

/** Configuració del servidor. Als tests es canvien els ports i els temps. */
data class BrokerConfig(
    val droneHost: String = "192.168.10.1",
    val commandPort: Int = 8889,
    val telemetryPort: Int = 8890,
    val tcpPort: Int = 9999,
    val httpPort: Int = 8080,
    val sessionMillis: Long = 60_000,
    val telemetryTimeoutMillis: Long = 5_000,
    val keepAliveMillis: Long = 10_000,
    val dataFolder: File = File("."),
)
