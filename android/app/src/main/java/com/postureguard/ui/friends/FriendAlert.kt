package com.postureguard.ui.friends

/** Sending a challenge straight from a friend's posture alert banner. */
enum class AlertChallenge { NOT_SENT, SENDING, SENT, FAILED }

/**
 * A friend who marked me as favorite has slouched for 10 minutes (push `posture_alert`).
 * Plain Kotlin (unit-tested): the banner reads it, [FriendsViewModel] changes it.
 */
data class FriendAlert(
    /** null if the push came without the sender (then there is nobody to challenge). */
    val friendUid: String?,
    val receivedAtMillis: Long,
    val challenge: AlertChallenge = AlertChallenge.NOT_SENT,
    /** Why the last send failed, ready for the screen. */
    val challengeError: String? = null,
) {
    /** "Send challenge" button: shown until the challenge went out; disabled while it is being sent. */
    val showChallengeButton: Boolean get() = friendUid != null && challenge != AlertChallenge.SENT
    val canSendChallenge: Boolean get() = showChallengeButton && challenge != AlertChallenge.SENDING

    fun sending() = copy(challenge = AlertChallenge.SENDING, challengeError = null)
    fun sent() = copy(challenge = AlertChallenge.SENT, challengeError = null)
    fun failed(message: String?) = copy(challenge = AlertChallenge.FAILED, challengeError = message ?: "Couldn't send the challenge")

    /** Same alert (not a newer one from the same friend that replaced it meanwhile). */
    fun isSameAs(other: FriendAlert?): Boolean =
        other != null && other.friendUid == friendUid && other.receivedAtMillis == receivedAtMillis
}

/**
 * Applies [change] to the current alert only if it is still [target]. A send that finishes late must not
 * mark a newer alert as "sent", nor bring back a banner the user already closed.
 */
fun FriendAlert?.updateIfSame(target: FriendAlert, change: (FriendAlert) -> FriendAlert): FriendAlert? =
    if (this != null && isSameAs(target)) change(this) else this
