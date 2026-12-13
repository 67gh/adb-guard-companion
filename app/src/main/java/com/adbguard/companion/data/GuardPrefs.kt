package com.adbguard.companion.data

import android.content.Context
import android.net.Uri

/** Réglages non sensibles : URI du dossier choisi et état de la surveillance. */
object GuardPrefs {
    private const val FILE = "guard"
    private const val KEY_TREE = "tree_uri"
    private const val KEY_WATCH = "watch_enabled"
    private const val KEY_BACKEND = "backend"
    private const val KEY_ROOT_UID = "root_uid"
    private const val KEY_TIMEOUT = "timeout"
    private const val KEY_AUTH = "require_auth"
    private const val KEY_CONSOLE = "show_console"
    private const val KEY_PROVISIONED = "provisioned_version"
    private const val KEY_MODEL = "agent_model"
    private const val KEY_CONSENT = "agent_consent"
    private const val KEY_ADVANCED = "advanced"
    private const val KEY_RC_ROOT = "rc_root"
    private const val KEY_RC_UID = "rc_uid"
    private const val KEY_RC_DATE = "rc_date"
    private const val KEY_RC_DETAIL = "rc_detail"

    private fun prefs(c: Context) = c.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun treeUri(c: Context): Uri? = prefs(c).getString(KEY_TREE, null)?.let(Uri::parse)

    fun setTreeUri(c: Context, uri: Uri) = prefs(c).edit().putString(KEY_TREE, uri.toString()).apply()

    fun folder(c: Context): GuardFolder? = treeUri(c)?.let { GuardFolder(c.applicationContext, it) }

    fun backend(c: Context): Backend =
        if (prefs(c).getString(KEY_BACKEND, "adb") == "root") Backend.ROOT else Backend.ADB

    fun setBackend(c: Context, b: Backend) =
        prefs(c).edit().putString(KEY_BACKEND, if (b == Backend.ROOT) "root" else "adb").apply()

    fun rootUid(c: Context): Int = prefs(c).getInt(KEY_ROOT_UID, 2000)

    fun setRootUid(c: Context, uid: Int) = prefs(c).edit().putInt(KEY_ROOT_UID, if (uid == 0) 0 else 2000).apply()

    fun timeout(c: Context): Int = prefs(c).getInt(KEY_TIMEOUT, 120)

    fun setTimeout(c: Context, seconds: Int) = prefs(c).edit().putInt(KEY_TIMEOUT, seconds.coerceIn(5, 3600)).apply()

    /** Authentification (empreinte ou code de l'appareil) avant chaque approbation. Activée par défaut. */
    fun requireAuth(c: Context): Boolean = prefs(c).getBoolean(KEY_AUTH, true)

    fun setRequireAuth(c: Context, on: Boolean) = prefs(c).edit().putBoolean(KEY_AUTH, on).apply()

    fun agentModel(c: Context): String = prefs(c).getString(KEY_MODEL, AnthropicClient.DEFAULT_MODEL) ?: AnthropicClient.DEFAULT_MODEL

    fun setAgentModel(c: Context, model: String) = prefs(c).edit().putString(KEY_MODEL, model).apply()

    /** Accord de l'utilisateur pour l'envoi des sorties de commandes et du contenu d'écran à l'API. */
    fun agentConsent(c: Context): Boolean = prefs(c).getBoolean(KEY_CONSENT, false)

    fun setAgentConsent(c: Context, on: Boolean) = prefs(c).edit().putBoolean(KEY_CONSENT, on).apply()

    fun showConsole(c: Context): Boolean = prefs(c).getBoolean(KEY_CONSOLE, true)

    /** Version de l'environnement du terminal installée (0 = jamais installé). */
    fun provisioned(c: Context): Int = prefs(c).getInt(KEY_PROVISIONED, 0)

    fun setProvisioned(c: Context, version: Int) = prefs(c).edit().putInt(KEY_PROVISIONED, version).apply()

    fun setShowConsole(c: Context, on: Boolean) = prefs(c).edit().putBoolean(KEY_CONSOLE, on).apply()

    /** Options Termux / agent externe. Activé d'office pour qui avait déjà choisi un dossier partagé. */
    fun advanced(c: Context): Boolean =
        if (prefs(c).contains(KEY_ADVANCED)) prefs(c).getBoolean(KEY_ADVANCED, false) else treeUri(c) != null

    fun setAdvanced(c: Context, on: Boolean) = prefs(c).edit().putBoolean(KEY_ADVANCED, on).apply()

    /** Dernier test root réalisé par l'application elle-même. */
    fun rootCheck(c: Context): RootCheck? {
        val date = prefs(c).getString(KEY_RC_DATE, null) ?: return null
        return RootCheck(
            root = prefs(c).getBoolean(KEY_RC_ROOT, false),
            shellUid = prefs(c).getBoolean(KEY_RC_UID, false),
            date = date,
            detail = prefs(c).getString(KEY_RC_DETAIL, "").orEmpty(),
        )
    }

    fun setRootCheck(c: Context, rc: RootCheck) = prefs(c).edit()
        .putBoolean(KEY_RC_ROOT, rc.root).putBoolean(KEY_RC_UID, rc.shellUid)
        .putString(KEY_RC_DATE, rc.date).putString(KEY_RC_DETAIL, rc.detail).apply()

    fun watchEnabled(c: Context): Boolean = prefs(c).getBoolean(KEY_WATCH, false)

    fun setWatchEnabled(c: Context, on: Boolean) = prefs(c).edit().putBoolean(KEY_WATCH, on).apply()
}
