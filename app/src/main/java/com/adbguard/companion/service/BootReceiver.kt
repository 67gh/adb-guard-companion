package com.adbguard.companion.service

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.adbguard.companion.data.GuardPrefs

/** Relance la surveillance après un redémarrage, si l'utilisateur l'avait activée. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        if (!GuardPrefs.watchEnabled(context)) return
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        try {
            ContextCompat.startForegroundService(context, Intent(context, GuardWatchService::class.java))
        } catch (e: Exception) {
            // Démarrage refusé par le système : l'utilisateur le relancera en ouvrant l'application.
        }
    }
}
