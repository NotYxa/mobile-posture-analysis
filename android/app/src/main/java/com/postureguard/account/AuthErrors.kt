package com.postureguard.account

/** Why sign-in / sign-up failed. [message] is ready to show on screen. Plain Kotlin (unit-tested). */
enum class AuthError(val message: String) {
    INVALID_CREDENTIALS("Wrong email or password"),
    EMAIL_IN_USE("An account with this email already exists. Sign in instead."),
    WEAK_PASSWORD("Choose a password with at least 6 characters"),
    INVALID_EMAIL("Enter a valid email address"),
    TOO_MANY_ATTEMPTS("Too many attempts. Wait a moment and try again."),
    NETWORK("No connection. Check the internet and try again."),
    /** Firebase accepted the login, but our server could not register the user (it is signed out again). */
    SERVER("Couldn't reach the PostureGuard server. Try again in a moment."),
    /** Sign-up: the Firebase account exists now, only the server step failed -> next time use "Sign in". */
    SERVER_AFTER_SIGN_UP("Your account was created, but the server didn't answer. Sign in to finish."),
    UNKNOWN("Something went wrong. Try again."),
}

/**
 * Firebase Auth error codes (FirebaseAuthException.errorCode) -> [AuthError].
 * Newer Firebase versions report a wrong password AND an unknown email as ERROR_INVALID_CREDENTIAL
 * (on purpose, so nobody can test which emails have accounts).
 */
fun authErrorFromFirebaseCode(code: String?): AuthError = when (code) {
    "ERROR_INVALID_CREDENTIAL", "ERROR_WRONG_PASSWORD", "ERROR_USER_NOT_FOUND",
    "ERROR_INVALID_LOGIN_CREDENTIALS", "ERROR_USER_DISABLED" -> AuthError.INVALID_CREDENTIALS
    "ERROR_EMAIL_ALREADY_IN_USE" -> AuthError.EMAIL_IN_USE
    "ERROR_WEAK_PASSWORD" -> AuthError.WEAK_PASSWORD
    "ERROR_INVALID_EMAIL", "ERROR_MISSING_EMAIL" -> AuthError.INVALID_EMAIL
    "ERROR_TOO_MANY_REQUESTS" -> AuthError.TOO_MANY_ATTEMPTS
    "ERROR_NETWORK_REQUEST_FAILED" -> AuthError.NETWORK
    else -> AuthError.UNKNOWN
}

/** Result of [AccountRepository.signIn] / [AccountRepository.signUp]. */
sealed interface SignInResult {
    data class Success(val account: Account) : SignInResult
    data class Failure(val error: AuthError) : SignInResult
}
