package server

import java.security.MessageDigest
import java.security.SecureRandom

/** Calcula i comprova resums de contrasenyes amb SHA-256 i sal. */
object PasswordHasher {

    private const val SALT_BYTES = 16
    private val random = SecureRandom()

    /** Genera una sal aleatòria, diferent per a cada usuari. */
    fun generateSalt(): String {
        val bytes = ByteArray(SALT_BYTES)
        random.nextBytes(bytes)
        return bytes.toHex()
    }

    /** Concatena la sal i la contrasenya i en calcula el SHA-256. */
    fun hash(password: String, salt: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
        return digest.digest((salt + password).toByteArray()).toHex()
    }

    /** Torna a calcular el resum i el compara amb el que tenim desat. */
    fun matches(password: String, salt: String, expectedHash: String): Boolean =
        // isEqual triga el mateix encara que els resums siguin diferents des del principi.
        MessageDigest.isEqual(hash(password, salt).toByteArray(), expectedHash.toByteArray())

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
}
