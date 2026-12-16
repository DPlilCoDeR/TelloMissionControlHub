package shared

import kotlinx.serialization.Serializable
import java.time.Instant

@Serializable
data class Temperature(val low: Int, val high: Int)

@Serializable
data class Speed(val x: Int, val y: Int, val z: Int)

/** Estat del dron en un moment concret, amb el mateix format que defineix l'OpenAPI. */
@Serializable
data class Telemetry(
    val timestamp: String,
    val battery: Int,
    val height: Int,
    val temperature: Temperature,
    val speed: Speed,
) {
    companion object {
        /**
         * Converteix el text del dron (`pitch:0;roll:0;...;bat:87;...`) en dades.
         *
         * @return null si falta algun camp o no és un número: per UDP pot arribar qualsevol cosa.
         */
        fun parse(raw: String): Telemetry? {
            val fields = raw.trim().split(";")
                .filter { ":" in it }
                .associate { it.substringBefore(":").trim() to it.substringAfter(":").trim() }

            fun number(name: String): Int? = fields[name]?.toIntOrNull()

            return Telemetry(
                timestamp = Instant.now().toString(),
                battery = number("bat") ?: return null,
                height = number("h") ?: return null,
                temperature = Temperature(
                    low = number("templ") ?: return null,
                    high = number("temph") ?: return null,
                ),
                speed = Speed(
                    x = number("vgx") ?: return null,
                    y = number("vgy") ?: return null,
                    z = number("vgz") ?: return null,
                ),
            )
        }
    }
}
