package tools.alamobile.mod.config

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ModConfigTest {

    @Test
    fun `partial position-only json keeps default DUAL pedalMode and default enableUnlock true`() {
        val partialJson = """
            {
              "tool_button_position": {
                "x": 0.0217,
                "y": 0.1155,
                "w": 0.0498,
                "h": 0.0997
              }
            }
        """.trimIndent()

        val settings = ModConfig.fromJson(partialJson)

        assertEquals(ModConfig.PedalMode.DUAL, settings.pedalMode)
        assertTrue(settings.enableUnlock)
    }

    @Test
    fun `explicit enable_unlock false is respected`() {
        val settings = ModConfig.fromJson("""{"enable_unlock": false}""")
        assertFalse(settings.enableUnlock)
    }

    @Test
    fun `legacy enable_control_replacement still migrates when explicitly present`() {
        val legacyEnabled = ModConfig.fromJson("""{"enable_control_replacement": true}""")
        val legacyDisabled = ModConfig.fromJson("""{"enable_control_replacement": false}""")

        assertEquals(ModConfig.PedalMode.SINGLE, legacyEnabled.pedalMode)
        assertEquals(ModConfig.PedalMode.OFF, legacyDisabled.pedalMode)
    }

    @Test
    fun `explicit pedal_mode takes precedence over legacy key`() {
        val json = """
            {
              "pedal_mode": "dual",
              "enable_control_replacement": false
            }
        """.trimIndent()

        val settings = ModConfig.fromJson(json)

        assertEquals(ModConfig.PedalMode.DUAL, settings.pedalMode)
    }
}
