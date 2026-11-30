package com.postureguard.push

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The data payloads exactly as the server sends them (cloud/app/routers/ in the server, all values are strings). */
class PushEventTest {

    @Test
    fun friendMessages() {
        assertEquals(PushEvent.FriendRequest(7), PushEvent.fromData(mapOf("type" to "friend_request", "friendship_id" to "7")))
        assertEquals(PushEvent.FriendAccepted(7), PushEvent.fromData(mapOf("type" to "friend_accepted", "friendship_id" to "7")))
    }

    @Test
    fun postureAlert() {
        assertEquals(
            PushEvent.PostureAlert("alice", 3),
            PushEvent.fromData(mapOf("type" to "posture_alert", "user_uid" to "alice", "alert_id" to "3")),
        )
    }

    @Test
    fun challengeAndResult() {
        assertEquals(PushEvent.Challenge(12), PushEvent.fromData(mapOf("type" to "task", "task_id" to "12")))
        assertEquals(
            PushEvent.ChallengeResult(12, "passed"),
            PushEvent.fromData(mapOf("type" to "task_result", "task_id" to "12", "status" to "passed")),
        )
    }

    @Test
    fun missingOrBadValuesDontCrash() {
        assertEquals(PushEvent.Challenge(null), PushEvent.fromData(mapOf("type" to "task", "task_id" to "abc")))
        assertEquals(PushEvent.FriendRequest(null), PushEvent.fromData(mapOf("type" to "friend_request")))
    }

    @Test
    fun unknownTypeIsIgnored() {
        assertNull(PushEvent.fromData(mapOf("type" to "something_new")))
        assertNull(PushEvent.fromData(emptyMap()))
    }
}
