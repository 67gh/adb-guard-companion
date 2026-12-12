package com.adbguard.companion.data

/** Traduit les commandes propres à ADB Guard saisies au début d'une ligne du terminal intégré. */
object TerminalInput {
    private const val CLIENT = "sh \"\$HOME/bin/adb-guard.sh\""

    fun rewrite(line: String): String {
        val trimmed = line.trim()
        return when {
            trimmed == "adb-guard-help" -> "cat \"\$HOME/README-TERMINAL.txt\""
            trimmed == "adb-guard" -> CLIENT
            trimmed.startsWith("adb-guard ") -> CLIENT + trimmed.removePrefix("adb-guard")
            else -> line
        }
    }
}
