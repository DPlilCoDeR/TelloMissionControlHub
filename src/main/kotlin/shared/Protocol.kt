package shared

/**
 * Missatge del protocol TCP. Cada missatge és una línia de text amb un o dos camps:
 *
 *     COMMAND:takeoff;TOKEN:a1b2c3d4-...
 *     ^type   ^value  ^extra
 */
data class Message(val type: String, val value: String = "", val extra: String = "") {

    companion object {
        /** Llegeix una línia. Només separa pel primer ';', així la contrasenya en pot contenir. */
        fun parse(line: String): Message {
            val fields = line.trim().split(";", limit = 2)
            val type = fields[0].substringBefore(":").uppercase()
            val value = fields[0].substringAfter(":", "")
            val extra = fields.getOrElse(1) { "" }.substringAfter(":", "")
            return Message(type, value, extra)
        }
    }
}
