package com.adbguard.companion.data

import java.io.File
import java.io.IOException
import java.io.OutputStreamWriter
import kotlin.concurrent.thread

/**
 * Session de shell persistante (sh du système) reliée par des tubes : le répertoire courant,
 * les variables et les fonctions persistent d'une commande à l'autre. Sans pseudo-terminal :
 * pas de programmes plein écran (vi, top, less).
 */
class ShellSession(
    private val shellPath: String,
    private val workDir: File,
    private val env: Map<String, String>,
    private val onOutput: (String) -> Unit,
    private val onExit: (Int) -> Unit,
) {
    private var process: Process? = null
    private var writer: OutputStreamWriter? = null

    val isAlive: Boolean get() = process?.isAlive == true

    @Throws(IOException::class)
    fun start() {
        val pb = ProcessBuilder(shellPath).directory(workDir).redirectErrorStream(true)
        pb.environment().putAll(env)
        val p = pb.start()
        process = p
        writer = OutputStreamWriter(p.outputStream, Charsets.UTF_8)
        thread(name = "shell-output", isDaemon = true) {
            val reader = p.inputStream.reader(Charsets.UTF_8)
            val buf = CharArray(4096)
            try {
                while (true) {
                    val n = reader.read(buf)
                    if (n < 0) break
                    onOutput(String(buf, 0, n))
                }
            } catch (e: IOException) {
                // Le shell a été arrêté : fin normale de la lecture.
            }
            onExit(runCatching { p.waitFor() }.getOrDefault(-1))
        }
    }

    @Synchronized
    fun send(line: String): Boolean = try {
        writer?.apply { write(line); write("\n"); flush() } != null
    } catch (e: IOException) {
        false
    }

    fun stop() {
        process?.destroy()
    }
}
