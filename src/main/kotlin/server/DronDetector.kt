package server

import Constants.CMD_PORT
import Constants.DETECTION_TIMEOUT_MS
import Constants.IP
import kotlinx.coroutines.*
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import kotlin.time.Duration.Companion.milliseconds


class DronDetector {
    suspend fun isDronAvailable(): Boolean = (Dispatchers.IO) {
        val result = withTimeoutOrNull(DETECTION_TIMEOUT_MS.milliseconds) {
            try {
                DatagramSocket().use { socket ->
                    socket.soTimeout = DETECTION_TIMEOUT_MS.toInt()

                    val address = InetAddress.getByName(IP)
                    val sendData = "command".toByteArray()

                    val packetToSend = DatagramPacket(
                        sendData, sendData.size, address,
                        CMD_PORT
                    )

                    socket.receive(packetToReceive)

                    val response = String(packetToReceive.data, 0, packetToSend.length).trim()

                    response.equals("ok", ignoreCase = true)
                }
            } catch (e: IOException) {
                false
            }
        }
        result ?: false
    }
}