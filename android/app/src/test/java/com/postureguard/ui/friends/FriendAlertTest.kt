package com.postureguard.ui.friends

import com.postureguard.cloud.Friendship
import com.postureguard.cloud.UserProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class FriendAlertTest {

    private val alert = FriendAlert(friendUid = "alice", receivedAtMillis = 1_000)

    @Test
    fun newAlertOffersChallenge() {
        assertEquals(AlertChallenge.NOT_SENT, alert.challenge)
        assertTrue(alert.showChallengeButton)
        assertTrue(alert.canSendChallenge)
    }

    @Test
    fun alertWithoutSenderHasNobodyToChallenge() {
        val anonymous = FriendAlert(friendUid = null, receivedAtMillis = 1_000)
        assertFalse(anonymous.showChallengeButton)
        assertFalse(anonymous.canSendChallenge)
    }

    @Test
    fun sendingDisablesTheButtonSoItIsNotSentTwice() {
        val sending = alert.sending()
        assertTrue(sending.showChallengeButton)
        assertFalse(sending.canSendChallenge)
    }

    @Test
    fun sentHidesTheButton() {
        val sent = alert.sending().sent()
        assertEquals(AlertChallenge.SENT, sent.challenge)
        assertFalse(sent.showChallengeButton)
        assertFalse(sent.canSendChallenge)
    }

    @Test
    fun failedShowsTheErrorAndAllowsRetry() {
        val failed = alert.sending().failed("No connection. Check the internet and try again.")
        assertEquals("No connection. Check the internet and try again.", failed.challengeError)
        assertTrue(failed.canSendChallenge)
        assertEquals("Couldn't send the challenge", alert.failed(null).challengeError)
        assertNull("retrying clears the old error", failed.sending().challengeError)
    }

    @Test
    fun lateResultUpdatesTheSameAlert() {
        val target = alert.sending()
        assertEquals(AlertChallenge.SENT, target.updateIfSame(target) { it.sent() }?.challenge)
    }

    @Test
    fun lateResultDoesNotTouchANewerAlertFromTheSameFriend() {
        val target = alert.sending()
        val newer = FriendAlert(friendUid = "alice", receivedAtMillis = 2_000)
        assertSame(newer, newer.updateIfSame(target) { it.sent() })
    }

    @Test
    fun lateResultDoesNotBringBackADismissedBanner() {
        val dismissed: FriendAlert? = null
        assertNull(dismissed.updateIfSame(alert.sending()) { it.sent() })
    }

    @Test
    fun bannerNameComesFromTheFriendList() {
        val alice = Friendship(1, UserProfile("alice", "alice@test.com", "Alice"), "accepted", "outgoing", true)
        val state = FriendsUiState(friendships = listOf(alice), friendAlert = alert)
        assertEquals("Alice", state.friendAlertName)
    }

    @Test
    fun bannerNameFallsBackWhileTheListIsLoading() {
        assertEquals("A friend", FriendsUiState(friendAlert = alert).friendAlertName)
        assertNull("no alert, no banner", FriendsUiState().friendAlertName)
    }
}
