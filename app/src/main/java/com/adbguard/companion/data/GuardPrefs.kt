package com.adbguard.companion.data

import android.content.Context
import android.net.Uri

/** Réglages non sensibles : URI du dossier choisi et état de la surveillance. */
object GuardPrefs {
    private const val FILE = "guard"
    private const val KEY_TREE = "tree_uri"
    private const val KEY_WATCH = "watch_enabled"

    private fun prefs(c: Context) = c.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun treeUri(c: Context): Uri? = prefs(c).getString(KEY_TREE, null)?.let(Uri::parse)

    fun setTreeUri(c: Context, uri: Uri) = prefs(c).edit().putString(KEY_TREE, uri.toString()).apply()

    fun folder(c: Context): GuardFolder? = treeUri(c)?.let { GuardFolder(c.applicationContext, it) }

    fun watchEnabled(c: Context): Boolean = prefs(c).getBoolean(KEY_WATCH, false)

    fun setWatchEnabled(c: Context, on: Boolean) = prefs(c).edit().putBoolean(KEY_WATCH, on).apply()
}
