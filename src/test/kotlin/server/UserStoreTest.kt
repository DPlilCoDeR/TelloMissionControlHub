package server

import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class UserStoreTest {

    @TempDir
    lateinit var folder: File

    private val file get() = File(folder, "users.json")

    @Test
    fun `accepta la contrasenya correcta i rebutja la resta`() {
        val store = UserStore(file)
        assertTrue(store.register("ana", "tello123"))

        assertTrue(store.authenticate("ana", "tello123"))
        assertFalse(store.authenticate("ana", "incorrecta"))
        assertFalse(store.authenticate("desconegut", "tello123"))
    }

    @Test
    fun `no deixa registrar dos cops el mateix nom`() {
        val store = UserStore(file)
        assertTrue(store.register("ana", "tello123"))
        assertFalse(store.register("ana", "una_altra"))
        assertTrue(store.authenticate("ana", "tello123"))
    }

    @Test
    fun `rebutja noms i contrasenyes no valids`() {
        val store = UserStore(file)
        assertFailsWith<IllegalArgumentException> { store.register("", "tello123") }
        assertFailsWith<IllegalArgumentException> { store.register("ana;TOKEN", "tello123") }
        assertFailsWith<IllegalArgumentException> { store.register("ana", "123") }
    }

    @Test
    fun `els usuaris es conserven en reiniciar`() {
        UserStore(file).register("ana", "tello123")
        assertTrue(UserStore(file).authenticate("ana", "tello123"))
    }

    @Test
    fun `el fitxer no conte la contrasenya`() {
        UserStore(file).register("ana", "tello123")
        assertFalse("tello123" in file.readText())
    }

    @Test
    fun `dos usuaris amb la mateixa contrasenya tenen resums diferents`() {
        val store = UserStore(file)
        store.register("ana", "tello123")
        store.register("marc", "tello123")
        val hashes = Regex("\"passwordHash\": \"(\\w+)\"").findAll(file.readText()).map { it.groupValues[1] }.toList()
        assertEquals(2, hashes.toSet().size)
    }

    @Test
    fun `si molts fils registren el mateix nom nomes un ho aconsegueix`() {
        val store = UserStore(file)
        val successes = AtomicInteger()
        val threads = List(20) {
            thread { if (store.register("ana", "tello123")) successes.incrementAndGet() }
        }
        threads.forEach { it.join() }
        assertEquals(1, successes.get())
    }
}
