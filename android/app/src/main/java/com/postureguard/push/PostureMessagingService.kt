package com.postureguard.push

import android.util.Log
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import com.postureguard.account.AccountRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Receives push notifications from Firebase Cloud Messaging (sent by our server, cloud/app/push.py).
 *
 * - App in the BACKGROUND: Android shows the notification by itself (title + body from the server) on the
 *   channel set in the manifest; tapping it opens the app. This service is not called.
 * - App in the FOREGROUND: Android shows nothing, so [onMessageReceived] shows it and also tells the running
 *   screens through [PushEvents] (e.g. the challenge card appears at once instead of at the next poll).
 * - [onNewToken]: Firebase gave this phone a new push address -> send it to the server.
 */
class PostureMessagingService : FirebaseMessagingService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onNewToken(token: String) {
        Log.i(TAG, "New push token")
        scope.launch { AccountRepository(applicationContext).uploadPushToken(token) } // no-op when signed out
    }

    override fun onMessageReceived(message: RemoteMessage) {
        val event = PushEvent.fromData(message.data)
        Log.i(TAG, "Push received: ${message.data["type"]} -> $event")
        event?.let(PushEvents::emit)
        message.notification?.let { n ->
            Notifications.show(applicationContext, n.title ?: "PostureGuard", n.body.orEmpty())
        }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private companion object {
        const val TAG = "Push"
    }
}
