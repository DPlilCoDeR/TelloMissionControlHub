package shared

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class SharedTest {

    private val state = "pitch:0;roll:1;yaw:-5;vgx:1;vgy:-2;vgz:3;templ:60;temph:63;tof:10;h:50;bat:87;" +
        "baro:44.52; time:12;agx:5.00;agy:-2.00;agz:-998.00;\r\n"

    @Test
    fun `llegeix la telemetria del dron`() {
        val telemetry = assertNotNull(Telemetry.parse(state))
        assertEquals(87, telemetry.battery)
        assertEquals(50, telemetry.height)
        assertEquals(Temperature(60, 63), telemetry.temperature)
        assertEquals(Speed(1, -2, 3), telemetry.speed)
    }

    @Test
    fun `ignora la telemetria incorrecta`() {
        for (wrong in listOf("", "hola", state.take(40), state.replace("bat:87", "bat:hola"))) {
            assertNull(Telemetry.parse(wrong), wrong)
        }
    }

    @Test
    fun `llegeix els missatges del protocol`() {
        assertEquals(Message("COMMAND", "up 50", "abc"), Message.parse("COMMAND:up 50;TOKEN:abc"))
        assertEquals(Message("LOGIN", "ana", "a;b:c"), Message.parse("LOGIN:ana;PASSWORD:a;b:c"))
        assertEquals(Message("REQUEST"), Message.parse("REQUEST"))
        assertEquals(Message(""), Message.parse(""))
    }
}
