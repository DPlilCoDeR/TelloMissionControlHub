package server

import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class CommandValidatorTest {

    @Test
    fun `accepta les ordres correctes`() {
        for (command in listOf("takeoff", "land", "battery?", "up 20", "up 500", "cw 1", "cw 360", "speed 10", "flip l")) {
            assertNull(CommandValidator.validate(command), command)
        }
    }

    @Test
    fun `rebutja la resta`() {
        val wrong = listOf(
            "", "up", "up 19", "up 501", "up hola", "up 50 50", "cw 0", "cw 361",
            "takeoff 5", "flip x", "flip", "wifi a b", "command", "TAKEOFF",
        )
        for (command in wrong) assertNotNull(CommandValidator.validate(command), command)
    }
}
