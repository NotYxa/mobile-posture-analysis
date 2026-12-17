# Evaluation: on-device vs cloud classification

PostureGuard can decide "good" or "bad posture" in two places: **on the phone** (the default) or **in the cloud**
(the phone sends 9 numbers per check to the server). This document compares the two modes on accuracy, speed,
data use, battery and offline behaviour.

## Setup

- **Phone:** Samsung SM-A566B, Android 17, standing at its real position on the desk, connected over Mobile Network.
- **Server:** FastAPI on Google Cloud Run (europe-west8), running the same `posture_model.onnx` as the phone.
- **Cloud mode** sends samples in batches: 5 samples per request (or after 1 s), so about 1 request per second.
- **8 sessions**, all recorded on 2026-12-16:

| Session | Type | Mode | Length | Power |
|---|---|---|---|---|
| `20261216_200028_guided` | guided test | on-device | 5 min | charging |
| `20261216_200611_guided` | guided test | on-device | 5 min | charging |
| `20261216_201215_guided` | guided test | cloud | 5 min | charging |
| `20261216_201802_guided` | guided test (after recalibrating) | cloud | 5 min | charging |
| `20261216_202421_free` | free recording | cloud | 30 min | charging |
| `20261216_205436_free` | free recording | on-device | 30 min | charging |
| `20261216_213427_free` | free recording | cloud | 30 min | unplugged |
| `20261216_221445_free` | free recording | on-device | 34 min | unplugged |

- **Guided test:** the app tells the user what to do and records what it was told, which gives the ground truth:
  sit straight 60 s → slouch slightly 45 s → straight 45 s → slouch strongly 45 s → straight 45 s → slouch slightly
  45 s → straight 30 s.
- **Free recording:** normal use while working, for battery, heat and latency over a longer time.
- **Tools:** `src/evaluation/evaluate_phone_session.py` (per session) and `src/evaluation/compare_sessions.py`
  (comparison). Results are in `data/phone_sessions/comparison_*.csv`; each session folder has `timeline.png` and
  `latency.png`.

**Terms used below:**
- **Sign:** the red "Bad posture" sign, i.e. what the user actually sees. It appears after 3 s of smoothed bad
  posture.
- **Settled:** frames without the first 6 s of each step. The sign is designed to need ~6 s to react, so that delay
  isn't counted as an error.
- **Sensitivity:** how much of the bad posture was caught.
- **Specificity:** how much of the good posture correctly got no warning.

---

## Main findings

1. **Accuracy is the same in both modes.** Both use the same model file. On the PC, the app's on-device answers
   match the original model on the same frames in **99.99–100%** of 19,685 checks, and running the model on the cloud
   sessions' frames gives the same accuracy the app recorded. The differences between runs come from the user's
   posture and calibration in each run, not from where the model runs.
2. **The cloud is about 100× slower per check, and almost all of that is the network.** On the phone one check
   takes **0.9 ms**; a cloud request takes **~93 ms**. The server itself needs only **0.3 ms**, so **99.6%** of the
   cloud time is spent on the network.
3. **The user sees the cloud as ~1 second of extra delay.** Waiting to fill a batch adds ~0.9 s, plus ~0.1 s for the
   request. In the guided tests the red sign appeared **8.6 s** after slouching in cloud mode vs **7.4 s** on-device.
4. **Cloud mode saves no battery.** Finding the body in the camera image (pose detection, 67 ms per frame) is ~92% of
   the phone's work, and it stays on the phone in both modes. The classifier is only 0.11 ms. Unplugged, the phone
   drained **24.1 %/h** in cloud mode vs **22.7 %/h** on-device (~5% more current, from the radio).
5. **Cloud mode needs a connection.** During a ~22 s connection drop, the app showed "Can't reach the cloud" and
   couldn't check posture, then recovered by itself. On-device works offline. Cloud mode also uses **~3.6 MB of data
   per hour**; on-device uses none.
6. **Calibration matters more than the mode.** Accuracy dropped over three runs on one calibration and was the best
   of all runs right after recalibrating (see Accuracy).

**Conclusion:** on-device is faster, works offline, uses no data and costs no more battery, so it is the default.
The cloud is used where shared data is needed: accounts, friend alerts and checking a friend's "hold good posture
for 5 s" task.

---

## Accuracy (guided tests)

Red sign, settled frames:

| Run | Mode | Sign accuracy | Sensitivity (bad caught) | Specificity (good, no warning) | False alarms per run |
|---|---|---|---|---|---|
| 1 `200028` | on-device | 89.98% | 90.33% | 89.72% | 2 |
| 2 `200611` | on-device | 91.76% | 96.50% | 87.66% | 4 |
| 3 `201215` | cloud | 79.67% | 97.42% | 66.33% | 6 |
| 4 `201802` | cloud (recalibrated) | **95.38%** | 93.32% | **96.85%** | 1 |
| **Mean** | on-device / cloud | 90.87% / 87.53% | 93.41% / 95.37% | 88.69% / 81.59% | 3.0 / 3.5 |

A false alarm means the red sign switched on while the user was told to sit straight.

Slight vs strong slouching (sign correct, settled):

| Run | Sitting straight | Slight slouch | Strong slouch |
|---|---|---|---|
| 1 on-device | 89.72% | 90.68% | 89.59% |
| 2 on-device | 87.66% | 97.99% | 93.63% |
| 3 cloud | 66.33% | 100.00% | 92.39% |
| 4 cloud | 96.85% | 92.89% | 94.24% |

