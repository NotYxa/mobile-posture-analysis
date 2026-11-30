package com.postureguard.cloud

import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant

/**
 * Client for the PostureGuard cloud API (cloud/README.md). Started by Zenon, auth + error handling by Nuno.
 * No extra libraries: HttpURLConnection + org.json (both built into Android).
 *
 * [baseUrl] = the "Server address" setting (D8): the Cloud Run URL, or http://localhost:8000 for a server on
 * the laptop (with `adb reverse tcp:8000 tcp:8000`, works on the emulator and on a USB phone).
 * [tokenProvider] returns the Firebase ID token (AccountRepository::idToken) and is asked before EVERY request,
 * because tokens expire after 1 hour. If the server still answers 401, the token is renewed once and the request
 * repeated. null = no sign-in needed (e.g. /predict).
 * All calls run on Dispatchers.IO and throw [CloudException] on any failure (never a raw IOException/JSONException).
 */
class CloudApi(
    private val baseUrl: String,
    private val tokenProvider: (suspend (forceRefresh: Boolean) -> String?)? = null,
) {

    // --- account ------------------------------------------------------------------------------------

    /** Call once after every sign-in: creates or updates my user row. null keeps the name stored on the server. */
    suspend fun putMe(displayName: String?): UserProfile =
        parse(request("PUT", "/me", JSONObject().put("display_name", displayName ?: JSONObject.NULL))) { parseProfile(JSONObject(it)) }

    suspend fun me(): UserProfile = parse(request("GET", "/me")) { parseProfile(JSONObject(it)) }

    /** Where the server sends push notifications for me: this phone's Firebase Cloud Messaging token. */
    suspend fun putFcmToken(fcmToken: String) {
        request("PUT", "/me/fcm-token", JSONObject().put("token", fcmToken))
    }

    // --- friends ------------------------------------------------------------------------------------

    suspend fun friends(): List<Friendship> = parse(request("GET", "/friends")) { text ->
        val array = JSONArray(text)
        (0 until array.length()).map { parseFriendship(array.getJSONObject(it)) }
    }

    suspend fun sendFriendRequest(email: String): Friendship =
        parse(request("POST", "/friends", JSONObject().put("email", email.trim().lowercase()))) { parseFriendship(JSONObject(it)) }

    suspend fun acceptFriend(friendshipId: Int): Friendship =
        parse(request("POST", "/friends/$friendshipId/accept")) { parseFriendship(JSONObject(it)) }

    suspend fun setFavorite(friendshipId: Int, favorite: Boolean): Friendship =
        parse(request("PUT", "/friends/$friendshipId/favorite", JSONObject().put("favorite", favorite))) { parseFriendship(JSONObject(it)) }

    /** Unfriend, decline a request or cancel my own request. */
    suspend fun removeFriend(friendshipId: Int) {
        request("DELETE", "/friends/$friendshipId")
    }

    // --- alerts and tasks -----------------------------------------------------------------------------

    /** Reports a 10-minute alert; the server pushes it to my favorite friends. Returns who was notified. */
    suspend fun reportAlert(firedAtMillis: Long): List<String> {
        val body = JSONObject().put("fired_at", Instant.ofEpochMilli(firedAtMillis).toString())
        return parse(request("POST", "/alerts", body)) { text ->
            val notified = JSONObject(text).optJSONArray("notified") ?: JSONArray()
            (0 until notified.length()).map { notified.getString(it) }
        }
    }

    /** Friend side: challenge [toUid] to hold good posture for 5 s. Returns the task id. */
    suspend fun sendChallenge(toUid: String): Int =
        parse(request("POST", "/tasks", JSONObject().put("to_uid", toUid))) { JSONObject(it).getInt("id") }

    /** Challenges I received ("received") or sent ("sent"), newest first. Expired ones come back as "expired". */
    suspend fun challenges(role: String): List<ChallengeTask> = parse(request("GET", "/tasks?role=$role")) { text ->
        val array = JSONArray(text)
        (0 until array.length()).map { parseTask(array.getJSONObject(it)) }
    }

    /**
     * Monitored user: uploads the normalized features recorded during the 5 s (9 values each, max 200).
     * The CLOUD classifies them with the same model and decides pass/fail; the sender is notified.
     */
    suspend fun submitChallengeResult(taskId: Int, samples: List<FloatArray>): ChallengeTask {
        val rows = JSONArray()
        samples.take(MAX_SAMPLES).forEach { s -> rows.put(JSONArray().apply { s.forEach { put(it.toDouble()) } }) }
        return parse(request("POST", "/tasks/$taskId/result", JSONObject().put("samples", rows))) { parseTask(JSONObject(it)) }
    }

    // --- plumbing -----------------------------------------------------------------------------------

    /** Sends the request; on 401 renews the sign-in token once and tries again. */
    private suspend fun request(method: String, path: String, body: JSONObject? = null): String {
        val first = token(forceRefresh = false)
        return try {
            send(method, path, body, first)
        } catch (e: CloudException) {
            if (e.status != 401 || tokenProvider == null) throw e
            Log.i(TAG, "$method $path -> 401, renewing the sign-in token and retrying once")
            send(method, path, body, token(forceRefresh = true) ?: throw e)
        }
    }

    private suspend fun token(forceRefresh: Boolean): String? {
        val provider = tokenProvider ?: return null
        return try {
            provider(forceRefresh)
        } catch (e: CancellationException) {
            throw e // the caller's coroutine was cancelled: not a network problem
        } catch (e: Exception) { // e.g. FirebaseNetworkException while renewing an expired token
            Log.w(TAG, "Could not get a sign-in token: $e")
            throw CloudException(0, "Can't reach the sign-in service. Check the connection.")
        }
    }

    private suspend fun send(method: String, path: String, body: JSONObject?, token: String?): String = withContext(Dispatchers.IO) {
        val url = baseUrl.trimEnd('/') + path
        val connection = try {
            URL(url).openConnection() as HttpURLConnection
        } catch (e: Exception) {
            throw CloudException(0, "Invalid server address: $baseUrl")
        }
        try {
            connection.requestMethod = method
            connection.connectTimeout = CONNECT_TIMEOUT_MS
            connection.readTimeout = READ_TIMEOUT_MS
            connection.setRequestProperty("Accept", "application/json")
            token?.let { connection.setRequestProperty("Authorization", "Bearer $it") }
            if (body != null) {
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json")
                connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            }
            val status = connection.responseCode
            val text = (if (status in 200..299) connection.inputStream else connection.errorStream)
                ?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                .orEmpty()
            if (status !in 200..299) {
                Log.w(TAG, "$method $path -> HTTP $status: $text")
                throw CloudException(status, errorMessage(status, text))
            }
            text
        } catch (e: IOException) {
            // e.g. no internet, server not running, wrong address, or http:// blocked by the network security config
            Log.w(TAG, "$method $url failed: $e")
            throw CloudException(0, "Can't reach the server at $baseUrl")
        } finally {
            connection.disconnect()
        }
    }

    /** Turns an unexpected answer (not the JSON we expect) into a [CloudException] instead of a crash. */
    private inline fun <T> parse(text: String, block: (String) -> T): T = try {
        block(text)
    } catch (e: JSONException) {
        Log.w(TAG, "Unexpected answer from the server: $e; body: ${text.take(200)}")
        throw CloudException(CloudException.BAD_RESPONSE, "Unexpected answer from the server")
    }

    /** FastAPI errors look like {"detail": "text"} or {"detail": [{"msg": ...}, ...]} (422). */
    private fun errorMessage(status: Int, text: String): String {
        val detail = try {
            when (val d = JSONObject(text).opt("detail")) {
                is String -> d
                is JSONArray -> (0 until d.length()).joinToString("; ") { d.getJSONObject(it).optString("msg") }
                else -> null
            }
        } catch (e: Exception) {
            null
        }
        return when {
            !detail.isNullOrBlank() -> detail.replaceFirstChar { it.uppercase() }
            status == 401 -> "Your sign-in expired. Sign in again."
            status >= 500 -> "The server had a problem. Try again in a moment."
            else -> "Server error $status"
        }
    }

    private fun parseProfile(o: JSONObject) = UserProfile(
        uid = o.getString("uid"),
        email = o.optStringOrNull("email"),
        displayName = o.optStringOrNull("display_name"),
    )

    private fun parseFriendship(o: JSONObject) = Friendship(
        id = o.getInt("id"),
        friend = parseProfile(o.getJSONObject("friend")),
        status = o.getString("status"),
        direction = o.getString("direction"),
        favorite = o.optBoolean("favorite", false),
    )

    private fun parseTask(o: JSONObject) = ChallengeTask(
        id = o.getInt("id"),
        fromUid = o.getString("from_uid"),
        toUid = o.getString("to_uid"),
        status = o.getString("status"),
        nSamples = if (o.isNull("n_samples")) null else o.optInt("n_samples"),
        goodFraction = if (o.isNull("good_fraction")) null else o.optDouble("good_fraction").toFloat(),
    )

    private fun JSONObject.optStringOrNull(key: String): String? = if (isNull(key)) null else optString(key)

    private companion object {
        const val TAG = "CloudApi"
        const val CONNECT_TIMEOUT_MS = 5_000
        const val READ_TIMEOUT_MS = 10_000
        const val MAX_SAMPLES = 200 // server limit for /tasks/{id}/result
    }
}
