package client

import shared.Message
import java.io.Closeable
import java.io.File
import java.security.KeyStore
import java.security.cert.CertificateFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManagerFactory

/** Connexió TLS amb el servidor. Només confia en el certificat indicat. */
class BrokerConnection(host: String, port: Int, certificate: File) : Closeable {

    private val socket = createContext(certificate).socketFactory.createSocket(host, port) as SSLSocket
    private val reader = socket.inputStream.bufferedReader()

    init {
        socket.startHandshake() // Si el certificat no és el nostre, falla aquí.
    }

    /** Espera el missatge següent. Retorna null si el servidor tanca la connexió. */
    fun receive(): Message? = reader.readLine()?.let { Message.parse(it) }

    @Synchronized
    fun send(line: String) {
        socket.outputStream.write((line + "\n").toByteArray())
        socket.outputStream.flush()
    }

    override fun close() = socket.close()

    private fun createContext(certificate: File): SSLContext {
        val trusted = KeyStore.getInstance(KeyStore.getDefaultType())
        trusted.load(null, null)
        certificate.inputStream().use {
            val serverCertificate = CertificateFactory.getInstance("X.509").generateCertificate(it)
            trusted.setCertificateEntry("server", serverCertificate)
        }
        val trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
        trust.init(trusted)

        val context = SSLContext.getInstance("TLS")
        context.init(null, trust.trustManagers, null)
        return context
    }
}
