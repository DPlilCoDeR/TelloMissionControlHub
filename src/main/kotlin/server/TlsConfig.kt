package server

import java.io.File
import java.security.KeyStore
import java.util.concurrent.TimeUnit
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLServerSocket

/**
 * Prepara el canal xifrat.
 *
 * El primer cop crea amb keytool, que ve amb Java, dos fitxers:
 * - keystore.p12: clau privada i certificat del servidor. No s'ha de compartir mai.
 * - server.cer: només el certificat. El client el necessita per confiar en el servidor.
 */
class TlsConfig(folder: File) {

    private val keystore = File(folder, "keystore.p12")
    private val certificate = File(folder, "server.cer")
    private val password = System.getenv("TELLO_KEYSTORE_PASSWORD") ?: "tello1234"

    fun createServerSocket(port: Int): SSLServerSocket {
        if (!keystore.exists()) {
            createKeystore()
            exportCertificate()
        }

        val store = KeyStore.getInstance("PKCS12")
        keystore.inputStream().use { store.load(it, password.toCharArray()) }

        val keys = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm())
        keys.init(store, password.toCharArray())

        val context = SSLContext.getInstance("TLS")
        context.init(keys.keyManagers, null, null)

        val socket = context.serverSocketFactory.createServerSocket(port) as SSLServerSocket
        socket.enabledProtocols = arrayOf("TLSv1.3", "TLSv1.2")
        return socket
    }

    private fun createKeystore() {
        log("Creant el certificat del servidor...")
        keytool(
            "-genkeypair", "-alias", ALIAS, "-keyalg", "RSA", "-keysize", "2048",
            "-validity", "365", "-dname", "CN=TelloMissionControlHub", "-storetype", "PKCS12",
        )
    }

    private fun exportCertificate() =
        keytool("-exportcert", "-rfc", "-alias", ALIAS, "-file", certificate.absolutePath)

    private fun keytool(vararg arguments: String) {
        val program = File(System.getProperty("java.home"), "bin/keytool").path
        // La contrasenya va en una variable d'entorn perquè no surti a la llista de processos.
        val builder = ProcessBuilder(
            listOf(program) + arguments +
                listOf("-keystore", keystore.absolutePath, "-storepass:env", "STORE_PASSWORD"),
        ).redirectErrorStream(true)
        builder.environment()["STORE_PASSWORD"] = password

        val process = builder.start()
        val output = process.inputStream.bufferedReader().readText()
        check(process.waitFor(30, TimeUnit.SECONDS) && process.exitValue() == 0) {
            "keytool ha fallat: $output"
        }
    }

    private companion object {
        const val ALIAS = "tello"
    }
}
