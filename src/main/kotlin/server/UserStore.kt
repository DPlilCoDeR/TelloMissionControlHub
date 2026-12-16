package server

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

/** Usuari tal com es desa al fitxer. La contrasenya original no hi surt mai. */
@Serializable
data class User(
    val username: String,
    val salt: String,
    val passwordHash: String,
)

/**
 * Registre d'usuaris desat en un fitxer JSON.
 *
 * Diversos clients poden entrar alhora. Per això les funcions públiques són
 * @Synchronized: només un fil a la vegada pot llegir o modificar els usuaris.
 */
class UserStore(private val file: File) {

    private val json = Json { prettyPrint = true }
    private val users: MutableMap<String, User> = load()

    /**
     * Registra un usuari nou.
     *
     * @return false si el nom ja existeix.
     * @throws IllegalArgumentException si el nom o la contrasenya no són vàlids.
     */
    @Synchronized
    fun register(username: String, password: String): Boolean {
        require(USERNAME_PATTERN.matches(username)) {
            "El nom ha de tenir entre 3 i 20 lletres, números o guions baixos"
        }
        require(password.length >= MIN_PASSWORD_LENGTH) {
            "La contrasenya ha de tenir almenys $MIN_PASSWORD_LENGTH caràcters"
        }
        if (username in users) return false

        val salt = PasswordHasher.generateSalt()
        users[username] = User(username, salt, PasswordHasher.hash(password, salt))
        save()
        return true
    }

    /** Comprova les credencials. Retorna false si l'usuari no existeix. */
    @Synchronized
    fun authenticate(username: String, password: String): Boolean {
        val user = users[username] ?: return false
        return PasswordHasher.matches(password, user.salt, user.passwordHash)
    }

    private fun load(): MutableMap<String, User> {
        if (!file.exists()) return mutableMapOf()
        val saved = json.decodeFromString<List<User>>(file.readText())
        return saved.associateBy { it.username }.toMutableMap()
    }

    private fun save() {
        file.writeText(json.encodeToString(users.values.toList()))
    }

    private companion object {
        const val MIN_PASSWORD_LENGTH = 6
        val USERNAME_PATTERN = Regex("[A-Za-z0-9_]{3,20}")
    }
}
