package server

/** Comprova que una ordre és correcta abans d'enviar-la al dron. */
object CommandValidator {

    private val withoutParameter = setOf(
        "takeoff", "land", "stop", "emergency", "battery?", "speed?", "time?",
    )
    private val withRange = mapOf(
        "up" to 20..500, "down" to 20..500, "left" to 20..500, "right" to 20..500,
        "forward" to 20..500, "back" to 20..500,
        "cw" to 1..360, "ccw" to 1..360,
        "speed" to 10..100,
    )
    private val flipDirections = setOf("l", "r", "f", "b")

    /** Retorna null si l'ordre és vàlida, o l'explicació de l'error. */
    fun validate(command: String): String? {
        val parts = command.split(" ")
        val name = parts[0]

        if (name in withoutParameter) {
            return if (parts.size == 1) null else "'$name' no porta cap paràmetre"
        }
        if (name == "flip") {
            return if (parts.size == 2 && parts[1] in flipDirections) null
            else "'flip' necessita una direcció: l, r, f o b"
        }
        // Llista d'ordres permeses: el que no hi surt es rebutja (per exemple, 'wifi').
        val range = withRange[name] ?: return "Ordre no permesa"
        val number = if (parts.size == 2) parts[1].toIntOrNull() else null
        return if (number != null && number in range) null
        else "'$name' necessita un número entre ${range.first} i ${range.last}"
    }
}
