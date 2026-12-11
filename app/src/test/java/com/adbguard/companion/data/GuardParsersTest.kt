package com.adbguard.companion.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GuardParsersTest {
    @Test
    fun parsesAuditLineWithTabsInCommandLimit() {
        val e = GuardParsers.parseAuditLine("2026-12-10T19:00:00Z\tBLOCKED\t1-2-3\tshell reboot")!!
        assertEquals(AuditStatus.BLOCKED, e.status)
        assertEquals("1-2-3", e.id)
        assertEquals("shell reboot", e.command)
    }

    @Test
    fun rejectsMalformedAuditLine() {
        assertNull(GuardParsers.parseAuditLine("pas un journal"))
    }

    @Test
    fun auditIsNewestFirstAndLimited() {
        val text = (1..5).joinToString("\n") { "t$it\tALLOWED\tid$it\tdevices" } + "\n"
        val list = GuardParsers.parseAudit(text, 3)
        assertEquals(listOf("id5", "id4", "id3"), list.map { it.id })
    }

    @Test
    fun unknownStatusIsKeptRaw() {
        val e = GuardParsers.parseAuditLine("t\tWEIRD\tx\tc")!!
        assertEquals(AuditStatus.UNKNOWN, e.status)
        assertEquals("WEIRD", e.rawStatus)
    }

    @Test
    fun parsesPendingRequest() {
        val r = GuardParsers.parsePending(
            "id=1700000000-42-7\nstatus=CONFIRM_UI\ncreated=2026-12-10T19:00:00Z\ntimeout=120\ncommand=shell input tap 1 2\n",
        )!!
        assertEquals(AuditStatus.CONFIRM_UI, r.status)
        assertEquals(120, r.timeoutSeconds)
        assertEquals("shell input tap 1 2", r.command)
    }

    @Test
    fun commandMayContainEqualsSign() {
        val r = GuardParsers.parsePending("id=a-1\nstatus=REQUIRE_CONFIRM\ncommand=shell setprop a=b\n")!!
        assertEquals("shell setprop a=b", r.command)
    }

    @Test
    fun rejectsPathTraversalIdAndWrongStatus() {
        assertNull(GuardParsers.parsePending("id=../../x\nstatus=CONFIRM_UI\n"))
        assertNull(GuardParsers.parsePending("id=ok-1\nstatus=ALLOWED\n"))
        assertFalse(GuardParsers.isValidId("a/b"))
        assertTrue(GuardParsers.isValidId("1700000000-42-7"))
    }

    @Test
    fun termuxPathMapping() {
        assertEquals("\$HOME/storage/shared/Documents/adb-guard", GuardParsers.toTermuxPath("primary:Documents/adb-guard"))
        assertEquals("\$HOME/storage/shared", GuardParsers.toTermuxPath("primary:"))
        assertNull(GuardParsers.toTermuxPath("1234-ABCD:adb-guard"))
    }

    @Test
    fun termuxAbsolutePath() {
        assertEquals(
            "/data/data/com.termux/files/home/storage/shared/Documents/adb-guard",
            GuardParsers.toTermuxAbsolutePath("primary:Documents/adb-guard"),
        )
        assertNull(GuardParsers.toTermuxAbsolutePath("1234-ABCD:x"))
    }

    @Test
    fun policyValidationFindsBlockingErrors() {
        val issues = GuardParsers.validatePolicy("# commentaire\nALLOW ^devices$\nPERMIT x\nBLOCK\nBLOCK \n")
        assertEquals(listOf(3, 4, 5), issues.filter { it.blocking }.map { it.line })
    }

    @Test
    fun policyValidationWarnsOnJavaIncompatibleRegex() {
        val issues = GuardParsers.validatePolicy("CONFIRM [[:alpha:]\n")
        assertEquals(1, issues.size)
        assertFalse(issues[0].blocking)
    }

    @Test
    fun defaultPolicyIsValid() {
        // Les tests Gradle s'exécutent depuis le dossier du module app/.
        val text = java.io.File("src/main/assets/policy.conf").readText()
        assertTrue(GuardParsers.validatePolicy(text).none { it.blocking })
    }

    @Test
    fun guardConfForRootModes() {
        assertEquals(
            "# Écrit par ADB Guard Companion\nBACKEND=root\nROOT_UID=2000\nSU_BIN=su\nTIMEOUT=120\nAUDIT_MAX_KB=1024\n",
            GuardParsers.buildGuardConf(Backend.ROOT, 2000),
        )
        assertTrue(GuardParsers.buildGuardConf(Backend.ADB, 2000, 99999).contains("TIMEOUT=3600"))
        assertTrue(GuardParsers.buildGuardConf(Backend.ADB, 0).contains("BACKEND=adb\nROOT_UID=0\n"))
        // Toute valeur autre que 0 retombe sur l'utilisateur shell.
        assertTrue(GuardParsers.buildGuardConf(Backend.ROOT, 1234).contains("ROOT_UID=2000"))
    }

    @Test
    fun parsesRootCheck() {
        val ok = GuardParsers.parseRootCheck("ROOT=ok\nUID2000=fail\nDATE=2026-12-11T10:00:00Z\nDETAIL=uid=0(root)\n")!!
        assertTrue(ok.root)
        assertFalse(ok.shellUid)
        assertEquals("uid=0(root)", ok.detail)
        assertNull(GuardParsers.parseRootCheck("vide"))
    }

    @Test
    fun unsupportedStatusIsKnown() {
        assertEquals(AuditStatus.UNSUPPORTED, GuardParsers.parseAuditLine("t\tUNSUPPORTED\tid\treverse")!!.status)
    }

    @Test
    fun parsesScriptStatus() {
        val s = GuardParsers.parseScriptStatus("STATUS=fail\nDATE=d\nDETAIL=ERREUR : copie impossible\n")!!
        assertFalse(s.ok)
        assertEquals("ERREUR : copie impossible", s.detail)
        assertNull(GuardParsers.parseScriptStatus(""))
    }
}
