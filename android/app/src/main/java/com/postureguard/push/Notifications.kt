package com.postureguard.push

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.postureguard.MainActivity
import com.postureguard.R

/** Shows the server's push messages (friend requests, alerts, challenges) as Android notifications. */
object Notifications {

    /** Same id as in AndroidManifest.xml (default channel for messages shown while the app is in the background). */
    const val CHANNEL_ID = "friends"

    /** Android 8+: notifications need a channel. Safe to call many times. */
    fun createChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val channel = NotificationChannel(CHANNEL_ID, "Friends", NotificationManager.IMPORTANCE_DEFAULT).apply {
            description = "Friend requests, posture alerts from friends and challenges"
        }
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    /** Android 13+ asks the user before an app may show notifications. */
    fun canShow(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    fun show(context: Context, title: String, body: String, id: Int = System.currentTimeMillis().toInt()) {
        if (!canShow(context)) {
            Log.i(TAG, "Notification not shown (permission not granted): $title")
            return
        }
        createChannel(context)
        val openApp = PendingIntent.getActivity(
            context, 0,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setContentIntent(openApp)
            .setAutoCancel(true)
            .build()
        try {
            NotificationManagerCompat.from(context).notify(id, notification)
        } catch (e: SecurityException) { // permission revoked between the check and now
            Log.w(TAG, "Notification not shown: $e")
        }
    }

    private const val TAG = "Notifications"
}
