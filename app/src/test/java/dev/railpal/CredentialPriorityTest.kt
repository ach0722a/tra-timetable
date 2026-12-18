package dev.railpal

import dev.railpal.data.chooseCredentials
import dev.railpal.data.tdx.TdxCredentials
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** 設定頁手動輸入的金鑰優先於建置時內建的金鑰。（測試只用假值。） */
class CredentialPriorityTest {
    private val manual = TdxCredentials("manual-id", "manual-secret")
    private val builtIn = TdxCredentials("builtin-id", "builtin-secret")

    @Test fun manualOverridesBuiltIn() {
        assertEquals(manual, chooseCredentials(manual, builtIn))
    }

    @Test fun builtInUsedWhenNoManual() {
        assertEquals(builtIn, chooseCredentials(null, builtIn))
    }

    @Test fun incompleteManualFallsBackToBuiltIn() {
        assertEquals(builtIn, chooseCredentials(TdxCredentials("manual-id", ""), builtIn))
        assertEquals(builtIn, chooseCredentials(TdxCredentials("  ", "manual-secret"), builtIn))
    }

    @Test fun manualUsedWhenNoBuiltInKey() {
        assertEquals(manual, chooseCredentials(manual, TdxCredentials("", "")))
    }

    @Test fun nothingCompleteMeansDemoData() {
        assertNull(chooseCredentials(null, TdxCredentials("", "")))
        assertNull(chooseCredentials(TdxCredentials("x", ""), null))
    }
}
