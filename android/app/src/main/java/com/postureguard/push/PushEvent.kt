package com.postureguard.push

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/**
 * What a push notification from the server is about. The server puts these in the FCM `data` payload
 * (cloud/README.md, "Push notifications"); all values arrive as strings. Plain Kotlin (unit-tested).
 */
sealed interface PushEvent {
    /** Someone sent me a friend request. */
    data class FriendRequest(val friendshipId: Int?) : PushEvent
    /** Someone accepted my friend request. */
    data class FriendAccepted(val friendshipId: Int?) : PushEvent
    /** A friend who marked me as favorite has slouched for 10 minutes. */
    data class PostureAlert(val userUid: String?, val alertId: Int?) : PushEvent
    /** A friend challenged me to hold good posture for 5 s. */
    data class Challenge(val taskId: Int?) : PushEvent
    /** A challenge I sent was answered ("passed" / "failed"). */
    data class ChallengeResult(val taskId: Int?, val status: String?) : PushEvent

    companion object {
        /** null for messages without a known `type` (they are still shown as notifications). */
        fun fromData(data: Map<String, String>): PushEvent? = when (data["type"]) {
            "friend_request" -> FriendRequest(data.int("friendship_id"))
            "friend_accepted" -> FriendAccepted(data.int("friendship_id"))
            "posture_alert" -> PostureAlert(data["user_uid"], data.int("alert_id"))
            "task" -> Challenge(data.int("task_id"))
            "task_result" -> ChallengeResult(data.int("task_id"), data["status"])
            else -> null
        }

        private fun Map<String, String>.int(key: String): Int? = this[key]?.toIntOrNull()
    }
}

/**
 * Push events received while the app is running, for screens that want to react at once
 * (e.g. refresh the friend list or check for a challenge) instead of waiting for the next poll.
 */
object PushEvents {
    private val _events = MutableSharedFlow<PushEvent>(extraBufferCapacity = 16)
    val events: SharedFlow<PushEvent> = _events.asSharedFlow()

    fun emit(event: PushEvent) {
        _events.tryEmit(event)
    }
}
