

object Constants {

    const val IP = "192.168.10.1"

    const val CMD_PORT = 8889

    const val STATE_PORT = "8890"

    const val TCP_PORT = "9999"

    const val HTTP_PORT = "8080"

    const val DETECTION_TIMEOUT_MS = 2000L

    const val SDK_COMMAND = "command"

    const val OK_RESPONSE = "ok"

    const val PILOT_SESSION_TIMEOUT_MS = 60_000L

    const val WATCHDOG_INTERVAL_MS = 5_000L

    const val KEYSTORE_PATH = "keystore.jks"

    const val KEYSTORE_PASSWORD = "tello1234"

    const val USERS_FILE_PATH = "users.json"

    const val API_PATH = "api/v1"

    const val API_QUEUE_PATH = "$API_PATH/queue"

    const val API_HISTORY_PATH = "$API_PATH/history"

    const val API_TELEMETRY_PATH = "$API_PATH/telemetry"

    val SIMULATOR_COMMAND = listOf("python3", "simulator/tello_simulator.py")

    const val SIMULATOR_INTERVAL_MS = 5_000L
}