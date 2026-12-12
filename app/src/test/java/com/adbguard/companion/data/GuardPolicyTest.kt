package com.adbguard.companion.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class GuardPolicyTest {
    // Les tests Gradle s'exécutent depuis le dossier du module app/.
    private val policy = File("src/main/assets/policy.conf").readText()

    private fun classify(cmd: String) = GuardPolicy.classify(policy, cmd)

    @Test fun readOnlyCommandsAreAllowed() {
        assertEquals(PolicyAction.ALLOW, classify("devices"))
        assertEquals(PolicyAction.ALLOW, classify("shell getprop ro.product.model"))
        assertEquals(PolicyAction.ALLOW, classify("-s abc shell uiautomator dump"))
    }

    @Test fun dangerousCommandsAreBlocked() {
        assertEquals(PolicyAction.BLOCK, classify("shell reboot"))
        assertEquals(PolicyAction.BLOCK, classify("shell pm uninstall com.x"))
        assertEquals(PolicyAction.BLOCK, classify("shell /system/bin/su -c id"))
        assertEquals(PolicyAction.BLOCK, classify("shell rm -rf /sdcard"))
    }

    @Test fun uiActionsNeedDedicatedConfirmation() {
        assertEquals(PolicyAction.CONFIRM_UI, classify("shell input tap 10 20"))
    }

    @Test fun shellMetacharactersForceConfirmation() {
        assertEquals(PolicyAction.CONFIRM, classify("shell getprop x; input tap 1 1"))
        assertEquals(PolicyAction.CONFIRM, classify("shell getprop `id`"))
    }

    @Test fun unknownCommandDefaultsToConfirm() {
        assertEquals(PolicyAction.CONFIRM, classify("install app.apk"))
        assertEquals(PolicyAction.CONFIRM, GuardPolicy.classify("", "shell ls"))
    }

    @Test fun invalidRulesAreSkipped() {
        assertEquals(PolicyAction.ALLOW, GuardPolicy.classify("ALLOW [\nALLOW ^devices$\n", "devices"))
    }

    @Test fun normalizeStripsPrefixesAndControlCharacters() {
        assertEquals("shell ls", GuardPolicy.normalize("  adb-guard shell ls "))
        assertEquals("shell ls", GuardPolicy.normalize("adb shell\tls"))
    }

    @Test fun rootTranslation() {
        assertEquals(Translation.Run("input tap 1 2"), RootExecutor.translate("shell input tap 1 2"))
        assertEquals(Translation.Run("echo a  b"), RootExecutor.translate("-s x exec-out echo a  b"))
        assertEquals(Translation.Local("device"), RootExecutor.translate("get-state"))
        assertTrue(RootExecutor.translate("shell") is Translation.Unsupported)
        assertTrue(RootExecutor.translate("reverse tcp:1 tcp:1") is Translation.Unsupported)
    }
}
