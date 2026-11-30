package com.postureguard.session

import com.postureguard.remote.LatencyRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** Step 8: latency.csv, the same columns for on-device and cloud (input for the Step 9 comparison). */
class SessionLatencyTest {

    @Test
    fun `recorder writes latency rows for both modes`() {
        val dir = Files.createTempDirectory("session").toFile()
        val folder = File(dir, "latency_session")
        SessionRecorder(folder, mapOf("classifier_mode" to "CLOUD")).use { rec ->
            rec.writeLatency(LatencyRecord(1_000, LatencyRecord.CLOUD, 5, 812.0, 143.25, 0.31, 412, 230, true))
            rec.writeLatency(LatencyRecord(2_000, LatencyRecord.CLOUD, 5, 800.0, 3_001.0, null, 412, 0, false, "timeout"))
            rec.writeLatency(LatencyRecord(2_100, LatencyRecord.ON_DEVICE, 1, 0.0, 0.114, null, 0, 0, true))
        }
        val lines = File(folder, "latency.csv").readLines()
        assertEquals(SessionRecorder.LATENCY_HEADER, lines[0])
        assertEquals("1000,cloud,5,812.0,143.250,0.310,142.940,412,230,1,", lines[1])
        assertEquals("2000,cloud,5,800.0,3001.000,,,412,0,0,timeout", lines[2])
        assertEquals("2100,on_device,1,0.0,0.114,,,0,0,1,", lines[3])
        lines.forEach { assertEquals(11, it.split(",").size) }
        assertTrue(dir.deleteRecursively())
    }
}
