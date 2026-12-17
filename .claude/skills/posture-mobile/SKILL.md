---
name: posture-mobile
description: Context, decisions and step-by-step plan for porting the posture_analysis app (Python + MediaPipe + RandomForest) to a native Android app in Kotlin with a cloud backend (2-tier first, optional 3-tier upgrade with the PC as edge node). Use whenever working on the mobile app, the Android port, the posture logic in Kotlin, exporting the model (ONNX), the cloud/edge /predict API, the on-device vs cloud comparison, the friend/multi-user feature, or when someone asks what the plan, team split or architecture is.
---

# Posture guard → mobile (Android, Kotlin) + cloud

Team project (3 people). This file is the shared source of truth for humans and coding agents.
**Keep the "Decisions" and "Status" sections up to date when something changes.**

## 0. Course requirements (from the professor's slides, `01_INTRODUCTION`)

- Project types: **2-tier** = Mobile ↔ Cloud (max **27** points), **3-tier** = Mobile ↔ Edge ↔ Cloud
  (max **31** points). In the 3-tier setup **our PC is the edge node**.
- Requirements: (1) mobile sensing (we use the **camera**), (2) process at least part of the data at the edge and
  **compare local/edge processing with cloud processing**, (3) cloud backend/API with data storage, (4) communication
  between the tiers, (5) **evaluation**: latency, execution time, bandwidth, energy or accuracy, with experimental
  results and discussion.
- Our reading of (2) for 2-tier: the phone itself is the "on-device" edge layer of the continuum, so comparing
  **on-device vs cloud** classification satisfies it.
## 1. The product idea

- The phone stands **in landscape on the desk** (at the far end of the desk, leaning on the wall, raised on books
  so the lens is about chin height), front camera facing the user, plugged in to charge.
- The user does **not** use the phone while studying (a side benefit: fewer distractions).
- The app watches posture continuously. After **~3 s of bad posture** it shows a red **"Bad posture"** sign
  (no vibration/sound). After **10 minutes of continuous bad posture** it fires an **alert** (see D6).
- Multi-user idea (still open to change): when the 10-minute alert fires, a **favorite friend**
  is notified. The friend can tap a button to send a **task**: "hold good posture for 5 seconds". If the model
  confirms the user did it, the friend receives a confirmation.

## 2. Team split

