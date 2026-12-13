package com.adbguard.companion.data

import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

data class ProvisionStep(val name: String, val ok: Boolean, val detail: String)

/**
 * Prépare l'environnement du terminal intégré dans le stockage privé de l'application :
 * dossiers, scripts, profil, politique, mémoire de l'agent, vérification des outils du système.
 * Idempotent : peut être relancé à tout moment (« réparer ») ; [run] avec reset = true
 * réécrit aussi la politique et la mémoire par défaut.
 */
class Provisioner(
    private val filesDir: File,
    private val readAsset: (String) -> String,
    private val shellPath: String = "/system/bin/sh",
) {
    val home = File(filesDir, "home")

    /** Variables d'environnement du shell intégré. */
    fun environment(): Map<String, String> = mapOf(
        "HOME" to home.absolutePath,
        "TMPDIR" to File(home, "tmp").absolutePath,
        "ADB_GUARD_RUN" to File(home, "run").absolutePath,
        // Chemins Android d'abord, puis le PATH d'origine (apex, odm…) : rien n'est retiré.
        "PATH" to listOfNotNull(
            File(home, "bin").absolutePath,
            "/system/bin:/system/xbin:/vendor/bin:/product/bin",
            System.getenv("PATH"),
        ).joinToString(":"),
        "TERM" to "dumb",
        "LANG" to "C.UTF-8",
    )

    fun run(reset: Boolean = false): List<ProvisionStep> = buildList {
        add(step("Dossiers de travail") {
            listOf("", "bin", "run/req", "run/resp", "logs", "tmp").forEach { rel ->
                val dir = if (rel.isEmpty()) home else File(home, rel)
                if (!dir.isDirectory && !dir.mkdirs()) throw IOException("création impossible : ${dir.name}")
            }
            "home, bin, run, logs, tmp"
        })
        add(step("Commande adb-guard") {
            File(home, "bin/adb-guard.sh").writeText(readAsset("shell/adb-guard-client.sh"))
            "bin/adb-guard.sh"
        })
        add(step("Profil du terminal") {
            File(home, ".profile").writeText(readAsset("shell/profile.sh"))
            ".profile"
        })
        add(step("Documentation") {
            File(home, "README-TERMINAL.txt").writeText(readAsset("shell/README-TERMINAL.txt"))
            "README-TERMINAL.txt"
        })
        add(step("Politique de sécurité") {
            val f = File(filesDir, "policy.conf")
            if (reset || !f.exists()) {
                f.writeText(readAsset("policy.conf"))
                "politique par défaut écrite"
            } else {
                "politique conservée"
            }
        })
        add(step("Mémoire de l'agent") {
            val f = File(home, "AGENT_MEMORY.md")
            if (reset || !f.exists()) {
                f.writeText(readAsset("AGENT_MEMORY.md"))
                "AGENT_MEMORY.md écrit"
            } else {
                "AGENT_MEMORY.md conservé"
            }
        })
        add(step("Outils du système") {
            val tools = "cat mv rm mkdir date sleep printf head tr"
            val missing = runShell("for c in $tools; do command -v \$c >/dev/null 2>&1 || echo \$c; done")
            if (missing.isNotBlank()) throw IOException("outils manquants : ${missing.trim().replace('\n', ' ')}")
            "sh et $tools disponibles"
        })
    }

    /**
     * Test de bout en bout : le script adb-guard du terminal interroge le moteur de l'application
     * (qui doit déjà tourner) et obtient la réponse locale de « devices ».
     */
    fun selfTest(): ProvisionStep = step("Liaison terminal ↔ moteur") {
        val out = runShell("sh \"\$HOME/bin/adb-guard.sh\" devices", 12)
        if (!out.contains("root-local")) throw IOException("pas de réponse du moteur (${out.trim().take(80)})")
        "adb-guard devices répond"
    }

    private fun runShell(script: String, timeoutSeconds: Long = 10): String {
        val pb = ProcessBuilder(shellPath, "-c", script).directory(home).redirectErrorStream(true)
        pb.environment().putAll(environment())
        val process = pb.start()
        val text = StringBuilder()
        val reader = Thread { text.append(process.inputStream.bufferedReader().readText()) }.apply { start() }
        if (!process.waitFor(timeoutSeconds, TimeUnit.SECONDS)) {
            process.destroyForcibly()
            reader.join(500)
            throw IOException("délai dépassé")
        }
        reader.join(1000)
        return text.toString()
    }

    private inline fun step(name: String, block: () -> String): ProvisionStep = try {
        ProvisionStep(name, true, block())
    } catch (e: Exception) {
        ProvisionStep(name, false, e.message ?: e.javaClass.simpleName)
    }

    companion object {
        /** À incrémenter quand les fichiers installés changent : relance l'installation à la mise à jour. */
        const val VERSION = 1
    }
}
