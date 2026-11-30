package com.postureguard.remote

/**
 * Step 8, cloud mode: collects the samples the pipeline wants classified and decides when to send them.
 *
 * - A batch goes out when [batchSize] samples are waiting (5 = one second at 5 classifications/s), or when the
 *   oldest waiting sample is [maxWaitMs] old. One request per second instead of five (SKILL.md, Step 8).
 * - Only ONE request is on its way at a time. While it is, new samples wait; the next batch takes all of them
 *   (a slow answer is followed by one bigger batch, the server accepts up to 100).
 * - At most [maxQueued] samples wait (e.g. offline): the oldest are dropped and counted in [droppedSamples],
 *   so memory can't grow and the app never works through minutes-old samples.
 * - [reset] (recalibration, mode switch, new session) makes answers to batches sent before it worthless:
 *   [onAnswer] returns false for them.
 *
 * Plain Kotlin, no threads, no network: call everything from the monitoring coroutine. The caller does the
 * request (HttpPredictTransport) and reports back with [onAnswer], also when it failed.
 */
class CloudBatcher(
    val batchSize: Int = 5,
    val maxWaitMs: Long = 1_000,
    val maxQueued: Int = 25,
) {
    /** One request: [samples] in the order the pipeline produced them. */
    class Batch(val generation: Int, val samples: List<FloatArray>, val oldestSampleMs: Long)

    private class Queued(val sample: FloatArray, val tMs: Long)

    private val queue = ArrayDeque<Queued>()
    private var generation = 0

    /** A batch was sent and its answer (or failure) has not been reported yet. */
    var inFlight = false
        private set

    /** Samples thrown away because too many were waiting (only happens when the server is slow or unreachable). */
    var droppedSamples = 0L
        private set

    val queuedSamples: Int get() = queue.size

    /** A sample to classify, made at [tMs] (frame time). */
    fun add(sample: FloatArray, tMs: Long) {
        queue.addLast(Queued(sample.copyOf(), tMs))
        while (queue.size > maxQueued) {
            queue.removeFirst()
            droppedSamples++
        }
    }

    /** The next batch to send, or null if it isn't time yet / a request is still on its way. */
    fun takeBatchIfReady(nowMs: Long): Batch? {
        if (inFlight || queue.isEmpty()) return null
        val full = queue.size >= batchSize
        val waitedLongEnough = nowMs - queue.first().tMs >= maxWaitMs
        if (!full && !waitedLongEnough) return null
        val batch = Batch(generation, queue.map { it.sample }, queue.first().tMs)
        queue.clear()
        inFlight = true
        return batch
    }

    /**
     * The request for [batch] finished (answer or error). Returns true if its answers should be used,
     * false if [reset] was called after it was sent.
     */
    fun onAnswer(batch: Batch): Boolean {
        if (batch.generation != generation) return false // a newer batch may be in flight: don't touch inFlight
        inFlight = false
        return true
    }

    /** Forget waiting samples; answers to batches already sent will be ignored. */
    fun reset() {
        queue.clear()
        generation++
        inFlight = false
    }
}