| Person | Responsibility |
|---|---|
| **Emilia** | The original desktop app and the ML model it is based on: data collection, feature design, training the classifier (scaler + RandomForest), its evaluation and tests, and the ONNX export for the phone. Then: change the architecture to mobile: Android app in Kotlin, camera → MediaPipe → features → classifier → 3 s "Bad posture" sign + 10-min alert. Minimal UI just for testing. Also: classifier mode switch (on-device / cloud, later edge) with its own small `/predict` client + latency logging, and the on-device vs cloud evaluation (Steps 8–9). |
| **Zenon** | Mobile UI/UX and the multi-user (friend) feature: all real screens (login / sign-up, polished monitoring screen, friends list with add by email / accept / favourite, challenge screen) and connecting the friend feature to the server **through Nuno's client**: report the 10-min alert (`LongBadPostureAlert` → `POST /alerts`), challenge flow (send, receive, record 5 s of features, upload, show the result). |
| **Nuno** | Cloud and authentication, **server and phone side**. Server: store the model, `/predict` API, receive results, accounts, notifications (done, see `cloud/README.md`). Phone side of accounts and notifications: (1) the Kotlin server client for all requests, with the login token attached and error handling (no internet, expired token); (2) login logic without a screen: Firebase sign-up / sign-in, then `PUT /me` (Zenon's login screen calls these functions); (3) receiving push: messaging service, sending the push token (`PUT /me/fcm-token`), notification permission, showing incoming notifications. |
| *TBD* | 3-tier upgrade only: running the `/predict` server on the PC as edge + per-minute summaries edge → cloud (section 6.3). |

### Order of the remaining work
1. In parallel: Emilia Steps 8–9 · Nuno the server client, login logic and push receiving · Zenon the screens
   (placeholder data until Nuno's client exists).
2. Zenon connects his screens and the friend feature to Nuno's client. Agree the function names of the login
   logic (Nuno) used by the login screen (Zenon) first.
3. Together: end-to-end test with two accounts.


## 3. Decisions

| # | Decision | Status |
|---|---|---|
| D1 | **Native Android, Kotlin**, Jetpack Compose UI. **iOS is out of scope**: two of us have iPhones but nobody has a Mac (Xcode, needed to build for iPhone, is macOS-only). Kotlin Multiplatform / Flutter / React Native rejected: all need a Mac for iOS too, and the course is taught in Kotlin. | Decided |
| D2 | Pose detection runs **on the phone** (MediaPipe). Images/video are **never** sent to the cloud or edge; only the 9 landmark numbers. | Decided |
| D3 | Where the good/bad classification runs: **on-device by default** (`LocalOnnxClassifier`, works offline, ~1 ms). A **cloud mode** (`CloudBatcher` + `HttpPredictTransport` → Nuno's `/predict/batch`) is built too, switchable in the app, used for the **on-device vs cloud comparison** required by the course. Later the same cloud client can point at the PC (edge mode, D8). Friend's 5 s task verification: **in the cloud** (`POST /tasks/{id}/result`, the server runs the same model). | Decided |
| D4 | Model format on the phone: **ONNX** (scaler + RandomForest exported together with `skl2onnx`), run with ONNX Runtime Android. The same `.onnx` file is what the cloud stores and serves. (LiteRT is for neural networks and can't run a scikit-learn RandomForest directly.)"ONNX Runtime 1.25.1 on Android (1.26/1.27 give wrong results). Decide from probabilities, not label. | Proposed |
| D5 | MVP scope for Emilia: calibration + monitoring + red "Bad posture" sign at 3 s + 10-minute alert, with a **minimal UI just for testing**. **Not now:** profile list, sessions/statistics, overlay, polished UI (Zenon). | Decided |
| D6 | **Two-level feedback.** (1) Bad posture ≥ 3 s → red "Bad posture" sign on screen only, **no vibration/sound**. (2) **10 min of continuous bad posture** → alert (MVP: simple on-screen alert dialog; later this event may also notify the friend). The alert fires **once per bad episode**; the 10-min timer resets as soon as posture is good again. | Decided |
| D7 | **Keep the ≈ 6 s delay** (≈ 2.8 s smoothing + 3 s timer), same as desktop. The smoothing filters short movements (reaching for a cup, looking at notes). Don't shrink the smoothing window. | Decided |
| D8 | **Build 2-tier first (phone ↔ cloud), keep 3-tier (phone ↔ PC edge ↔ cloud) as an optional upgrade.** Design rule: the server address is a **setting, never hard-coded**, and edge and cloud run the **same** `/predict` server code. | Decided |
| D9 | The friend feature lives **in the Android app**. Demo/testing: Emilia's Samsung = monitored user, an emulator on Zenon's or Nuno's laptop = friend. | Decided |

### Why not classify every frame in the cloud (D3 reasoning)
Classification happens 5 times per second. Doing it in the cloud means: no internet = no alerts, 50–300 ms network
lag per check, ~18 000 requests per user-hour. That's why on-device is the default. The cloud mode exists to
**measure** this difference for the report: send samples in batches (e.g. 5 samples once per second) or over a
WebSocket, not one HTTP request per frame.

Data that naturally goes to the cloud anyway: accounts/login, the user's calibration (sync to another phone),
"bad posture alert" events (needed to notify the friend), friend tasks and their results, the model file
(versioned), later session statistics.

## 4–5. Python side + exact logic spec → `logic-spec.md`

Read `logic-spec.md` (in this skill's folder) before touching features, preprocessing, calibration, the per-frame
pipeline, smoothing/timers or the model files: it is the 1:1 port spec and must be followed exactly.

## 6. Architecture

### 6.1 Tiers

```
2-TIER (build first)
  Phone (Kotlin) ─────────── internet ───────────► Cloud (Nuno)
  camera, pose, features,                          accounts, friend notifications,
  classify on-device (default)                     model file, /predict (cloud mode)
  or send 9 numbers to cloud /predict

3-TIER (optional upgrade, D8)
  Phone ─────── local Wi-Fi ───────► Edge = our PC ─────── internet ───────► Cloud
  same as above, plus                 same /predict server code,              + receives per-minute
  "edge mode" (server URL = PC)       per-minute summaries → cloud            summaries
```

Classifier modes (switch in the test UI): **On-device** / **Cloud** / later **Edge**. Same 9 numbers in,
same `Prediction` out, so the rest of the app doesn't care which one runs.

### 6.2 Android app

```
CameraX (front camera, landscape, 4:3, ImageAnalysis STRATEGY_KEEP_ONLY_LATEST)
  └─► rotate upright + mirror horizontally
       └─► PoseDetector (MediaPipe PoseLandmarker, full model, LIVE_STREAM)
            └─► FeatureExtractor (9 floats) ─► Normalizer (− calibration)
                 └─► on-device (default): LocalOnnxClassifier, answer on the same frame
                 │   cloud: CloudBatcher (5 samples / 1 s) ─► HttpPredictTransport ─► /predict/batch,
                 │          answers fed back later (PosturePipeline.addLatePredictions); edge later = PC's URL
                 │   both: latency per model run / request ─► LatencyStats + latency.csv
                 └─► PostureStateMachine (smoothing + 3 s timer)
                       └─► MonitorViewModel: StateFlow<PostureState> + event Flow
                             ├─► MonitorScreen (UI)
                             ├─► AlertManager (10-min alert dialog)
                             └─► later: friend feature (Zenon), cloud sync (Nuno)
```

Architecture pattern: **MVVM** (as in the course): Compose screens observe `StateFlow` via `collectAsState()`,
the ViewModel calls into the plain-Kotlin `posture/` logic. Inference runs on `Dispatchers.Default`, never on the
main thread. The Activity stays in the foreground with the screen on, so no background Service is needed for the MVP.

Packages:
- `camera/`: CameraX setup
- `pose/`: `PoseDetector` wrapper around MediaPipe
- `posture/`: `FeatureExtractor`, `Normalizer`, `PostureClassifier`, `LocalOnnxClassifier`, `PostureStateMachine`.
  **Plain Kotlin, no Android imports**, so it can be unit-tested on the JVM.
- `remote/`: `ClassifierMode`, `CloudBatcher`, `HttpPredictTransport`, `LatencyStats` (server URL setting in `settings/`)
- `calibration/`: `CalibrationManager` (5.4), `CalibrationRepository` (DataStore)
- `alert/`: `AlertManager`
- `ui/`: `CalibrationScreen`, `MonitorScreen` (Compose)

### 6.3 3-tier upgrade (only after 2-tier works)
Extra work, estimated **~2–3 days across the team**, because the `/predict` server and the cloud client already
exist from 2-tier:
1. Run the same `/predict` server on the PC (`uvicorn ... --host 0.0.0.0`).
2. Edge sends **per-minute summaries** to the cloud (seconds good/bad, number of alerts) instead of raw samples
   ("vertical aggregation" from the slides: less traffic to the cloud). ~1 day.
3. Network setup ~½ day:
   - Phone and PC on the **same network**. University Wi-Fi often blocks device-to-device traffic → use home
     Wi-Fi or the phone's hotspot.
   - Android 9+ blocks plain `http://` → add a `network_security_config.xml` allowing cleartext to the PC's IP.
   - In the Android Emulator the host PC is **`10.0.2.2`**.
4. One more column in the evaluation table. ~½–1 day.

### Contracts between team members (agree early, change only together)
```kotlin
// Emilia ↔ Nuno: classification can be local or remote
interface PostureClassifier {
    suspend fun classify(normalizedFeatures: FloatArray): Prediction   // 9 values, order 5.1
}
data class Prediction(val label: Int, val confidence: Float)          // 0 good, 1 bad

enum class ClassifierMode { ON_DEVICE, CLOUD, EDGE }                   // EDGE used only after 3-tier upgrade

// Emilia → Zenon (and Nuno): what the rest of the app listens to
data class PostureState(
    val personVisible: Boolean,
    val smoothedLabel: Int,       // 0 good, 1 bad
    val confidence: Float,
    val badSeconds: Float,
    val badPostureShown: Boolean,  // badSeconds ≥ 3 s → red "Bad posture" sign
    val partlyVisible: Boolean = false, // person detected, but nose or a shoulder not clearly in view
)
sealed interface PostureEvent {
    data object LongBadPostureAlert : PostureEvent  // 10 min continuous bad, once per episode → later "notify friend"
    data object PostureRecovered : PostureEvent
}
```
- The friend's "5 s good posture" task is just another consumer of `PostureState` (and of raw normalized
  samples if the cloud verifies it, D3).
- Calibration JSON format: section 5.4 (same keys as the Python profiles).
- `/predict` API (same on cloud and edge, D8):
  `POST /predict {"features": [9 floats]} → {"label": 0|1, "confidence": float}`;
  batch variant `{"samples": [[9 floats], …]} → {"predictions": [{"label", "confidence"}, …]}`.
  Implementation: FastAPI + `onnxruntime` loading the same `posture_model.onnx`.
  The task verification endpoint receives the samples recorded during the 5 s task and returns pass/fail.
- Edge → cloud summary (3-tier only), proposal:
  `POST /summary {"userId", "minuteStart", "goodSeconds", "badSeconds", "alerts"}`.

## 7. Emilia's step-by-step plan → `plan.md`

Steps 0–10 with details live in `plan.md` (in this skill's folder). Progress: see section 10.

## 9. Open questions
- 3-tier upgrade: who owns the edge part (running the server on the PC + summaries to the cloud)?

## 10. Status (update me)
- [x] Phone camera validated with the Python model (live + `testp6`)
- [x] Platform decided: native Android only, teammates use the emulator (D1, D9)
- [x] Architecture decided: 2-tier first, 3-tier optional (D8)
- [x] Step 0: ONNX export + equality check + PoseLandmarker comparison
- [x] Step 1: Android project
- [x] Step 2: Camera + pose
- [x] Step 3: Logic + unit tests
- [x] Step 4: Calibration
- [x] Step 5: Monitoring + alert
- [x] Step 6: Real test
- [x] Cloud server deployed on Cloud Run (Nuno)
- [x] Phone side of accounts + push: server client, login logic, push receiving (Nuno)
- [x] Screens + friend feature connected to the server (Zenon)
- [x] Step 8: Cloud mode (server live)
- [ ] Step 9: Evaluation (on-device vs cloud)
- [ ] Step 10 (optional): 3-tier upgrade
