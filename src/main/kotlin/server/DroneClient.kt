package server

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketTimeoutException

/** L'ordre no s'ha enviat al dron: el torn s'ha acabat o no és segur fer-la. */
class CommandRejectedException(message: String) : Exception(message)

/**
 * Envia ordres al dron per UDP i n'espera la resposta.
 *
 * El dron només atén una ordre alhora. El Mutex evita que dues ordres es barregin.
 * El patró està basat en l'exemple del professor: https://github.com/osorcom/DronUDP
 */
class DroneClient(host: String, private val port: Int, localPort: Int = 0) : Closeable {

    private val address = InetAddress.getByName(host)

    // Un únic socket per a tot: el Tello només respon al primer port local que li parla.
    private val socket = DatagramSocket(localPort)
    private val mutex = Mutex()

    /** Cert des que s'intenta enlairar fins que es confirma l'aterratge. */
    @Volatile
    var isFlying = false
        private set

    /** Moment de l'última ordre enviada, segons el rellotge intern de la JVM. */
    @Volatile
    var lastCommandNanos = System.nanoTime()
        private set

    /**
     * Envia una ordre i retorna la resposta del dron, o "timeout" si no contesta.
     *
     * [isAuthorized] es comprova quan ja tenim el Mutex. Si es comprovés abans, el torn
     * podria caducar mentre l'ordre fa cua i s'enviaria igualment.
     */
    suspend fun execute(command: String, isAuthorized: suspend () -> Boolean = { true }): String =
        mutex.withLock {
            if (!isAuthorized()) throw CommandRejectedException("Token no vàlid o caducat")

            if (command == "takeoff") {
                checkBattery()
                isFlying = true
            }
            val response = exchange(socket, command)
            if (command == "takeoff" && response.startsWith("error")) isFlying = false
            if (command == "land" && response == "ok") isFlying = false
            response
        }

    /** Aterra si el dron vola. Es fa servir en acabar cada torn i en tancar el servidor. */
    suspend fun landIfFlying(): Boolean = mutex.withLock {
        repeat(LAND_ATTEMPTS) {
            if (!isFlying) return true
            if (exchange(socket, "land") == "ok") isFlying = false
        }
        !isFlying
    }

    /**
     * Ordres que no poden esperar ('emergency' i 'stop').
     *
     * Han de sortir pel MATEIX socket: el Tello ignora qualsevol altre port local.
     * Si no hi ha cap ordre en curs, s'envia i s'espera la resposta com sempre.
     * Si n'hi ha una esperant resposta, s'envia igualment sense esperar: la resposta
     * la recollirà l'ordre en curs i les que arribin tard es descarten a la següent.
     */
    suspend fun executeUrgent(command: String): String {
        if (mutex.tryLock()) {
            try {
                val response = exchange(socket, command)
                if (command == "emergency" && response == "ok") isFlying = false
                return response
            } finally {
                mutex.unlock()
            }
        }
        withContext(Dispatchers.IO) {
            val data = command.toByteArray()
            socket.send(DatagramPacket(data, data.size, address, port))
        }
        lastCommandNanos = System.nanoTime()
        if (command == "emergency") isFlying = false
        return "enviat"
    }

    private suspend fun checkBattery() {
        val battery = exchange(socket, "battery?").toIntOrNull()
            ?: throw CommandRejectedException("No s'ha pogut llegir la bateria")
        if (battery < MIN_BATTERY) {
            throw CommandRejectedException("Bateria massa baixa per enlairar-se: $battery%")
        }
    }

    private suspend fun exchange(socket: DatagramSocket, command: String): String =
        withContext(Dispatchers.IO) {
            try {
                discardLateResponses(socket)
                val data = command.toByteArray()
                socket.send(DatagramPacket(data, data.size, address, port))
                lastCommandNanos = System.nanoTime()
                val isQuick = command.endsWith("?") || command == "command"
                receive(socket, if (isQuick) QUICK_TIMEOUT_MS else ACTION_TIMEOUT_MS).lowercase()
            } catch (_: SocketTimeoutException) {
                "timeout"
            } catch (e: IOException) {
                "error de xarxa: ${e.message}"
            }
        }

    /** Si una ordre anterior va respondre massa tard, la seva resposta encara és al socket. */
    private fun discardLateResponses(socket: DatagramSocket) {
        try {
            while (true) receive(socket, 1)
        } catch (_: SocketTimeoutException) {
            // Ja no en queda cap.
        }
    }

    private fun receive(socket: DatagramSocket, timeoutMillis: Int): String {
        val packet = DatagramPacket(ByteArray(1024), 1024)
        socket.soTimeout = timeoutMillis
        socket.receive(packet)
        return String(packet.data, 0, packet.length).trim()
    }

    override fun close() = socket.close()

    private companion object {
        const val MIN_BATTERY = 15
        const val LAND_ATTEMPTS = 3
        const val QUICK_TIMEOUT_MS = 5_000
        const val ACTION_TIMEOUT_MS = 20_000
    }
}
