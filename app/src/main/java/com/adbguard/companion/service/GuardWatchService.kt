package com.adbguard.companion.service

import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import com.adbguard.companion.data.GuardPrefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Service de premier plan : surveille pending/ toutes les 2 s et notifie chaque nouvelle demande.
 * Le SAF ne permet pas FileObserver sur un dossier choisi par l'utilisateur, d'où l'interrogation périodique.
 */
class GuardWatchService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var loop: Job? = null
    private val notified = mutableSetOf<String>()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        GuardNotifications.ensureChannels(this)
        val notification = GuardNotifications.watching(this)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(GuardNotifications.ID_WATCH, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(GuardNotifications.ID_WATCH, notification)
        }
        if (!GuardPrefs.watchEnabled(this)) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (loop?.isActive != true) loop = scope.launch { watch() }
        return START_STICKY
    }

    private suspend fun watch() {
        while (scope.isActive) {
            val folder = GuardPrefs.folder(this)
            if (folder != null) {
                val pending = runCatching { folder.listPending() }.getOrNull()
                if (pending != null) {
                    val ids = pending.map { it.id }.toSet()
                    pending.filter { it.id !in notified }.forEach {
                        GuardNotifications.showRequest(this, it)
                        notified += it.id
                    }
                    (notified - ids).forEach { GuardNotifications.cancelRequest(this, it) }
                    notified.retainAll(ids)
                }
            }
            delay(2_000)
        }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
