package com.postureguard.remote

import com.postureguard.posture.Prediction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException
import javax.net.ssl.SSLException

/** The server's answer to one batch. */
data class PredictResponse(
    val predictions: List<Prediction>,
    /** Model time on the server; null if the server didn't send it. */
    val serverMs: Double?,
    val requestBytes: Int,
    val responseBytes: Int,
)

/** Sends samples to a /predict server. An interface so the batching logic can be tested without a network. */
interface PredictTransport {
    /** Throws on any failure (no connection, timeout, HTTP error, unexpected answer). */
    suspend fun predictBatch(samples: List<FloatArray>): PredictResponse
}

/**
 * Step 8: `POST {baseUrl}/predict/batch` (cloud/README.md). No login needed: /predict is public on purpose,
 * so the measurement is network + model only. The same class talks to the PC in the optional edge mode.
 *
 * The connection is NOT closed after each request (no disconnect()), so Android reuses it (keep-alive): otherwise
 * every request would pay a new TLS handshake and the latency would look worse than it is.
 */
class HttpPredictTransport(private val baseUrl: String) : PredictTransport {

    override suspend fun predictBatch(samples: List<FloatArray>): PredictResponse = withContext(Dispatchers.IO) {
        val rows = JSONArray()
        samples.forEach { s -> rows.put(JSONArray().apply { s.forEach { put(it.toDouble()) } }) }
        val body = JSONObject().put("samples", rows).toString().toByteArray(Charsets.UTF_8)

        val connection = URL(baseUrl.trimEnd('/') + PATH).openConnection() as HttpURLConnection
        connection.requestMethod = "POST"
        connection.connectTimeout = CONNECT_TIMEOUT_MS
        connection.readTimeout = READ_TIMEOUT_MS
        connection.doOutput = true
        connection.setFixedLengthStreamingMode(body.size)
        connection.setRequestProperty("Content-Type", "application/json")
        connection.setRequestProperty("Accept", "application/json")
        connection.outputStream.use { it.write(body) }

        val status = connection.responseCode
        val text = (if (status in 200..299) connection.inputStream else connection.errorStream)
            ?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
            .orEmpty()
        if (status !in 200..299) throw IOException("HTTP $status")

        val json = JSONObject(text)
        val array = json.getJSONArray("predictions")
        val predictions = (0 until array.length()).map { i ->
            val o = array.getJSONObject(i)
            Prediction(o.getInt("label"), o.getDouble("confidence").toFloat())
        }
        if (predictions.size != samples.size) {
            throw IOException("server answered ${predictions.size} predictions for ${samples.size} samples")
        }
        PredictResponse(
            predictions = predictions,
            serverMs = json.optDouble("server_ms").takeUnless { it.isNaN() },
            requestBytes = body.size,
            responseBytes = text.toByteArray(Charsets.UTF_8).size,
        )
    }

    companion object {
        const val PATH = "/predict/batch"
        private const val CONNECT_TIMEOUT_MS = 3_000
        private const val READ_TIMEOUT_MS = 5_000 // a cold start of the Cloud Run server can take a few seconds

        /** Short text for the screen / latency.csv. */
        fun describeError(e: Throwable): String = when (e) {
            is UnknownHostException -> "no internet or unknown server"
            is ConnectException -> "can't connect to the server"
            is SocketTimeoutException -> "timeout"
            is SSLException -> "secure connection failed"
            is IOException -> e.message ?: "network error"
            else -> e.javaClass.simpleName + (e.message?.let { ": $it" } ?: "")
        }
    }
}
