package com.postureguard.remote

import kotlin.math.ceil

/**
 * One classification measurement, the same columns for both modes so Step 9 can compare them (latency.csv):
 *  - cloud:     one row per request (a batch of [samples]); [roundTripMs] = send -> answer on the phone.
 *  - on-device: one row per model run; [roundTripMs] = model time, no network.
 */
data class LatencyRecord(
    /** When the answer was used, ms since the recording started. */
    val tMs: Long,
    /** "on_device" or "cloud". */
    val mode: String,
    val samples: Int,
    /** Cloud: how long the oldest sample of the batch waited on the phone before it was sent. */
    val waitMs: Double,
    val roundTripMs: Double,
    /** Cloud: model time on the server (`server_ms` in the answer). */
    val serverMs: Double?,
    /** Request / answer body sizes (JSON, without HTTP headers). 0 on-device. */
    val requestBytes: Int,
    val responseBytes: Int,
    val ok: Boolean,
    val error: String? = null,
) {
    /** Cloud: time spent in the network (round trip minus the server's model time). */
    val networkMs: Double? get() = serverMs?.let { roundTripMs - it }

    companion object {
        const val ON_DEVICE = "on_device"
        const val CLOUD = "cloud"
    }
}

/** Live numbers for the Developer panel. */
data class LatencySummary(
    val count: Int,
    val meanMs: Double,
    val p95Ms: Double,
    /** Cloud only: mean of round trip minus server_ms. */
    val meanNetworkMs: Double?,
    val errors: Int,
    val consecutiveErrors: Int,
    val lastError: String?,
)

/** Rolling statistics over the last [window] successful measurements, plus an error count. Plain Kotlin. */
class LatencyStats(private val window: Int = 100) {
    private val roundTrips = ArrayDeque<Double>()
    private val network = ArrayDeque<Double>()
    private var errors = 0
    private var consecutiveErrors = 0
    private var lastError: String? = null

    fun add(record: LatencyRecord) {
        if (!record.ok) {
            errors++
            consecutiveErrors++
            lastError = record.error
            return
        }
        consecutiveErrors = 0
        push(roundTrips, record.roundTripMs)
        record.networkMs?.let { push(network, it) }
    }

    fun summary(): LatencySummary = LatencySummary(
        count = roundTrips.size,
        meanMs = if (roundTrips.isEmpty()) 0.0 else roundTrips.average(),
        p95Ms = percentile(roundTrips, 0.95),
        meanNetworkMs = if (network.isEmpty()) null else network.average(),
        errors = errors,
        consecutiveErrors = consecutiveErrors,
        lastError = lastError,
    )

    fun reset() {
        roundTrips.clear()
        network.clear()
        errors = 0
        consecutiveErrors = 0
        lastError = null
    }

    private fun push(values: ArrayDeque<Double>, value: Double) {
        values.addLast(value)
        while (values.size > window) values.removeFirst()
    }

    companion object {
        /** Nearest-rank percentile (the value below which [p] of the measurements lie). 0 when empty. */
        fun percentile(values: Collection<Double>, p: Double): Double {
            if (values.isEmpty()) return 0.0
            val sorted = values.sorted()
            val rank = ceil(p * sorted.size).toInt().coerceIn(1, sorted.size)
            return sorted[rank - 1]
        }
    }
}
