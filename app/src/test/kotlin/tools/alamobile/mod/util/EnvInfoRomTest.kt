package tools.alamobile.mod.util

import org.junit.Assert.assertEquals
import org.junit.Test

class EnvInfoRomTest {

    @Test
    fun `vivo prefers ro_vivo_os_build_display_id over numeric ro_vivo_os_version`() {
        val originOs = EnvInfo.resolveRomName("PD1981_A_1.0") { key ->
            when (key) {
                "ro.vivo.os.build.display.id" -> "OriginOS 4"
                "ro.vivo.os.version" -> "14.0"
                else -> null
            }
        }
        assertEquals("OriginOS 4", originOs)

        val funtouch = EnvInfo.resolveRomName("PD1981_A_1.0") { key ->
            when (key) {
                "ro.vivo.os.build.display.id" -> "Funtouch OS_10"
                "ro.vivo.os.version" -> "10.0"
                else -> null
            }
        }
        assertEquals("Funtouch OS 10", funtouch)

        val vivoFallback = EnvInfo.resolveRomName("PD1981_A_1.0") { key ->
            when (key) {
                "ro.vivo.os.version" -> "13.0"
                else -> null
            }
        }
        assertEquals("vivo OS 13.0", vivoFallback)
    }

    @Test
    fun `other vendors and fallback display id work as expected`() {
        assertEquals("HyperOS OS2.0", EnvInfo.resolveRomName("FALLBACK") { key ->
            if (key == "ro.mi.os.version.name") "OS2.0" else null
        })
        assertEquals("HarmonyOS 4.2", EnvInfo.resolveRomName("FALLBACK") { key ->
            if (key == "ro.build.version.harmony") "4.2" else null
        })
        assertEquals("Flyme 12.6.0.0A", EnvInfo.resolveRomName("FALLBACK") { key ->
            if (key == "ro.build.display.id") "Flyme 12.6.0.0A" else null
        })
        assertEquals("AP1A.240405.002", EnvInfo.resolveRomName("AP1A.240405.002") { null })
    }
}