**Slight slouching is detected as well as strong slouching.** The model's weak spot is the opposite case: sometimes
calling straight sitting "bad".

**Why run 3 is weaker: calibration drift.** Runs 1–3 used the same calibration, done before run 1. In those runs
the model's single answers were correct while sitting straight **67% → 60% → 41%** of the time. After recalibrating,
run 4 reached **88%**, the best of all runs. The user's "straight" position slowly moved away from the calibrated one
over ~18 minutes. Running the model on run 3's frames on the PC gives the same result, so the cloud didn't cause
it. In practice: **recalibrate after a break or after changing position.**

**Smoothing makes the warning reliable.** Single model answers are right only ~77% of the time, mostly because of
false "bad" answers while sitting straight. Requiring 14 of the last 20 answers to be "bad", and then 3 s more,
raises this to **~90%** on the red sign. The cost is a ~7 s delay before the warning, which is intended: reaching
for a cup or looking at notes shouldn't trigger it.

---

## Speed (latency)

| | On-device | Cloud |
|---|---|---|
| Time per check, mean | **0.9 ms** | **92.7 ms** (sessions: 78–110 ms) |
| Median / 95th percentile | 0.6–0.7 / 1.8–2.5 ms | 67–71 / 133–218 ms |
| Model time on the server | – | 0.3 ms |
| Network share of the time | – | 99.6% |
| Checks per minute | ~260, one sample each | ~50 requests, 5 samples each |
| Extra delay of the oldest sample in a batch | 0 | **~1.0 s** (0.92 s batch wait + request) |
| Slouching → red sign | **7.4 s** (5.7–8.5 s) | **8.6 s** (8.1–8.9 s) |
| Requests slower than 1 s | – | 19 of 3,418 (max 4.2 s) |
| Server cold start | – | not seen (first request 52–85 ms) |
| Failed requests | 0 | 21 of 3,439 (0.6%): 17 during one ~22 s connection drop, 4 timeouts / dropped connections |

The slouching → red sign times count only steps where the sign started from off. (The comparison script's "mean delay
to the red sign" is 6.15 s for both modes, because it also counts steps where the sign was already on, as 0 s.)

## Data sent (cloud mode)

| | Value |
|---|---|
| Upload | ~46–50 kB/min (~970 bytes per request: 5 × 9 numbers + JSON/HTTP overhead) |
| Download | ~13 kB/min (~265 bytes per answer) |
| Total | ~60 kB/min ≈ **3.6 MB per hour** |
| Camera images sent | **none**: only the 9 landmark numbers leave the phone |

## Battery and heat

Unplugged runs (the whole phone: screen at low brightness + camera + pose detection + classifier):

| Session | Mode | Battery drain | Mean current | Pose FPS | Max temperature / Android thermal status |
|---|---|---|---|---|---|
| `221445` (34 min) | on-device | **22.7 % per hour** | 1078 mA | 21.8 | 35.0 °C / 3 |
| `213427` (30 min) | cloud | **24.1 % per hour** | 1127 mA | 20.3 | 34.9 °C / 4 |

- In both modes a full battery lasts **about 4–4.5 hours** of monitoring.
- Android reports battery in whole percent, so over 30 min the drain is only accurate to about ±2 % per hour. The
  current (mA) is the more precise comparison: cloud mode used **~5% more**.
- Charging runs got warmer (up to 37.2 °C). Pose detection stayed at 18–22 frames per second in every run, so the
  phone didn't slow down noticeably from heat.
- An earlier unplugged on-device run (November, before the cloud mode existed) gave 22.1 % per hour, close to
  today's 22.7 %.

---

## Limitations

- **Small sample:** 2 guided runs per mode, one person, one phone, one evening.
- **Order:** the cloud runs came after the on-device runs, so the phone was warmer (slightly lower FPS: 18.6–19.5
  vs 20.9–21.6) and the calibration was older.
- **Charging:** the guided tests ran while charging, so battery comes only from the two unplugged free recordings.
- **Ground truth from the script:** if the user didn't sit perfectly straight when told to, that counts against the
  model.
## Background

- **Why send 5 checks together?** The app checks posture 5 times per second. Sending each check to the server
  on its own would mean 5 messages every second. Instead, the phone collects 5 checks and sends them in one message,
  so it sends only 1 message per second. The downside is that the first check waits up to 1 second before it is sent.
  That doesn't really matter: the red sign already waits about 7 seconds on purpose (so a short movement doesn't
  trigger it), and 1 second more is hardly noticeable.
- **Why send numbers, not images?** Privacy (no video leaves the phone) and much less data.
- **Where the edge fits:** in this 2-tier setup the phone itself is the edge (on-device processing). The optional
  3-tier upgrade would add the PC as an edge server running the same `/predict` code.
- **Why an older version of the model library?** ONNX Runtime is the library that runs the model on the phone.
  Its newer versions 1.26 and 1.27 have bugs with our model: 1.27 always answered "bad posture", even when the
  posture was good, and 1.26 gave wrong results altogether. So the app uses version 1.25.1, which works correctly.
  As an extra safety step, the app doesn't trust the model's final "good/bad" answer directly. It looks at the
  model's score for "bad" (for example 80% bad) and decides itself: over 50% means bad. (Details: `PROGRESS.md`, problem P3.)
