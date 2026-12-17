package com.postureguard.ui.friends

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.postureguard.ui.theme.PostureGuardTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The friend's posture alert banner on a real device: what it shows and which buttons call what. */
@RunWith(AndroidJUnit4::class)
class FriendAlertBannerTest {

    @get:Rule
    val compose = createComposeRule()

    private var challengeClicks = 0
    private var dismissClicks = 0

    private fun show(alert: FriendAlert?, name: String? = "Alice") {
        compose.setContent {
            PostureGuardTheme {
                FriendAlertBanner(
                    alert = alert,
                    name = name,
                    onSendChallenge = { challengeClicks++ },
                    onDismiss = { dismissClicks++ },
                )
            }
        }
    }

    private val alert = FriendAlert(friendUid = "alice", receivedAtMillis = System.currentTimeMillis())

    @Test
    fun showsWhoIsSlouchingAndSendsTheChallenge() {
        show(alert)
        compose.onNodeWithText("Alice has been slouching for 10 minutes").assertIsDisplayed()
        compose.onNodeWithTag(TAG_SEND_CHALLENGE).assertIsDisplayed().assertIsEnabled().performClick()
        assertEquals(1, challengeClicks)
        assertEquals(0, dismissClicks)
    }

    @Test
    fun okClosesTheBanner() {
        show(alert)
        compose.onNodeWithTag(TAG_OK).performClick()
        assertEquals(1, dismissClicks)
        assertEquals(0, challengeClicks)
    }

    @Test
    fun whileSendingTheButtonIsDisabled() {
        show(alert.sending())
        compose.onNodeWithTag(TAG_SEND_CHALLENGE).assertTextContains("Sending…").assertIsNotEnabled().performClick()
        assertEquals(0, challengeClicks)
    }

    @Test
    fun afterSendingTheButtonIsGoneAndItSaysSo() {
        show(alert.sending().sent())
        compose.onNodeWithTag(TAG_SEND_CHALLENGE).assertDoesNotExist()
        compose.onNodeWithText("Challenge sent to Alice", substring = true).assertIsDisplayed()
        compose.onNodeWithTag(TAG_OK).assertIsDisplayed()
    }

    @Test
    fun failedSendShowsTheErrorAndAllowsRetry() {
        show(alert.sending().failed("not a friend"))
        compose.onNodeWithText("not a friend").assertIsDisplayed()
        compose.onNodeWithTag(TAG_SEND_CHALLENGE).assertTextContains("Send challenge").assertIsEnabled().performClick()
        assertEquals(1, challengeClicks)
    }

    @Test
    fun alertWithoutSenderHasNoChallengeButton() {
        show(FriendAlert(friendUid = null, receivedAtMillis = System.currentTimeMillis()), name = null)
        compose.onNodeWithText("A friend has been slouching for 10 minutes").assertIsDisplayed()
        compose.onNodeWithTag(TAG_SEND_CHALLENGE).assertDoesNotExist()
    }

    @Test
    fun noAlertNoBanner() {
        show(null)
        compose.onNodeWithTag(TAG_BANNER).assertDoesNotExist()
    }
}
