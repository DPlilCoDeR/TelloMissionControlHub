package server

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.withContext
import shared.Telemetry
import java.io.Closeable
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketException

/** Escolta la telemetria del dron per UDP i la reparteix a tothom amb un SharedFlow. */
class TelemetryReceiver(droneHost: String, port: Int) : Closeable {

    private val droneAddress = InetAddress.getByName(droneHost)
    private val socket = DatagramSocket(port)

    // replay = 1: qui es connecta rep de seguida l'última dada.
    // DROP_OLDEST: un client lent perd dades antigues, però no frena els altres.
    private val flow = MutableSharedFlow<Telemetry>(
        replay = 1,
        extraBufferCapacity = 10,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    val updates: SharedFlow<Telemetry> = flow.asSharedFlow()

    val latest: Telemetry? get() = flow.replayCache.firstOrNull()
    val localPort: Int get() = socket.localPort

    @Volatile
    private var lastPacketNanos: Long? = null

    /** Mil·lisegons des de l'última dada, o null si encara no n'ha arribat cap. */
    fun millisSinceLast(): Long? = lastPacketNanos?.let { (System.nanoTime() - it) / 1_000_000 }

    /** Rep dades fins que es tanca el socket. */
    suspend fun run() = withContext(Dispatchers.IO) {
        val packet = DatagramPacket(ByteArray(1024), 1024)
        try {
            while (true) {
                packet.length = 1024
                socket.receive(packet)
                if (packet.address != droneAddress) continue // No ve del dron.
                val telemetry = Telemetry.parse(String(packet.data, 0, packet.length)) ?: continue
                lastPacketNanos = System.nanoTime()
                flow.emit(telemetry)
            }
        } catch (e: SocketException) {
            if (!socket.isClosed) log("Error rebent telemetria: ${e.message}")
        }
    }

    override fun close() = socket.close()
}
