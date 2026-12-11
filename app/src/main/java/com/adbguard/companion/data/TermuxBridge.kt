package com.adbguard.companion.data

import android.content.Context
import android.content.Intent

/**
 * Lance un script dans Termux via son API publique RUN_COMMAND.
 * Prérequis côté utilisateur : permission « Exécuter des commandes dans Termux » accordée
 * à cette application, et « allow-external-apps = true » dans ~/.termux/termux.properties.
 */
object TermuxBridge {
    const val PERMISSION = "com.termux.permission.RUN_COMMAND"
    private const val BASH = "/data/data/com.termux/files/usr/bin/bash"

    fun runScript(context: Context, scriptPath: String, args: List<String>): Result<Unit> = runCatching {
        val intent = Intent("com.termux.RUN_COMMAND").apply {
            setClassName(EnvironmentChecker.TERMUX, "com.termux.app.RunCommandService")
            putExtra("com.termux.RUN_COMMAND_PATH", BASH)
            putExtra("com.termux.RUN_COMMAND_ARGUMENTS", (listOf(scriptPath) + args).toTypedArray())
            putExtra("com.termux.RUN_COMMAND_WORKDIR", GuardParsers.TERMUX_HOME)
            // Session visible : l'utilisateur voit la sortie de chaque commande.
            putExtra("com.termux.RUN_COMMAND_BACKGROUND", false)
            putExtra("com.termux.RUN_COMMAND_SESSION_ACTION", "0")
        }
        context.startService(intent) ?: throw IllegalStateException("service RUN_COMMAND de Termux introuvable")
        Unit
    }
}
