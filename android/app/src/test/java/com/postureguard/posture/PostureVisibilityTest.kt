package com.postureguard.posture

import com.postureguard.pose.Landmark
import com.postureguard.pose.PoseFrame
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Only part of the person in view (e.g. just the face): MediaPipe still returns all 33 landmarks and guesses the
 * missing shoulders. Such frames must not be judged; they count as "no person" and are marked partlyVisible.
 */
class PostureVisibilityTest {

    private class AlwaysBad : PostureClassifier {
        var calls = 0
        override suspend fun classify(normalizedFeatures: FloatArray): Prediction {
            calls++
            return Prediction(Prediction.BAD, 0.9f)
        }
    }

    private fun person(nose: Float = 0.99f, left: Float = 0.99f, right: Float = 0.99f) = List(33) { i ->
        when (i) {
            0 -> Landmark(0.5f, 0.5f, -1f, nose)
            11 -> Landmark(0.7f, 0.8f, -0.4f, left)
            12 -> Landmark(0.3f, 0.8f, -0.4f, right)
            else -> Landmark(0f, 0f, 0f, 0.5f)
        }
    }

    private val straight = Calibration(floatArrayOf(0.5f, 0.4f, -1f, 0.7f, 0.8f, -0.4f, 0.3f, 0.8f, -0.4f))

    @Test
    fun `key points need visibility of at least 0_5`() {
        assertTrue(PoseFrame.keyPointsVisible(person()))
        assertTrue(PoseFrame.keyPointsVisible(person(nose = 0.5f, left = 0.5f, right = 0.5f)))
        assertFalse(PoseFrame.keyPointsVisible(person(left = 0.1f, right = 0.1f))) // only the face
        assertFalse(PoseFrame.keyPointsVisible(person(right = 0.49f)))             // one shoulder out of view
        assertFalse(PoseFrame.keyPointsVisible(person(nose = 0.2f)))               // face out of view
        assertFalse(PoseFrame.keyPointsVisible(emptyList()))
    }

    @Test
    fun `only the face in view is not judged and says so`() = runBlocking {
        val classifier = AlwaysBad()
        val pipeline = PosturePipeline(classifier).apply { setCalibration(straight) }
        var t = 0L
        repeat(100) {
            t += 43
            val r = pipeline.onFrame(t, person(left = 0.1f, right = 0.05f))!!
            assertFalse(r.update.state.personVisible)
            assertTrue(r.update.state.partlyVisible)
            assertNull(r.prediction)
        }
        assertEquals(0, classifier.calls)
    }

    @Test
    fun `losing the shoulders resets the bad-posture timer like losing the person`() = runBlocking {
        val pipeline = PosturePipeline(AlwaysBad()).apply { setCalibration(straight) }
        var t = 0L
        var last: PosturePipeline.Result? = null
        repeat(200) { // ~8.6 s of bad posture, fully visible
            t += 43
            last = pipeline.onFrame(t, person())
        }
        assertTrue(last!!.update.state.badPostureShown)

        t += 43
        val partly = pipeline.onFrame(t, person(left = 0.1f, right = 0.1f))!!
        assertFalse(partly.update.state.badPostureShown)
        assertEquals(0f, partly.update.state.badSeconds, 0f)

        t += 43
        val back = pipeline.onFrame(t, person())!!
        assertTrue(back.update.state.personVisible)
        assertFalse(back.update.state.partlyVisible)
        assertEquals(Prediction.BAD, back.update.state.smoothedLabel) // predictions were kept
        assertFalse(back.update.state.badPostureShown)                // but the 3 s start again
    }

    @Test
    fun `nobody detected is not partly visible`() = runBlocking {
        val pipeline = PosturePipeline(AlwaysBad()).apply { setCalibration(straight) }
        val r = pipeline.onFrame(43, null)!!
        assertFalse(r.update.state.personVisible)
        assertFalse(r.update.state.partlyVisible)
    }
}
