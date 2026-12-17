package com.postureguard.ui.friends

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.postureguard.ui.components.Gap
import com.postureguard.ui.components.Panel
import com.postureguard.ui.components.SectionLabel
import com.postureguard.ui.components.SmallButton
import com.postureguard.ui.formatTimeOfDay
import com.postureguard.ui.theme.StatusColors
import com.postureguard.ui.theme.White

/**
 * In-app banner for a favorite friend's 10-minute posture alert (push `posture_alert`).
 * Drawn over every screen; stays until the user presses OK (the system notification is shown as well).
 * "Send challenge" challenges that friend right away (same as the Challenge button in Friends).
 */
@Composable
fun FriendAlertBanner(
    alert: FriendAlert?,
    name: String?,
    onSendChallenge: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // While the banner slides away (alert already null) it keeps showing the last alert instead of going blank
    val last = remember { LastAlert() }
    if (alert != null) {
        last.alert = alert
        last.name = name
    }
    AnimatedVisibility(
        visible = alert != null,
        modifier = modifier,
        enter = slideInVertically { -it } + fadeIn(),
        exit = slideOutVertically { -it } + fadeOut(),
    ) {
        val shown = last.alert ?: return@AnimatedVisibility
        val who = last.name ?: "A friend"
        Panel(Modifier.widthIn(max = 640.dp).testTag(TAG_BANNER), color = StatusColors.Bad, contentColor = White) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    SectionLabel("Posture alert · ${formatTimeOfDay(shown.receivedAtMillis)}", color = White.copy(alpha = 0.75f))
                    Gap(4.dp)
                    Text("$who has been slouching for 10 minutes", style = MaterialTheme.typography.titleMedium)
                    Text(
                        detailText(shown, who),
                        style = MaterialTheme.typography.bodySmall,
                        color = White.copy(alpha = 0.85f),
                    )
                }
                Spacer(Modifier.width(16.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (shown.showChallengeButton) {
                        SmallButton(
                            text = if (shown.challenge == AlertChallenge.SENDING) "Sending…" else "Send challenge",
                            onClick = onSendChallenge,
                            primary = true,
                            enabled = shown.canSendChallenge,
                            modifier = Modifier.testTag(TAG_SEND_CHALLENGE),
                        )
                    }
                    SmallButton("OK", onClick = onDismiss, modifier = Modifier.testTag(TAG_OK))
                }
            }
        }
    }
}

private class LastAlert {
    var alert: FriendAlert? = null
    var name: String? = null
}

private fun detailText(alert: FriendAlert, who: String): String = when (alert.challenge) {
    AlertChallenge.SENT -> "Challenge sent to $who. You'll see the result when they answer."
    AlertChallenge.FAILED -> alert.challengeError ?: "Couldn't send the challenge"
    else -> if (alert.friendUid != null) "Send a challenge to help them sit up straight." else "Help them sit up straight."
}

const val TAG_BANNER = "friendAlertBanner"
const val TAG_SEND_CHALLENGE = "friendAlertSendChallenge"
const val TAG_OK = "friendAlertOk"
