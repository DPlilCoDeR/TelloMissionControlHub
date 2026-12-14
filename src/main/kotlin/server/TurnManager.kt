package server

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import java.util.UUID

/** Client que pot demanar torn. Aquestes funcions no poden bloquejar. */
interface TurnClient {
    val username: String
    fun onPosition(position: Int)
    fun onTurnStarted(token: String, seconds: Long)
    fun onTurnEnded(reason: String)
}

@Serializable
data class PilotStatus(val username: String, val secondsRemaining: Long)

@Serializable
data class WaitingStatus(val position: Int, val username: String)

@Serializable
data class QueueStatus(val pilot: PilotStatus?, val waiting: List<WaitingStatus>)

/**
 * Reparteix el control del dron per ordre d'arribada (FIFO).
 *
 * El Mutex protegeix [current] i [waiting], que fan servir moltes corrutines alhora.
 *
 * @param landDrone s'executa en acabar cada torn, abans de donar el control al següent.
 */
class TurnManager(
    private val sessionMillis: Long,
    private val landDrone: suspend () -> Unit,
) {
    private class Turn(val client: TurnClient, val token: String, val endNanos: Long) {
        /** Es completa amb el motiu quan el torn acaba abans de temps. */
        val ended = CompletableDeferred<String>()

        fun remainingMillis() = ((endNanos - System.nanoTime()) / 1_000_000).coerceAtLeast(0)
        fun isActive() = !ended.isCompleted && remainingMillis() > 0
    }

    private val mutex = Mutex()
    private val waiting = ArrayDeque<TurnClient>()
    private var current: Turn? = null

    /** Desperta [run] quan arriba algú i la cua estava buida. */
    private val arrivals = Channel<Unit>(Channel.CONFLATED)

    /** Bucle principal: dona un torn, espera que acabi, aterra el dron i passa al següent. */
    suspend fun run() {
        while (true) {
            val turn = startNextTurn()
            if (turn == null) {
                arrivals.receive() // Suspèn la corrutina sense ocupar cap fil.
                continue
            }
            val reason = withTimeoutOrNull(sessionMillis) { turn.ended.await() } ?: "Temps esgotat"

            mutex.withLock { current = null } // Des d'aquí el token ja no val.
            turn.client.onTurnEnded(reason)
            log("Final del torn de ${turn.client.username}: $reason")
            landDrone()
        }
    }

    private suspend fun startNextTurn(): Turn? = mutex.withLock {
        val client = waiting.removeFirstOrNull() ?: return null
        val turn = Turn(
            client = client,
            token = UUID.randomUUID().toString(),
            endNanos = System.nanoTime() + sessionMillis * 1_000_000,
        )
        current = turn
        log("Comença el torn de ${client.username}")
        client.onTurnStarted(turn.token, sessionMillis / 1000)
        notifyPositions()
        turn
    }

    /** Posa el client a la cua. Retorna false si aquest usuari ja hi és o ja pilota. */
    suspend fun request(client: TurnClient): Boolean = mutex.withLock {
        val alreadyIn = current?.client?.username == client.username ||
            waiting.any { it.username == client.username }
        if (alreadyIn) return false

        waiting.addLast(client)
        client.onPosition(waiting.size)
        arrivals.trySend(Unit)
        true
    }

    /** El token ha de ser el del torn actual i l'ha d'enviar el mateix client que el va rebre. */
    suspend fun isPilot(client: TurnClient, token: String): Boolean = mutex.withLock {
        findTurn(client, token) != null
    }

    /** El pilot deixa el control voluntàriament. */
    suspend fun release(client: TurnClient, token: String): Boolean = mutex.withLock {
        findTurn(client, token)?.ended?.complete("Control alliberat") ?: false
    }

    private fun findTurn(client: TurnClient, token: String): Turn? =
        current?.takeIf { it.client === client && it.token == token && it.isActive() }

    /** El client s'ha desconnectat: surt de la cua o perd el torn. */
    suspend fun leave(client: TurnClient) {
        mutex.withLock {
            if (waiting.remove(client)) notifyPositions()
            if (current?.client === client) current?.ended?.complete("Pilot desconnectat")
        }
    }

    /** Acaba el torn actual, per exemple si es perd la comunicació amb el dron. */
    suspend fun endCurrentTurn(reason: String) {
        mutex.withLock { current?.ended?.complete(reason) }
    }

    suspend fun hasPilot(): Boolean = mutex.withLock { current?.isActive() == true }

    suspend fun status(): QueueStatus = mutex.withLock {
        QueueStatus(
            pilot = current?.let { PilotStatus(it.client.username, it.remainingMillis() / 1000) },
            waiting = waiting.mapIndexed { index, client -> WaitingStatus(index + 1, client.username) },
        )
    }

    private fun notifyPositions() =
        waiting.forEachIndexed { index, client -> client.onPosition(index + 1) }
}
