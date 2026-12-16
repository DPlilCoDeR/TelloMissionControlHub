package server

import kotlinx.serialization.Serializable
import java.time.Instant

@Serializable
data class HistoryEntry(
    val id: Int,
    val timestamp: String,
    val username: String,
    val command: String,
    val result: String,
)

/** Historial en memòria de les ordres enviades al dron. El fan servir diversos fils. */
class CommandHistory {

    private val entries = mutableListOf<HistoryEntry>()

    @Synchronized
    fun add(username: String, command: String, result: String) {
        entries += HistoryEntry(entries.size + 1, Instant.now().toString(), username, command, result)
    }

    /** Retorna una còpia perquè ningú recorri la llista mentre un altre fil hi afegeix ordres. */
    @Synchronized
    fun getAll(): List<HistoryEntry> = entries.toList()
}
