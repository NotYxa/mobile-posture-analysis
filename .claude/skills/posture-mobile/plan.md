## 7. Emilia's step-by-step plan

**Order matters: do the risky steps (0.3 and 2) first.**

### Step 0: Python prep (in this repo) · ½–1 day
1. Export `scaler.pkl` + `posture_model.pkl` as one `Pipeline` to **`posture_model.onnx`** with `skl2onnx`
   (a version compatible with scikit-learn 1.3.2; input `float32 [None, 9]`). Set `options={'zipmap': False}`
   so probabilities come out as a plain array.
2. **Equality check:** run rows of `data/posture_data.csv` through the `.pkl` and the `.onnx` (with `onnxruntime`)
   and assert labels are equal and probabilities match (≈1e-5). Save ~20 `{input, label, proba}` cases as JSON → used by Kotlin unit tests.
3. **Pose model check:** copy `evaluate_external_test.py`, replace `mp.solutions.pose` with the Tasks
   `PoseLandmarker` (`pose_landmarker_full.task`, VIDEO mode), run on `testp6.mp4`, compare metrics with the
   current ones (section 1). Close → continue. Much worse → solve before Android work (maybe retrain on Tasks landmarks).

### Step 1: Android project · ½ day
- Android Studio → Kotlin + Jetpack Compose, **minSdk 24** (26 also fine).
- Dependencies: `com.google.mediapipe:tasks-vision`, `androidx.camera:camera-core`, `camera-camera2`,
  `camera-lifecycle`, `camera-view`, `com.microsoft.onnxruntime:onnxruntime-android`, `androidx.datastore`.
  Use current stable versions.
- **Shortcut:** start from Google's official sample `google-ai-edge/mediapipe-samples` →
  `examples/pose_landmarker/android` (CameraX + PoseLandmarker already working).
- `assets/`: `pose_landmarker_full.task`, `posture_model.onnx`.
- Add an `AGENTS.md` to the Android project (structure, MVVM, coding rules), as in the course's agentic-coding slides.

### Step 2: Camera + pose · 1–2 days
- Front camera, `ImageAnalysis` with `STRATEGY_KEEP_ONLY_LATEST`, 4:3.
- Rotate upright → **mirror** → `PoseLandmarker.detectAsync(...)` (confidence 0.6).
- Activity locked to landscape (`android:screenOrientation="sensorLandscape"`), `FLAG_KEEP_SCREEN_ON`,
  camera permission flow.
- **Checkpoint:** log nose/shoulder x,y,z; compare roughly with Python values for the same pose
  (left shoulder must be on the same side as in Python).

### Step 3: Logic in plain Kotlin + unit tests · 1–2 days
- `FeatureExtractor`, `Normalizer`, `LocalOnnxClassifier` → tests with the JSON cases from step 0.2.
- `PostureStateMachine` (section 5.5) with an injectable clock → tests such as: bad 2.9 s → no sign; bad 3.1 s →
  sign; 13/20 bad → still good; 14/20 bad → bad; person lost → timers reset; bad 599 s → no alert; bad 600 s →
  exactly one `LongBadPostureAlert`; stays bad 20 min → still only one; good then bad again 10 min → second alert.

### Step 4: Calibration · 1 day
- Screen: preview + "Sit straight, then press Start" + 5 s progress bar; rules from 5.4; save to DataStore.
- App start: calibration exists → monitoring; "Recalibrate" button. **Recalibrate whenever the phone is moved.**

### Step 5: Monitoring + alert · 1 day
- **Minimal testing UI only** (polished UI is Zenon's): preview, status text (green "Good" / red "Bad posture"
  sign after 3 s), bad-seconds counter, Recalibrate button.
- `AlertManager`: on `LongBadPostureAlert` show a simple alert dialog. No vibration/sound (D6).
- Tip for testing: make the 10-min limit a constant that can be lowered (e.g. 30 s) in a debug build.

### Step 6: Real test · 1 day
- Phone at the real position. Repeat the `testp6` scenario (good/bad/good/bad, include mild slouching) and compare.
- 1-hour battery/heat check while charging.

### Step 8: Cloud mode (2-tier) · 1 day · server live at `https://posture-api-966260446085.europe-west8.run.app`
- Settings switch **On this phone / Cloud** + server address → `MonitorViewModel` sets
  `PosturePipeline.deferClassification`.
- Cloud: `CloudBatcher` sends 5 samples at once (or after 1 s) to `/predict/batch` through `HttpPredictTransport`,
  one request at a time, at most 25 waiting samples. The pipeline never waits for the network: answers are applied
  on the next frame, so smoothing and timers are unchanged, only delayed by the real cloud latency.
- Latency: one row per on-device model run / cloud request → `latency.csv` in recorded sessions, live mean/p95 in the
  Developer panel (round trip, `server_ms`, network = round trip − server_ms, waiting time in the batch, bytes, errors).
- No internet: the monitor shows "Can't reach the cloud"; no automatic fallback (measured in Step 9).

### Step 9: Evaluation · 1 day
- Same test scenario in each mode; measure latency (mean, p95), behaviour without internet, data sent per minute,
  battery over e.g. 30 min. Table: mode × metric. Discuss with the edge/cloud formulas from the intro slides.
