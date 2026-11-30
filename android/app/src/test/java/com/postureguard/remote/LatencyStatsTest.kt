package com.postureguard.remote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LatencyStatsTest {

    private fun cloud(roundTrip: Double, server: Double = 1.0, ok: Boolean = true, error: String? = null) =
        LatencyRecord(0, LatencyRecord.CLOUD, 5, 800.0, roundTrip, server, 300, 200, ok, error)

    @Test
    fun `mean, p95 and network time`() {
        val stats = LatencyStats()
        (1..20).forEach { stats.add(cloud(roundTrip = it * 10.0)) } // 10, 20, ... 200 ms
        val s = stats.summary()
        assertEquals(20, s.count)
        assertEquals(105.0, s.meanMs, 1e-9)
        assertEquals(190.0, s.p95Ms, 1e-9) // nearest rank: ceil(0.95 * 20) = 19th value
        assertEquals(104.0, s.meanNetworkMs!!, 1e-9) // round trip - server_ms (1 ms)
        assertEquals(0, s.errors)
    }

    @Test
    fun `errors are counted, not mixed into the times`() {
        val stats = LatencyStats()
        stats.add(cloud(100.0))
        stats.add(cloud(3_000.0, ok = false, error = "timeout"))
        stats.add(cloud(3_000.0, ok = false, error = "timeout"))
        var s = stats.summary()
        assertEquals(1, s.count)
        assertEquals(100.0, s.meanMs, 1e-9)
        assertEquals(2, s.errors)
        assertEquals(2, s.consecutiveErrors)
        assertEquals("timeout", s.lastError)

        stats.add(cloud(120.0))
        s = stats.summary()
        assertEquals(0, s.consecutiveErrors)
        assertEquals(2, s.errors)
    }

    @Test
    fun `on-device rows have no network time`() {
        val stats = LatencyStats()
        stats.add(LatencyRecord(0, LatencyRecord.ON_DEVICE, 1, 0.0, 0.2, null, 0, 0, true))
        assertNull(stats.summary().meanNetworkMs)
        assertEquals(0.2, stats.summary().meanMs, 1e-9)
    }

    @Test
    fun `only the last window counts, reset clears everything`() {
        val stats = LatencyStats(window = 3)
        listOf(1000.0, 10.0, 20.0, 30.0).forEach { stats.add(cloud(it)) }
        assertEquals(20.0, stats.summary().meanMs, 1e-9)
        stats.reset()
        assertEquals(0, stats.summary().count)
        assertEquals(0.0, stats.summary().p95Ms, 1e-9)
    }

    @Test
    fun `percentile edge cases`() {
        assertEquals(0.0, LatencyStats.percentile(emptyList(), 0.95), 1e-9)
        assertEquals(7.0, LatencyStats.percentile(listOf(7.0), 0.95), 1e-9)
        assertEquals(4.0, LatencyStats.percentile(listOf(4.0, 1.0, 3.0, 2.0), 0.95), 1e-9)
    }
}
