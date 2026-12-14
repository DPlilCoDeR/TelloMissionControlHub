package client

import kotlinx.serialization.json.Json
import shared.Message
import shared.Telemetry
import java.io.File
import java.io.IOException
import kotlin.concurrent.thread
import kotlin.system.exitProcess

private const val HELP = """
  torn                 demana el control del dron
  deixar               allibera el control
  takeoff, land        enlairar-se i aterrar
  up 50, forward 100   també down, left, right i back (20-500 cm)
  cw 90, ccw 90        girar (1-360 graus)
  flip l               tombarella: l, r, f o b
  stop                 quedar-se quiet
  emergency            PARA ELS MOTORS: el dron cau
  tele                 mostra o amaga la telemetria
  ajuda, sortir"""

/** Client de consola. Arguments opcionals: servidor, port i fitxer del certificat. */
fun main(args: Array<String>) {
    val host = args.getOrElse(0) { "localhost" }
    val port = args.getOrElse(1) { "9999" }.toIntOrNull() ?: 9999
    val certificate = File(args.getOrElse(2) { "server.cer" })

    if (!certificate.exists()) {
        println("No trobo ${certificate.absolutePath}. Copia-hi el server.cer del servidor.")
        exitProcess(1)
    }
    try {
        BrokerConnection(host, port, certificate).use { ConsoleClient(it).run() }
    } catch (e: IOException) {
        println("Error de connexió: ${e.message}")
        exitProcess(1)
    }
}

class ConsoleClient(private val connection: BrokerConnection) {

    // Els modifica un fil i els llegeix un altre: el del teclat i el que escolta el servidor.
    @Volatile private var token: String? = null
    @Volatile private var showTelemetry = true
    private var lastTelemetryPrint = 0L

    fun run() {
        if (!login()) return
        println(HELP)
        thread(isDaemon = true) { listen() }

        while (true) {
            val line = readlnOrNull()?.trim()?.lowercase() ?: break
            when (line) {
                "" -> continue
                "torn" -> connection.send("REQUEST")
                "deixar" -> withToken { connection.send("RELEASE;TOKEN:$it") }
                "tele" -> showTelemetry = !showTelemetry
                "ajuda" -> println(HELP)
                "sortir" -> break
                else -> withToken { connection.send("COMMAND:$line;TOKEN:$it") }
            }
        }
        connection.send("QUIT")
    }

    private fun withToken(action: (String) -> Unit) {
        val current = token
        if (current == null) println("No tens el control. Escriu 'torn' per demanar-lo.")
        else action(current)
    }

    private fun login(): Boolean {
        connection.receive() ?: return false // Salutació del servidor.
        while (true) {
            print("Vols (e)ntrar o (r)egistrar-te? ")
            val option = readlnOrNull()?.trim()?.lowercase() ?: return false
            val type = if (option == "r") "REGISTER" else "LOGIN"
            print("Usuari: ")
            val username = readlnOrNull()?.trim() ?: return false
            val password = readPassword() ?: return false

            connection.send("$type:$username;PASSWORD:$password")
            val reply = connection.receive() ?: return false
            if (reply.type == "AUTHENTICATED") {
                println("Hola, ${reply.value}!")
                return true
            }
            println("Error: ${reply.value}")
        }
    }

    /** A un terminal, la contrasenya no es veu mentre s'escriu. */
    private fun readPassword(): String? {
        // Des de Java 22, console() també existeix quan l'entrada no és un terminal.
        val console = System.console()
        if (console != null) return console.readPassword("Contrasenya: ")?.let { String(it) }
        print("Contrasenya: ")
        return readlnOrNull()
    }

    private fun listen() {
        try {
            while (true) show(connection.receive() ?: break)
        } catch (_: IOException) {
            // La connexió s'ha tancat.
        }
        println("Connexió tancada.")
        exitProcess(0)
    }

    private fun show(message: Message) {
        when (message.type) {
            "QUEUE" -> println("Ets a la cua, posició ${message.value}.")
            "TOKEN" -> {
                token = message.value
                println(">>> TENS EL CONTROL durant ${message.extra} segons.")
            }
            "REVOKED" -> {
                token = null
                println("<<< Ja no tens el control: ${message.value}.")
            }
            "RESULT" -> println("${message.value} -> ${message.extra}")
            "ERROR" -> println("Error: ${message.value}")
            "TELEMETRY" -> showTelemetry(message.value)
            else -> println(message.value)
        }
    }

    /** El dron envia dades molts cops per segon; les mostrem cada 3 segons. */
    private fun showTelemetry(text: String) {
        val now = System.currentTimeMillis()
        if (!showTelemetry || now - lastTelemetryPrint < 3_000) return
        lastTelemetryPrint = now
        val data = Json.decodeFromString<Telemetry>(text)
        println(
            "[dron] bateria ${data.battery}% | alçada ${data.height} cm | " +
                "${data.temperature.low}-${data.temperature.high} °C",
        )
    }
}
