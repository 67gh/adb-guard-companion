package com.adbguard.companion.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.adbguard.companion.data.GuardParsers
import com.adbguard.companion.data.GuardPrefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** Non exporté : ne reçoit que les PendingIntent de l'application. Gère uniquement le refus. */
class DecisionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getStringExtra(EXTRA_ID) ?: return
        if (!GuardParsers.isValidId(id)) return
        val app = context.applicationContext
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                GuardPrefs.folder(app)?.respond(id, approve = false)
            } catch (e: Exception) {
                // Dossier inaccessible : la demande expirera et sera refusée par le script.
            } finally {
                GuardNotifications.cancelRequest(app, id)
                pending.finish()
            }
        }
    }

    companion object {
        const val EXTRA_ID = "com.adbguard.companion.extra.ID"
    }
}
