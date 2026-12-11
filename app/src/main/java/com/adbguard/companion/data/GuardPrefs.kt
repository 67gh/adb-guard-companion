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

    fun watchEnabled(c: Context): Boolean = prefs(c).getBoolean(KEY_WATCH, false)

    fun setWatchEnabled(c: Context, on: Boolean) = prefs(c).edit().putBoolean(KEY_WATCH, on).apply()
}
