package server

import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress

/** Detecta si hi ha un Tello real responent al port de comandament. */
object DronDetector {
    fun isDronAvailable(host: String = "192.168.10.1", port: Int = 8889, timeoutMs: Int = 2000): Boolean {
        return try {
            DatagramSocket().use { socket ->
                socket.soTimeout = timeoutMs
                val address = InetAddress.getByName(host)
                val data = "command".toByteArray()
                socket.send(DatagramPacket(data, data.size, address, port))
                val buffer = ByteArray(1024)
                val packet = DatagramPacket(buffer, buffer.size)
                socket.receive(packet)
                String(packet.data, 0, packet.length).trim().equals("ok", ignoreCase = true)
            }
        } catch (_: Exception) {
            false
        }
    }
}
