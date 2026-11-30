package com.postureguard.account

import android.content.Context
import android.util.Log
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.google.firebase.FirebaseNetworkException
import com.google.firebase.FirebaseTooManyRequestsException
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthException
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.UserProfileChangeRequest
import com.google.firebase.messaging.FirebaseMessaging
import com.postureguard.cloud.CloudApi
import com.postureguard.cloud.CloudException
import com.postureguard.settings.SettingsRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/** The signed-in user, as the screens show it. */
data class Account(
    val uid: String,
    val email: String,
    val displayName: String,
) {
    companion object {
        fun isValidEmail(email: String): Boolean = Regex("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$").matches(email.trim())
    }
}

private val Context.accountDataStore by preferencesDataStore(name = "account")

/**
 * Accounts (Nuno). Login with Firebase Authentication (email + password); the PostureGuard server verifies
 * the Firebase ID token on every request (cloud/app/auth.py).
 *
 * Signing in = Firebase login -> PUT /me on our server -> register this phone for push (FCM token).
 * [account] only emits a user once the server step succeeded, so screens never call the API with a user the
 * server doesn't know yet. The user stays signed in across app restarts (Firebase keeps the session).
 *
 * Every API call gets a fresh token through [idToken]: Firebase ID tokens expire after 1 hour and are renewed
 * automatically. Use [api] (or `CloudApi(url, accounts::idToken)`) instead of storing a token.
 */
class AccountRepository(context: Context) {

    private val appContext = context.applicationContext
    private val dataStore = appContext.accountDataStore
    private val settings = SettingsRepository(appContext)
    private val auth: FirebaseAuth = FirebaseAuth.getInstance()

    /** Firebase's current user, updated on sign-in / sign-out. */
    private val firebaseUser: Flow<FirebaseUser?> = callbackFlow {
        val listener = FirebaseAuth.AuthStateListener { trySend(it.currentUser) }
        auth.addAuthStateListener(listener) // also delivers the current state right away
        awaitClose { auth.removeAuthStateListener(listener) }
    }

    /** null = not signed in (or not registered on the server yet). */
    val account: Flow<Account?> = combine(firebaseUser, dataStore.data) { user, prefs ->
        if (user == null || prefs[UID] != user.uid) {
            null
        } else {
            Account(user.uid, user.email ?: prefs[EMAIL].orEmpty(), prefs[NAME].orEmpty())
        }
    }.distinctUntilChanged()

    // --- sign-in / sign-up / sign-out ---------------------------------------------------------------

    suspend fun signIn(email: String, password: String): SignInResult {
        val user: FirebaseUser = try {
            auth.signInWithEmailAndPassword(email.trim(), password).await().user
        } catch (e: Exception) {
            return SignInResult.Failure(toAuthError(e))
        } ?: return SignInResult.Failure(AuthError.UNKNOWN)
        return registerOnServer(user, displayName = null, error = AuthError.SERVER)
    }

    suspend fun signUp(displayName: String, email: String, password: String): SignInResult {
        val user: FirebaseUser = try {
            auth.createUserWithEmailAndPassword(email.trim(), password).await().user
        } catch (e: Exception) {
            return SignInResult.Failure(toAuthError(e))
        } ?: return SignInResult.Failure(AuthError.UNKNOWN)
        val name = displayName.trim().ifBlank { null }
        if (name != null) {
            try { // nice to have: the name also lives on our server, so a failure here is not fatal
                user.updateProfile(UserProfileChangeRequest.Builder().setDisplayName(name).build()).await()
            } catch (e: Exception) {
                Log.w(TAG, "Could not set the Firebase display name: $e")
            }
        }
        return registerOnServer(user, displayName = name, error = AuthError.SERVER_AFTER_SIGN_UP)
    }

    /** Firebase sends a "reset your password" email. Returns null on success. */
    suspend fun sendPasswordReset(email: String): AuthError? = try {
        auth.sendPasswordResetEmail(email.trim()).await()
        null
    } catch (e: Exception) {
        toAuthError(e)
    }

    /** Signs out and stops push notifications to this phone for this user. */
    suspend fun signOut() {
        try { // invalidates this phone's push address, so the server can't notify a signed-out user here
            withTimeoutOrNull(5_000) { FirebaseMessaging.getInstance().deleteToken().await() }
        } catch (e: Exception) {
            Log.w(TAG, "Could not delete the push token: $e")
        }
        auth.signOut()
        dataStore.edit { it.clear() }
    }

    // --- tokens and API -------------------------------------------------------------------------------

    /** Firebase ID token for "Authorization: Bearer ...", or null when signed out. Cached and renewed by Firebase. */
    suspend fun idToken(forceRefresh: Boolean = false): String? =
        auth.currentUser?.getIdToken(forceRefresh)?.await()?.token

    /** Client for the server address chosen in Settings, signed in as the current user. */
    suspend fun api(): CloudApi = CloudApi(settings.settings.first().serverUrl, ::idToken)

    /** Sends this phone's push address to the server (after sign-in, and when Firebase renews it). */
    suspend fun uploadPushToken(token: String? = null) {
        if (auth.currentUser == null) return
        try {
            val fcmToken = token ?: FirebaseMessaging.getInstance().token.await()
            api().putFcmToken(fcmToken)
            Log.i(TAG, "Push token registered")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) { // not fatal: alerts/challenges still work by polling, only push is missing
            Log.w(TAG, "Could not register the push token: $e")
        }
    }

    // --- helpers --------------------------------------------------------------------------------------

    /** PUT /me (creates/updates the user on the server), then remembers the user and registers push. */
    private suspend fun registerOnServer(user: FirebaseUser, displayName: String?, error: AuthError): SignInResult {
        val profile = try {
            api().putMe(displayName)
        } catch (e: CloudException) {
            Log.w(TAG, "Server registration failed: ${e.message}")
            auth.signOut() // all-or-nothing: never signed in on the phone but unknown to the server
            // sign-in: "no internet" is the clearer message; sign-up: the account exists, so say that instead
            val reason = if (e.isOffline && error == AuthError.SERVER) AuthError.NETWORK else error
            return SignInResult.Failure(reason)
        }
        val account = Account(user.uid, profile.email ?: user.email.orEmpty(), profile.displayName.orEmpty())
        dataStore.edit {
            it[UID] = account.uid
            it[EMAIL] = account.email
            it[NAME] = account.displayName
        }
        uploadPushToken()
        return SignInResult.Success(account)
    }

    private fun toAuthError(e: Exception): AuthError = when (e) {
        is CancellationException -> throw e // the caller's coroutine was cancelled: not a sign-in error
        is FirebaseAuthException -> authErrorFromFirebaseCode(e.errorCode)
        is FirebaseNetworkException -> AuthError.NETWORK
        is FirebaseTooManyRequestsException -> AuthError.TOO_MANY_ATTEMPTS
        else -> AuthError.UNKNOWN.also { Log.w(TAG, "Unexpected sign-in error: $e") }
    }

    private companion object {
        const val TAG = "Account"
        val UID = stringPreferencesKey("uid")
        val EMAIL = stringPreferencesKey("email")
        val NAME = stringPreferencesKey("display_name")
    }
}
