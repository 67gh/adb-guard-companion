package com.adbguard.companion.service

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.adbguard.companion.MainActivity
import com.adbguard.companion.R
import com.adbguard.companion.data.AuditStatus
import com.adbguard.companion.data.PendingRequest

object GuardNotifications {
    private const val CHANNEL_REQUESTS = "requests"
    private const val CHANNEL_WATCH = "watch"
    const val ID_WATCH = 1

    fun ensureChannels(c: Context) {
        val nm = c.getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_REQUESTS, "Demandes de validation", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Commandes ADB en attente d'approbation"
                lockscreenVisibility = Notification.VISIBILITY_PRIVATE
            },
        )
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_WATCH, "Surveillance", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Notification permanente du service de surveillance"
            },
        )
    }

    private fun openApp(c: Context, requestId: String?, code: Int): PendingIntent {
        val intent = Intent(c, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        if (requestId != null) intent.putExtra(MainActivity.EXTRA_REQUEST_ID, requestId)
        return PendingIntent.getActivity(c, code, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    fun watching(c: Context): Notification =
        NotificationCompat.Builder(c, CHANNEL_WATCH)
            .setSmallIcon(R.drawable.ic_stat_guard)
            .setContentTitle("ADB Guard surveille les demandes")
            .setContentText("Les commandes sensibles déclencheront une notification")
            .setOngoing(true)
            .setContentIntent(openApp(c, null, 0))
            .build()

    private fun notificationId(requestId: String) = 1000 + (requestId.hashCode() and 0x7fffffff) % 1_000_000

    fun showRequest(c: Context, req: PendingRequest) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(c, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return

        val code = notificationId(req.id)
        val deny = PendingIntent.getBroadcast(
            c, code,
            Intent(c, DecisionReceiver::class.java).putExtra(DecisionReceiver.EXTRA_ID, req.id),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val title = if (req.status == AuditStatus.CONFIRM_UI) "Action sur l'interface à valider" else "Commande sensible à valider"
        val publicVersion = NotificationCompat.Builder(c, CHANNEL_REQUESTS)
            .setSmallIcon(R.drawable.ic_stat_guard)
            .setContentTitle("Validation ADB requise")
            .build()

        val builder = NotificationCompat.Builder(c, CHANNEL_REQUESTS)
            .setSmallIcon(R.drawable.ic_stat_guard)
            .setContentTitle(title)
            .setContentText("adb ${req.command}")
            .setStyle(NotificationCompat.BigTextStyle().bigText("adb ${req.command}"))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(publicVersion)
            .setAutoCancel(true)
            .setContentIntent(openApp(c, req.id, code))
            // L'approbation passe toujours par l'application (confirmation explicite) ;
            // le refus, sans risque, est possible directement.
            .addAction(0, "Refuser", deny)
            .addAction(0, "Examiner…", openApp(c, req.id, code))
        if (req.timeoutSeconds > 0) builder.setTimeoutAfter(req.timeoutSeconds * 1000L)

        try {
            NotificationManagerCompat.from(c).notify(code, builder.build())
        } catch (e: SecurityException) {
            // Permission retirée entre la vérification et l'envoi : rien à afficher.
        }
    }

    fun cancelRequest(c: Context, requestId: String) {
        NotificationManagerCompat.from(c).cancel(notificationId(requestId))
    }
}
