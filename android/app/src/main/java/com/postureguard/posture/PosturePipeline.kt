package com.postureguard.posture

import com.postureguard.pose.Landmark
import com.postureguard.pose.PoseFrame

/**
 * Connects the pieces for live monitoring, frame by frame (= the monitoring loop of the Python app):
 *   landmarks -> 9 features -> minus calibration -> classifier (at most every 200 ms) -> state machine.
 * Plain Kotlin: the classifier is an interface (LocalOnnxClassifier on the phone, a fake in tests).
 * Call from ONE coroutine / thread only.
 *
 * Two ways to classify (Step 8):
 *  - on-device ([deferClassification] = false): [classifier] is called right away, the answer is used on the same frame.
 *  - cloud ([deferClassification] = true): the pipeline does NOT wait for the network. It hands the sample out in
 *    [Result.sampleToSend]; the caller sends it to the server and later passes the answers to [addLatePredictions].
 *    They are applied on the next frame, oldest first, so smoothing and timers work exactly as on-device; only
 *    later, by the real cloud delay.
 */
class PosturePipeline(
    private val classifier: PostureClassifier,
    config: PostureConfig = PostureConfig(),
    private val inferenceIntervalMs: Long = InferenceThrottle.DEFAULT_INTERVAL_MS,
) {
    /** One processed frame: the state-machine update plus the newest raw prediction used on it, if any. */
    data class Result(
        val update: PostureStateMachine.Update,
        /** On-device: made on this frame. Cloud: the newest answer that arrived since the last frame. */
        val prediction: Prediction?,
        /** On-device model time for [prediction]; null in cloud mode (measured by the caller per request). */
        val classifyMs: Double?,
        /** Cloud mode: features minus calibration to send, when a classification is due on this frame. */
        val sampleToSend: FloatArray? = null,
        /** Cloud mode: how many answers from the server were applied on this frame. */
        val latePredictionsApplied: Int = 0,
    )

    private var config = config
    private var machine = PostureStateMachine(config)
    private var throttle = InferenceThrottle(inferenceIntervalMs)
    private val pendingLate = ArrayDeque<Prediction>()

    var calibration: Calibration? = null
        private set

    /** true = cloud mode (see the class comment). Switching drops answers that have not been applied yet. */
    var deferClassification: Boolean = false
        set(value) {
            field = value
            pendingLate.clear()
        }

    /** New calibration (or a recalibration): start from scratch, old predictions were relative to the old one. */
    fun setCalibration(newCalibration: Calibration?) {
        calibration = newCalibration
        reset()
    }

    /** E.g. test mode (shorter alert time). Also resets. */
    fun setConfig(newConfig: PostureConfig) {
        config = newConfig
        reset()
    }

    /** Forget predictions and timers (new calibration, back on the monitoring screen after a pause). */
    fun reset() {
        machine = PostureStateMachine(config)
        throttle = InferenceThrottle(inferenceIntervalMs)
        pendingLate.clear()
    }

    /** Cloud mode: answers from the server, in the order the samples were sent. Applied on the next frame. */
    fun addLatePredictions(predictions: List<Prediction>) {
        pendingLate.addAll(predictions)
    }

    /**
     * [landmarks] = null when no person is visible. Returns null while there is no calibration
     * (nothing can be judged without it).
     */
    suspend fun onFrame(timestampMs: Long, landmarks: List<Landmark>?): Result? {
        val currentCalibration = calibration ?: return null
        // Judged only when the nose and both shoulders are really visible (not guessed by MediaPipe). Otherwise the
        // frame counts as "no person": no classification, timers reset, the last predictions are kept.
        val partlyVisible = landmarks != null && !PoseFrame.keyPointsVisible(landmarks)
        val personVisible = landmarks != null && !partlyVisible

        // Predictions to feed into the state machine on this frame: late cloud answers first, then a local one
        val toApply = ArrayList<Prediction>(pendingLate)
        val lateCount = toApply.size
        pendingLate.clear()

        var classifyMs: Double? = null
        var sampleToSend: FloatArray? = null
        // Like the Python app: classify only frames with a person, at most every 0.2 s
        if (personVisible && throttle.shouldRun(timestampMs)) {
            val input = currentCalibration.normalize(FeatureExtractor.extract(landmarks!!))
            if (deferClassification) {
                sampleToSend = input
            } else {
                val start = System.nanoTime()
                toApply += classifier.classify(input)
                classifyMs = (System.nanoTime() - start) / 1_000_000.0
            }
        }

        // Several answers on one frame (a cloud batch): all go into the smoothing, the events of every step are kept
        val events = mutableListOf<PostureEvent>()
        for (i in 0 until toApply.size - 1) {
            events += machine.onFrame(timestampMs, personVisible, toApply[i]).events
        }
        val last = machine.onFrame(timestampMs, personVisible, toApply.lastOrNull())
        val update = PostureStateMachine.Update(
            state = if (partlyVisible) last.state.copy(partlyVisible = true) else last.state,
            events = events + last.events,
        )

        return Result(update, toApply.lastOrNull(), classifyMs, sampleToSend, lateCount)
    }
}
