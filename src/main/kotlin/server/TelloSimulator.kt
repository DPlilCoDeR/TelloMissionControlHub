package server

import java.io.Closeable
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketException
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

/**
 * Simulador del Tello per UDP.
 * Respon ordres al port de comandament (8889) i envia telemetria al port 8890.
 */
class TelloSimulator(commandPort: Int = 8889, private val telemetryPort: Int = 8890) : Closeable {

    private val localhost = InetAddress.getByName("127.0.0.1")
    private val socket = DatagramSocket(commandPort, localhost)

    val port: Int get() = socket.localPort
    val received = CopyOnWriteArrayList<String>()

    @Volatile var battery: Int = 87
    @Volatile var sendsTelemetry: Boolean = true
    @Volatile private var height: Int = 0

    init {
        thread(isDaemon = true, name = "tello-sim-cmd") { untilClosed { answerOne() } }
        thread(isDaemon = true, name = "tello-sim-tel") {
            untilClosed {
                if (sendsTelemetry) sendTelemetry()
                Thread.sleep(100)
            }
        }
    }

    private fun answerOne() {
        val packet = DatagramPacket(ByteArray(1024), 1024)
        socket.receive(packet)
        val command = String(packet.data, 0, packet.length).trim()
        received += command
        thread(isDaemon = true, name = "tello-sim-reply") {
            when (command) {
                "takeoff" -> height = 80
                "land", "emergency" -> height = 0
            }
            val response = (if (command == "battery?") "$battery" else "ok").toByteArray()
            untilClosed(repeat = false) {
                socket.send(DatagramPacket(response, response.size, packet.socketAddress))
            }
        }
    }

    private fun sendTelemetry() {
        val state = "pitch:0;roll:0;yaw:0;vgx:0;vgy:0;vgz:0;templ:60;temph:63;tof:10;h:$height;" +
            "bat:$battery;baro:44.52;time:12;agx:5.00;agy:-2.00;agz:-998.00;\r\n"
        val data = state.toByteArray()
        socket.send(DatagramPacket(data, data.size, localhost, telemetryPort))
    }

    private fun untilClosed(repeat: Boolean = true, action: () -> Unit) {
        try {
            do action() while (repeat)
        } catch (e: SocketException) {
            if (!socket.isClosed) throw e
        }
    }

    override fun close() {
        socket.close()
    }
}
