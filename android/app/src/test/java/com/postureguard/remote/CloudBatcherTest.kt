package com.postureguard.remote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudBatcherTest {

    private fun sample(v: Float) = FloatArray(9) { v }

    /** Adds one sample every 200 ms (5 per second, like the pipeline) and returns the time of the last one. */
    private fun CloudBatcher.addEvery200ms(count: Int, startMs: Long = 0): Long {
        var t = startMs
        repeat(count) { i ->
            t = startMs + i * 200L
            add(sample(i.toFloat()), t)
        }
        return t
    }

    @Test
    fun `sends 5 samples at once, in order`() {
        val b = CloudBatcher()
        val last = b.addEvery200ms(4)
        assertNull(b.takeBatchIfReady(last)) // only 4 waiting, oldest 600 ms old
        b.add(sample(4f), 800)
        val batch = b.takeBatchIfReady(800)!!
        assertEquals(5, batch.samples.size)
        assertEquals(listOf(0f, 1f, 2f, 3f, 4f), batch.samples.map { it[0] })
        assertEquals(0L, batch.oldestSampleMs)
        assertEquals(0, b.queuedSamples)
    }

    @Test
    fun `sends fewer samples when the oldest waited 1 s`() {
        val b = CloudBatcher()
        b.add(sample(1f), 0)
        b.add(sample(2f), 200)
        assertNull(b.takeBatchIfReady(999))
        assertEquals(2, b.takeBatchIfReady(1_000)!!.samples.size)
    }

    @Test
    fun `only one request at a time, the next batch takes everything that waited`() {
        val b = CloudBatcher()
        b.addEvery200ms(5)
        val first = b.takeBatchIfReady(800)!!
        assertTrue(b.inFlight)
        b.addEvery200ms(7, startMs = 1_000) // slow answer: 7 more samples arrive meanwhile
        assertNull(b.takeBatchIfReady(2_200))
        assertTrue(b.onAnswer(first))
        assertFalse(b.inFlight)
        assertEquals(7, b.takeBatchIfReady(2_200)!!.samples.size)
    }

    @Test
    fun `a failed request also frees the way for the next one`() {
        val b = CloudBatcher()
        b.addEvery200ms(5)
        val batch = b.takeBatchIfReady(800)!!
        assertTrue(b.onAnswer(batch)) // the caller reports failures with onAnswer too
        b.addEvery200ms(5, startMs = 1_000)
        assertNotNull(b.takeBatchIfReady(1_800))
    }

    @Test
    fun `answers sent before a reset are ignored`() {
        val b = CloudBatcher()
        b.addEvery200ms(5)
        val old = b.takeBatchIfReady(800)!!
        b.reset() // e.g. recalibration while the request is on its way
        assertFalse(b.inFlight)
        b.addEvery200ms(5, startMs = 1_000)
        val fresh = b.takeBatchIfReady(1_800)!!
        assertFalse(b.onAnswer(old))
        assertTrue(b.inFlight) // the old answer didn't free the new request's slot
        assertTrue(b.onAnswer(fresh))
    }

    @Test
    fun `reset forgets waiting samples`() {
        val b = CloudBatcher()
        b.addEvery200ms(3)
        b.reset()
        assertEquals(0, b.queuedSamples)
        assertNull(b.takeBatchIfReady(10_000))
    }

    @Test
    fun `at most 25 samples wait, the oldest are dropped`() {
        val b = CloudBatcher()
        b.addEvery200ms(5)
        b.takeBatchIfReady(800)!! // never answered: e.g. offline, stuck until the timeout
        b.addEvery200ms(30, startMs = 1_000)
        assertEquals(25, b.queuedSamples)
        assertEquals(5L, b.droppedSamples)
    }

    @Test
    fun `stored samples are copies`() {
        val b = CloudBatcher()
        val s = sample(1f)
        b.add(s, 0)
        s[0] = 99f
        assertEquals(1f, b.takeBatchIfReady(1_000)!!.samples[0][0])
    }
}
