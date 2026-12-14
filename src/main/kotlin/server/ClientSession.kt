package server

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import shared.Message
import java.io.IOException
import java.net.Socket

/** Atén un client connectat per TCP/TLS: primer l'autentica i després en llegeix els missatges. */
class ClientSession(
    private val socket: Socket,
    private val users: UserStore,
    private val turns: TurnManager,
    private val drone: DroneClient,
    private val telemetry: TelemetryReceiver,
    private val history: CommandHistory,
) : TurnClient {

    override var username = ""
        private set

    private val reader = socket.getInputStream().bufferedReader()

    /** Missatges pendents d'enviar. Així un client lent no frena el gestor de torns. */
    private val outgoing = Channel<String>(OUTGOING_CAPACITY)

    suspend fun run() = coroutineScope {
        val writer = launch { writeMessages() }
        try {
            socket.soTimeout = LOGIN_TIMEOUT_MS
            if (authenticate()) {
                socket.soTimeout = 0
                log("$username s'ha connectat")
                launch { sendTelemetry() }
                readMessages()
            }
        } catch (_: IOException) {
            // El client ha tancat la connexió o no ha entrat a temps.
        } finally {
            // NonCancellable: encara que el servidor s'estigui aturant, cal sortir de la cua.
            withContext(NonCancellable) { turns.leave(this@ClientSession) }
            if (username.isNotEmpty()) log("$username s'ha desconnectat")
            outgoing.close()
            withContext(NonCancellable) { writer.join() } // Acaba d'enviar el que quedi.
            close()
            coroutineContext.cancelChildren()
        }
    }

    private fun authenticate(): Boolean {
        send("INFO:Benvingut. Cal registrar-se o entrar.")
        repeat(MAX_LOGIN_ATTEMPTS) {
            val message = Message.parse(reader.readLine() ?: return false)
            when (message.type) {
                "REGISTER" -> {
                    val error = register(message.value, message.extra)
                    if (error == null) return accept(message.value)
                    send("ERROR:$error")
                }
                "LOGIN" -> {
                    if (users.authenticate(message.value, message.extra)) return accept(message.value)
                    // No diem si ha fallat el nom o la contrasenya per no donar pistes.
                    send("ERROR:Usuari o contrasenya incorrectes")
                }
                else -> send("ERROR:Primer cal entrar")
            }
        }
        return false
    }

    private fun register(name: String, password: String): String? = try {
        if (users.register(name, password)) null else "Aquest nom ja existeix"
    } catch (e: IllegalArgumentException) {
        e.message
    }

    private fun accept(name: String): Boolean {
        username = name
        send("AUTHENTICATED:$name")
        return true
    }

    private suspend fun CoroutineScope.readMessages() {
        while (true) {
            val message = Message.parse(reader.readLine() ?: return)
            when (message.type) {
                "REQUEST" ->
                    if (!turns.request(this@ClientSession)) send("ERROR:Ja ets a la cua o ja pilotes")
                "RELEASE" ->
                    if (!turns.release(this@ClientSession, message.extra)) send("ERROR:$INVALID_TOKEN")
                // En una corrutina a part, per poder llegir un 'emergency' mentre el dron es mou.
                // UNDISPATCHED manté l'ordre d'arribada.
                "COMMAND" ->
                    launch(start = CoroutineStart.UNDISPATCHED) { execute(message.value, message.extra) }
                "QUIT" -> return
                else -> send("ERROR:Missatge desconegut")
            }
        }
    }

    private suspend fun execute(command: String, token: String) {
        // Primer el token: qui no pilota no pot enviar res.
        if (!turns.isPilot(this, token)) return send("ERROR:$INVALID_TOKEN")
        CommandValidator.validate(command)?.let { return send("ERROR:$it") }

        val result = try {
            if (command == "emergency" || command == "stop") drone.executeUrgent(command)
            else drone.execute(command) { turns.isPilot(this, token) }
        } catch (e: CommandRejectedException) {
            return send("ERROR:${e.message}")
        }
        history.add(username, command, result)
        log("$username: $command -> $result")
        send("RESULT:$command;RESPONSE:$result")
    }

    private suspend fun sendTelemetry() {
        telemetry.updates.collect {
            // Si el client va lent, aquesta dada es descarta: aviat n'arribarà una altra.
            outgoing.trySend("TELEMETRY:" + Json.encodeToString(it))
        }
    }

    private suspend fun writeMessages() {
        try {
            val output = socket.getOutputStream()
            for (line in outgoing) {
                output.write((line + "\n").toByteArray())
                output.flush()
            }
        } catch (_: IOException) {
            close()
        }
    }

    private fun send(line: String) {
        // Si no hi caben missatges importants, el client no respon i el desconnectem.
        val result = outgoing.trySend(line)
        if (result.isFailure && !result.isClosed) close()
    }

    override fun onPosition(position: Int) = send("QUEUE:$position")
    override fun onTurnStarted(token: String, seconds: Long) = send("TOKEN:$token;SECONDS:$seconds")
    override fun onTurnEnded(reason: String) = send("REVOKED:$reason")

    fun close() {
        try {
            socket.close()
        } catch (_: IOException) {
            // Ja estava tancat.
        }
    }

    private companion object {
        const val LOGIN_TIMEOUT_MS = 60_000
        const val MAX_LOGIN_ATTEMPTS = 5
        const val OUTGOING_CAPACITY = 200
        const val INVALID_TOKEN = "Token no vàlid o caducat"
    }
}
