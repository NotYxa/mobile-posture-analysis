package com.postureguard.account

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AuthErrorsTest {

    @Test
    fun wrongPasswordAndUnknownEmailLookTheSame() {
        // Firebase deliberately doesn't tell whether an email has an account
        for (code in listOf("ERROR_INVALID_CREDENTIAL", "ERROR_WRONG_PASSWORD", "ERROR_USER_NOT_FOUND")) {
            assertEquals(code, AuthError.INVALID_CREDENTIALS, authErrorFromFirebaseCode(code))
        }
    }

    @Test
    fun signUpProblems() {
        assertEquals(AuthError.EMAIL_IN_USE, authErrorFromFirebaseCode("ERROR_EMAIL_ALREADY_IN_USE"))
        assertEquals(AuthError.WEAK_PASSWORD, authErrorFromFirebaseCode("ERROR_WEAK_PASSWORD"))
        assertEquals(AuthError.INVALID_EMAIL, authErrorFromFirebaseCode("ERROR_INVALID_EMAIL"))
    }

    @Test
    fun throttlingNetworkAndUnknown() {
        assertEquals(AuthError.TOO_MANY_ATTEMPTS, authErrorFromFirebaseCode("ERROR_TOO_MANY_REQUESTS"))
        assertEquals(AuthError.NETWORK, authErrorFromFirebaseCode("ERROR_NETWORK_REQUEST_FAILED"))
        assertEquals(AuthError.UNKNOWN, authErrorFromFirebaseCode("ERROR_SOMETHING_NEW"))
        assertEquals(AuthError.UNKNOWN, authErrorFromFirebaseCode(null))
    }

    @Test
    fun everyErrorHasAMessageForTheScreen() {
        AuthError.entries.forEach { assertTrue(it.name, it.message.isNotBlank()) }
    }

    @Test
    fun emailCheck() {
        assertTrue(Account.isValidEmail("nuno@example.com"))
        assertTrue(Account.isValidEmail("  emilia.u@pw.edu.pl "))
        assertFalse(Account.isValidEmail("nuno"))
        assertFalse(Account.isValidEmail("nuno@example"))
        assertFalse(Account.isValidEmail("a b@example.com"))
    }
}
