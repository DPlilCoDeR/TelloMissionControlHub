package server

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class PasswordHasherTest {

    @Test
    fun `calcula el SHA-256 de la sal mes la contrasenya`() {
        // Valor calculat a part amb l'eina sha256sum.
        assertEquals(
            "a4888bdfbab58dc55db40435fc68d2ed09f57f1f8c5ba49d0ca6fc594e3acb06",
            PasswordHasher.hash("tello123", "00112233445566778899aabbccddeeff"),
        )
    }

    @Test
    fun `cada sal es diferent`() {
        val first = PasswordHasher.generateSalt()
        assertEquals(32, first.length)
        assertNotEquals(first, PasswordHasher.generateSalt())
    }

    @Test
    fun `nomes accepta la contrasenya correcta`() {
        val salt = PasswordHasher.generateSalt()
        val hash = PasswordHasher.hash("tello123", salt)
        assertTrue(PasswordHasher.matches("tello123", salt, hash))
        assertFalse(PasswordHasher.matches("tello124", salt, hash))
    }
}
