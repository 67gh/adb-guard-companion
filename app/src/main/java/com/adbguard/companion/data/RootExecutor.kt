package com.adbguard.companion.data

import java.io.IOException
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

data class ExecResult(val exitCode: Int, val output: String, val timedOut: Boolean = false)

sealed interface Translation {
    /** Commande à exécuter via su. */
    data class Run(val shellCommand: String) : Translation
    /** Réponse locale, sans exécution. */
    data class Local(val text: String) : Translation
    data class Unsupported(val reason: String) : Translation
}

/**
 * Exécution intégrée par su (KernelSU, Magisk, APatch), sans Termux ni ADB.
 * Traduit les mêmes sous-commandes qu'adb-guard.sh en mode root : shell, exec-out, devices, get-state.
 */
object RootExecutor {
    private const val MAX_OUTPUT = 64 * 1024
    private val SERIAL_PREFIX = Regex("^-s\\s+\\S+\\s+")

    fun translate(command: String): Translation {
        val cmd = command.trim().replace(SERIAL_PREFIX, "")
        val sub = cmd.substringBefore(' ')
        val rest = cmd.substringAfter(' ', "").trim()
        return when (sub) {
            "devices" -> Translation.Local("List of devices attached\nroot-local\tdevice")
            "get-state" -> Translation.Local("device")
            "get-serialno" -> Translation.Local("root-local")
            "version" -> Translation.Local("ADB Guard : exécution intégrée par su")
            "shell", "exec-out" ->
                if (rest.isEmpty()) Translation.Unsupported("shell interactif") else Translation.Run(rest)
            "" -> Translation.Unsupported("commande vide")
            else -> Translation.Unsupported("adb $sub (utilisez « shell … » en mode intégré)")
        }
    }

    /** su -c "<cmd>" [uid], comme adb-guard.sh. uid 0 = root complet, sinon utilisateur indiqué. */
    fun run(shellCommand: String, rootUid: Int, timeoutSeconds: Long = 30): ExecResult {
        val args = mutableListOf("su", "-c", shellCommand)
        if (rootUid != 0) args += rootUid.toString()
        return try {
            val process = ProcessBuilder(args).redirectErrorStream(true).start()
            val out = StringBuilder()
            val reader = thread(name = "su-output") {
                process.inputStream.bufferedReader().use { r ->
                    val buf = CharArray(4096)
                    while (true) {
                        val n = r.read(buf)
                        if (n < 0) break
                        if (out.length < MAX_OUTPUT) out.append(buf, 0, n)
                    }
                }
            }
            if (!process.waitFor(timeoutSeconds, TimeUnit.SECONDS)) {
                process.destroyForcibly()
                reader.join(500)
                return ExecResult(-1, out.toString(), timedOut = true)
            }
            reader.join(1000)
            ExecResult(process.exitValue(), out.toString())
        } catch (e: IOException) {
            ExecResult(127, "su introuvable ou refusé : ${e.message}")
        }
    }

    /** Vérifie le root et la prise en charge de l'uid 2000 (utilisateur shell). */
    fun check(): RootCheck {
        val asRoot = run("id", 0, 20)
        val asShell = run("id", 2000, 20)
        return RootCheck(
            root = asRoot.output.contains("uid=0("),
            shellUid = asShell.output.contains("uid=2000("),
            date = Instant.now().truncatedTo(ChronoUnit.SECONDS).toString(),
            detail = asRoot.output.replace(Regex("[\\t\\r\\n]"), " ").trim().take(200),
        )
    }
}
