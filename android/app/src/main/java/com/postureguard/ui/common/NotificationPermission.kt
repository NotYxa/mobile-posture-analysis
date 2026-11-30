package com.postureguard.ui.common

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalContext
import com.postureguard.push.Notifications

/**
 * Android 13+: asks once for permission to show notifications (friend requests, friends' alerts, challenges).
 * Use it only when it makes sense to the user, i.e. once they are signed in. If they say no, the app still
 * works: challenges are also found by polling, only the notifications outside the app are missing.
 */
@Composable
fun AskForNotificationPermission() {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(Unit) {
        if (!Notifications.canShow(context)) launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
}
