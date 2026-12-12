package com.adbguard.companion.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class TerminalTest {
    @get:Rule val tmp = TemporaryFolder()

    // Les tests Gradle s'exécutent depuis le dossier du module app/.
    private fun asset(name: String) = File("src/main/assets/$name").readText()

    private fun provisioner(shell: String = "/bin/sh") = Provisioner(tmp.root, { asset(it) }, shell)

    @Test fun provisioningInstallsEverything() {
        val p = provisioner()
        val steps = p.run()
        assertTrue(steps.joinToString { "${it.name}: ${it.detail}" }, steps.all { it.ok })
        listOf("bin/adb-guard.sh", ".profile", "README-TERMINAL.txt", "AGENT_MEMORY.md", "run/req", "run/resp").forEach {
            assertTrue(it, File(p.home, it).exists())
        }
        assertTrue(File(tmp.root, "policy.conf").exists())
    }

    @Test fun repairKeepsEditedPolicyAndResetRestoresIt() {
        val p = provisioner()
        p.run()
        val policy = File(tmp.root, "policy.conf")
        policy.writeText("BLOCK .*\n")
        p.run()
        assertEquals("BLOCK .*\n", policy.readText())
        p.run(reset = true)
        assertEquals(asset("policy.conf"), policy.readText())
    }

    @Test fun missingShellIsReported() {
        val steps = provisioner("/nonexistent/sh").run()
        assertFalse(steps.last().ok)
        assertTrue(steps.dropLast(1).all { it.ok })
    }

    @Test fun shellKeepsStateBetweenCommands() {
        val out = StringBuffer()
        val seen = CountDownLatch(1)
        val session = ShellSession("/bin/sh", tmp.root, mapOf("HOME" to tmp.root.path), {
            out.append(it)
            if (out.contains("hello-42")) seen.countDown()
        }, {})
        session.start()
        assertTrue(session.send("X=hello"))
        assertTrue(session.send("echo \$X-42"))
        assertTrue(out.toString(), seen.await(5, TimeUnit.SECONDS))
        session.stop()
    }

    @Test fun adbGuardInputIsRewritten() {
        assertEquals("sh \"\$HOME/bin/adb-guard.sh\" devices", TerminalInput.rewrite("adb-guard devices"))
        assertEquals("sh \"\$HOME/bin/adb-guard.sh\" shell ls | head", TerminalInput.rewrite("  adb-guard shell ls | head "))
        assertEquals("cat \"\$HOME/README-TERMINAL.txt\"", TerminalInput.rewrite("adb-guard-help"))
        assertEquals("ls -l", TerminalInput.rewrite("ls -l"))
        assertEquals("echo adb-guard", TerminalInput.rewrite("echo adb-guard"))
    }
}
