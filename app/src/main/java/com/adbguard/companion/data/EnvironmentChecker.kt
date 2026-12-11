package com.adbguard.companion.data

import android.content.ContentResolver
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.core.content.ContextCompat

enum class CheckState { OK, WARN, FAIL, UNKNOWN }

data class CheckItem(val title: String, val state: CheckState, val detail: String)

object EnvironmentChecker {
    const val TERMUX = "com.termux"
    private const val ADB_WIFI_ENABLED = "adb_wifi_enabled" // clé non publique : lecture tentée, jamais supposée

    /** Gestionnaires root connus (visibles grâce aux <queries> du manifeste). */
    private val ROOT_MANAGERS = linkedMapOf(
        "me.weishu.kernelsu" to "KernelSU",
        "com.rifsxd.ksunext" to "KernelSU Next",
        "com.topjohnwu.magisk" to "Magisk",
        "me.bmax.apatch" to "APatch",
    )

    private fun isInstalled(context: Context, pkg: String): Boolean = try {
        @Suppress("DEPRECATION")
        context.packageManager.getPackageInfo(pkg, 0)
        true
    } catch (e: PackageManager.NameNotFoundException) {
        false
    }

    fun run(context: Context, folder: GuardFolder?, backend: Backend, rootCheck: RootCheck?): List<CheckItem> = buildList {
        val sdk = Build.VERSION.SDK_INT
        add(
            CheckItem(
                "Mode",
                CheckState.OK,
                if (backend == Backend.ROOT) "Root (su) — débogage sans fil non utilisé" else "ADB sans fil (127.0.0.1)",
            ),
        )
        if (backend == Backend.ADB) {
            add(
                CheckItem(
                    "Version d'Android",
                    if (sdk >= 30) CheckState.OK else CheckState.FAIL,
                    "Android ${Build.VERSION.RELEASE} (API $sdk)" +
                        if (sdk < 30) " — le débogage sans fil exige Android 11 (utilisez le mode root)" else "",
                ),
            )
            val cr = context.contentResolver
            add(globalCheck(cr, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, "Options pour les développeurs"))
            add(globalCheck(cr, Settings.Global.ADB_ENABLED, "Débogage ADB"))
            add(globalCheck(cr, ADB_WIFI_ENABLED, "Débogage sans fil"))

            val cm = context.getSystemService(ConnectivityManager::class.java)
            val caps = cm?.getNetworkCapabilities(cm.activeNetwork)
            val wifi = caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
            add(
                CheckItem(
                    "Wi-Fi",
                    if (wifi) CheckState.OK else CheckState.WARN,
                    if (wifi) "Connecté" else "Le débogage sans fil exige une connexion Wi-Fi",
                ),
            )
        } else {
            add(CheckItem("Version d'Android", CheckState.OK, "Android ${Build.VERSION.RELEASE} (API $sdk)"))
            val managers = ROOT_MANAGERS.filterKeys { isInstalled(context, it) }.values
            add(
                CheckItem(
                    "Gestionnaire root",
                    if (managers.isNotEmpty()) CheckState.OK else CheckState.UNKNOWN,
                    if (managers.isNotEmpty()) managers.joinToString() + " détecté"
                    else "Aucun gestionnaire connu détecté (le test dans Termux fait foi)",
                ),
            )
            add(
                when {
                    rootCheck == null -> CheckItem("Root pour Termux", CheckState.WARN,
                        "Non testé : onglet Déploiement > « Tester le root dans Termux »")
                    !rootCheck.root -> CheckItem("Root pour Termux", CheckState.FAIL,
                        "Refusé ou absent (${rootCheck.date}) : accordez le root à Termux dans le gestionnaire")
                    else -> CheckItem("Root pour Termux", CheckState.OK, "Accordé (${rootCheck.date})")
                },
            )
            if (rootCheck?.root == true) {
                add(
                    CheckItem(
                        "su vers l'utilisateur shell (uid 2000)",
                        if (rootCheck.shellUid) CheckState.OK else CheckState.WARN,
                        if (rootCheck.shellUid) "Pris en charge" else "Non pris en charge : choisissez « root complet (uid 0) »",
                    ),
                )
            }
        }

        val termux = isInstalled(context, TERMUX)
        add(CheckItem("Termux", if (termux) CheckState.OK else CheckState.FAIL, if (termux) "Installé" else "Non installé"))
        if (termux) {
            val pm = context.getSystemService(PowerManager::class.java)
            val ignoring = pm?.isIgnoringBatteryOptimizations(TERMUX) == true
            add(
                CheckItem(
                    "Batterie (Termux)",
                    if (ignoring) CheckState.OK else CheckState.WARN,
                    if (ignoring) "Non restreint" else "Optimisé : Android peut suspendre l'agent",
                ),
            )
            val runCommand = ContextCompat.checkSelfPermission(context, TermuxBridge.PERMISSION) ==
                PackageManager.PERMISSION_GRANTED
            add(
                CheckItem(
                    "Permission « Exécuter des commandes dans Termux »",
                    if (runCommand) CheckState.OK else CheckState.WARN,
                    if (runCommand) "Accordée" else "Pas encore accordée : demandée au premier bouton Termux",
                ),
            )
            add(
                CheckItem(
                    "Affichage par-dessus les autres apps (Termux)",
                    CheckState.UNKNOWN,
                    "Illisible depuis une autre application : activez-le via « Premiers pas »",
                ),
            )
            add(
                CheckItem(
                    "allow-external-apps (Termux)",
                    CheckState.UNKNOWN,
                    "Illisible depuis une autre application : appliquez les prérequis de « Premiers pas »",
                ),
            )
        }

        when {
            folder == null -> add(CheckItem("Dossier partagé", CheckState.FAIL, "Aucun dossier choisi (onglet Déploiement)"))
            !folder.isAccessible() -> add(CheckItem("Dossier partagé", CheckState.FAIL, "Accès perdu : choisissez à nouveau le dossier"))
            else -> {
                add(CheckItem("Dossier partagé", CheckState.OK, folder.treeDocumentId()))
                val install = runCatching { folder.readStatus("install-status.txt") }.getOrNull()
                add(
                    when {
                        install == null -> CheckItem("adb-guard dans Termux", CheckState.WARN,
                            "Pas encore installé (onglet Déploiement, étape 3)")
                        install.ok -> CheckItem("adb-guard dans Termux", CheckState.OK, "Installé (${install.date})")
                        else -> CheckItem("adb-guard dans Termux", CheckState.FAIL, "${install.detail} (${install.date})")
                    },
                )
                for (name in listOf("adb-guard.sh", "policy.conf", "guard.conf", "AGENT_MEMORY.md")) {
                    val present = folder.hasFile(name)
                    add(CheckItem(name, if (present) CheckState.OK else CheckState.WARN, if (present) "Présent" else "Absent : lancez le déploiement"))
                }
                val size = folder.auditSize()
                if (size < 0) {
                    add(CheckItem("audit.log", CheckState.WARN, "Absent"))
                } else {
                    val last = folder.readAudit(1).firstOrNull()
                    add(
                        CheckItem(
                            "audit.log",
                            CheckState.OK,
                            "$size octets" + (last?.let { " — dernier : ${it.rawStatus} ${it.timestamp}" } ?: " — vide"),
                        ),
                    )
                }
            }
        }
    }

    private fun globalCheck(cr: ContentResolver, key: String, title: String): CheckItem {
        val value = try {
            Settings.Global.getInt(cr, key)
        } catch (e: Settings.SettingNotFoundException) {
            null
        } catch (e: SecurityException) {
            null
        }
        return when (value) {
            null -> CheckItem(title, CheckState.UNKNOWN, "Non lisible par une application ordinaire : vérifiez dans les réglages")
            0 -> CheckItem(title, CheckState.WARN, "Désactivé")
            else -> CheckItem(title, CheckState.OK, "Activé")
        }
    }
}
