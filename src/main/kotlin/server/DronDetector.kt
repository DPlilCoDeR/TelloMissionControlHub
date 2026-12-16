package server

import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress

/** Detecta si hi ha un Tello real responent al port de comandament. */
object DronDetector {
    /**
     * Envia "command" fins a [attempts] vegades. El primer paquet UDP es pot perdre
     * (dron acabat d'encendre, WiFi connectant-se), per això es reintenta.
     * Cada intent fallit es registra al log perquè se'n vegi el motiu.
     */
    fun isDronAvailable(
        host: String = "192.168.10.1",
        port: Int = 8889,
        timeoutMs: Int = 2000,
        attempts: Int = 3,
        localPort: Int = 9000,
    ): Boolean {
        repeat(attempts) { i ->
            try {
                // Mateix port local que farà servir després DroneClient: el Tello
                // només respon al primer port que li parla.
                DatagramSocket(localPort).use { socket ->
                    socket.soTimeout = timeoutMs
                    val data = "command".toByteArray()
                    socket.send(DatagramPacket(data, data.size, InetAddress.getByName(host), port))
                    val buffer = ByteArray(1024)
                    val packet = DatagramPacket(buffer, buffer.size)
                    socket.receive(packet)
                    val reply = String(packet.data, 0, packet.length).trim()
                    if (reply.equals("ok", ignoreCase = true)) return true
                    log("Detecció: resposta inesperada '$reply'")
                }
            } catch (e: Exception) {
                log("Detecció intent ${i + 1}/$attempts fallit: ${e.javaClass.simpleName}: ${e.message}")
            }
        }
        return false
    }
}
