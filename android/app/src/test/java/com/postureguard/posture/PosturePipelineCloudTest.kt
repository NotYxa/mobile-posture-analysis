package com.postureguard.posture

import com.postureguard.pose.Landmark
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Step 8: cloud mode of the pipeline. The pipeline must never call the classifier itself; it hands out samples
 * (5 per second) and applies answers that arrive later, oldest first.
 */
class PosturePipelineCloudTest {

    private class CountingClassifier : PostureClassifier {
        var calls = 0
        override suspend fun classify(normalizedFeatures: FloatArray): Prediction {
            calls++
            return Prediction(Prediction.GOOD, 1f)
        }
    }

    private fun person(noseY: Float) = List(33) { i ->
        when (i) {
            0 -> Landmark(0.5f, noseY, -1f, 0.99f)
            11 -> Landmark(0.7f, 0.8f, -0.4f, 0.99f)
            12 -> Landmark(0.3f, 0.8f, -0.4f, 0.99f)
            else -> Landmark(0f, 0f, 0f, 0.5f)
        }
    }

    private val straight = Calibration(floatArrayOf(0.5f, 0.4f, -1f, 0.7f, 0.8f, -0.4f, 0.3f, 0.8f, -0.4f))
    private val bad = Prediction(Prediction.BAD, 0.9f)
    private val good = Prediction(Prediction.GOOD, 0.9f)

    private fun cloudPipeline(classifier: PostureClassifier = CountingClassifier()) =
        PosturePipeline(classifier).apply {
            setCalibration(straight)
            deferClassification = true
        }

    @Test
    fun `cloud mode hands out samples 5 times per second and never classifies itself`() = runBlocking {
        val classifier = CountingClassifier()
        val pipeline = cloudPipeline(classifier)
        var sent = 0
        var t = 0L
        repeat(230) { // 10 s at ~23 FPS
            t += 43
            val r = pipeline.onFrame(t, person(0.5f))!!
            r.sampleToSend?.let {
                sent++
                assertEquals(0.1f, it[1], 1e-6f) // nose_y minus calibration
            }
            assertNull(r.prediction)
            assertNull(r.classifyMs)
        }
        assertEquals(0, classifier.calls)
        assertTrue("sent $sent", sent in 45..51)
    }

    @Test
    fun `no person, no samples`() = runBlocking {
        val pipeline = cloudPipeline()
        val r = pipeline.onFrame(1_000, null)!!
        assertNull(r.sampleToSend)
        assertFalse(r.update.state.personVisible)
    }

    @Test
    fun `late answers drive smoothing and the sign like on-device`() = runBlocking {
        val pipeline = cloudPipeline()
        var t = 0L
        // 14 bad answers arrive in batches of 5, 5, 4 (one batch per second)
        listOf(5, 5, 4).forEach { n ->
            pipeline.addLatePredictions(List(n) { bad })
            t += 1_000
            val r = pipeline.onFrame(t, person(0.5f))!!
            assertEquals(n, r.latePredictionsApplied)
            assertEquals(bad, r.prediction)
        }
        var r = pipeline.onFrame(t, person(0.5f))!!
        assertEquals(Prediction.BAD, r.update.state.smoothedLabel) // 14 of 14 bad
        assertFalse(r.update.state.badPostureShown)
        t += 3_000
        r = pipeline.onFrame(t, person(0.5f))!!
        assertTrue(r.update.state.badPostureShown) // 3 s later, no new answers needed
    }

    @Test
    fun `events from every answer of a batch are kept`() = runBlocking {
        val pipeline = cloudPipeline()
        var t = 0L
        pipeline.addLatePredictions(List(20) { bad })
        t += 43
        pipeline.onFrame(t, person(0.5f))
        t += 3_000
        assertTrue(pipeline.onFrame(t, person(0.5f))!!.update.state.badPostureShown)
        // 10 good answers in one batch: at the 7th the smoothing drops below 14 bad -> event in the middle of the batch
        pipeline.addLatePredictions(List(10) { good })
        t += 43
        val r = pipeline.onFrame(t, person(0.5f))!!
        assertEquals(listOf<PostureEvent>(PostureEvent.PostureRecovered), r.update.events)
        assertEquals(Prediction.GOOD, r.update.state.smoothedLabel)
    }

    @Test
    fun `reset and mode switch drop answers that were not applied yet`() = runBlocking {
        val pipeline = cloudPipeline()
        pipeline.addLatePredictions(List(14) { bad })
        pipeline.reset()
        assertEquals(0, pipeline.onFrame(43, person(0.5f))!!.latePredictionsApplied)

        pipeline.addLatePredictions(List(14) { bad })
        pipeline.deferClassification = false
        val r = pipeline.onFrame(500, person(0.5f))!!
        assertEquals(0, r.latePredictionsApplied)
        assertEquals(Prediction.GOOD, r.update.state.smoothedLabel)
    }

    @Test
    fun `back to on-device classifies on the frame again`() = runBlocking {
        val classifier = CountingClassifier()
        val pipeline = cloudPipeline(classifier)
        pipeline.deferClassification = false
        val r = pipeline.onFrame(43, person(0.5f))!!
        assertEquals(1, classifier.calls)
        assertEquals(good.label, r.prediction!!.label)
        assertNull(r.sampleToSend)
        assertTrue(r.classifyMs!! >= 0.0)
    }
}
