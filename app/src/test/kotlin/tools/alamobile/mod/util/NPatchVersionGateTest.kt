package tools.alamobile.mod.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NPatchVersionGateTest {

    @Test
    fun `only game main process is allowed`() {
        assertTrue(isGameMainProcess(COEXISTENCE_PKG))
        assertFalse(isGameMainProcess("$COEXISTENCE_PKG:npatch_splash"))
        assertFalse(isGameMainProcess("$COEXISTENCE_PKG:webview"))
        assertFalse(isGameMainProcess("com.google.android.gms"))
        assertFalse(isGameMainProcess(null))
        assertFalse(isGameMainProcess(""))
    }

    @Test
    fun `builtin framework detection requires NPatch and builtin property bit`() {
        assertTrue(isBuiltinNPatchFramework("NPatch", PROP_BUILTIN_EXTERNAL))
        assertTrue(isBuiltinNPatchFramework("NPatch", PROP_BUILTIN_EXTERNAL or 0x10L))
        assertFalse(isBuiltinNPatchFramework("NPatch", 0L))
        assertFalse(isBuiltinNPatchFramework("NPatch", 0x10L))
        assertFalse(isBuiltinNPatchFramework("LSPosed", PROP_BUILTIN_EXTERNAL))
        assertFalse(isBuiltinNPatchFramework("Vector", 0L))
        assertFalse(isBuiltinNPatchFramework(null, PROP_BUILTIN_EXTERNAL))
    }

    @Test
    fun `verdict passes only for builtin NPatch 875 with matching manifest`() {
        assertEquals(
            NPatchVerdict.Pass,
            evaluateNPatchVerdict("NPatch", SUPPORTED_NPATCH_VERSION_CODE, PROP_BUILTIN_EXTERNAL, true)
        )
        assertEquals(
            NPatchVerdict.Pass,
            evaluateNPatchVerdict("NPatch", SUPPORTED_NPATCH_VERSION_CODE, PROP_BUILTIN_EXTERNAL, null)
        )

        val externalLsp = evaluateNPatchVerdict("LSPosed", 7954L, 0L, true)
        assertTrue(externalLsp is NPatchVerdict.VersionMismatch)
        assertEquals(FrameworkKind.OTHER, (externalLsp as NPatchVerdict.VersionMismatch).frameworkKind)
        assertFalse(externalLsp.isBuiltinExternal)

        val wrongBuiltinVer = evaluateNPatchVerdict("NPatch", 874L, PROP_BUILTIN_EXTERNAL, true)
        assertTrue(wrongBuiltinVer is NPatchVerdict.VersionMismatch)
        assertTrue((wrongBuiltinVer as NPatchVerdict.VersionMismatch).isBuiltinExternal)

        val externalNpatch = evaluateNPatchVerdict("NPatch", 875L, 0L, false)
        assertTrue(externalNpatch is NPatchVerdict.VersionMismatch)
        assertFalse((externalNpatch as NPatchVerdict.VersionMismatch).isBuiltinExternal)

        val mismatchedMeta = evaluateNPatchVerdict("NPatch", 875L, PROP_BUILTIN_EXTERNAL, false)
        assertTrue(mismatchedMeta is NPatchVerdict.VersionMismatch)
        assertFalse((mismatchedMeta as NPatchVerdict.VersionMismatch).isBuiltinExternal)
    }

    @Test
    fun `formatFrameworkSummary keeps raw name for OTHER framework`() {
        assertEquals(
            "OTHER(LSPosed) 框架=7954 (builtin=false)",
            formatFrameworkSummary("LSPosed", 7954L, 0L)
        )
        assertEquals(
            "NPATCH 框架=875 (builtin=true)",
            formatFrameworkSummary("NPatch", 875L, PROP_BUILTIN_EXTERNAL)
        )
    }
}
