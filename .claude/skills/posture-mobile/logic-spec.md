## 4. The Python side (model, data, evaluation)

| File | What it is |
|---|---|
| `src/core/normalizer.py` | Feature normalization (subtract calibration). |
| `models/posture_model.pkl` | `RandomForestClassifier` (100 trees, max_depth 10, random_state 42), scikit-learn 1.3.2. Classes: 0 = good, 1 = bad. |
| `models/scaler.pkl` | `StandardScaler`, applied after normalization, before the model. |
| `data/posture_data.csv` | Training data (already normalized deltas; it does **not** contain raw coordinates or the calibration, so it can't be converted to different feature definitions). |
| `src/core/evaluate_external_test.py` | Runs every `data/test_frames/*.mp4` through the same logic as the app (calibrates from the first 5 s) → `data/reports/<name>/wyniki_detekcji.csv`. |
| `src/core/add_ground_truth.py` | Adds ground-truth labels from time segments (`GROUND_TRUTH` dict) to those CSVs. |
| `src/training/*.ipynb` | Training, grid search, evaluation notebooks (stay in Python). |

Python version 3.11.9; `requirements.txt` has the library versions.
## 5. Exact logic spec (port 1:1 so the model behaves the same)

### 5.1 Features (order matters, it's the scaler/model input order)
```
[nose_x, nose_y, nose_z,
 left_shoulder_x, left_shoulder_y, left_shoulder_z,
 right_shoulder_x, right_shoulder_y, right_shoulder_z]
```
MediaPipe landmark indices: nose = 0, left_shoulder = 11, right_shoulder = 12.
Values are MediaPipe **normalized** landmarks (x, y in 0..1 of the image width/height; z relative depth).

### 5.2 Image preprocessing ⚠️
- In Python the frame is **mirrored horizontally before pose detection** (`cv2.flip(frame, 1)`).
  The model was trained on mirrored frames → on Android **mirror the bitmap before passing it to MediaPipe**.
  If skipped, left/right shoulder swap and predictions are wrong.
- Rotate the frame upright first (CameraX `imageInfo.rotationDegrees`). Phone in **landscape**.
- Webcam frames were 4:3 (640×480). Request a **4:3** analysis resolution on Android (x/y are fractions of
  width/height, so the aspect ratio changes the scale of movements).

Verified (Step 0.3, testp6, upright frames): Tasks PoseLandmarker + mirroring = 89.69% smoothed accuracy (legacy 89.45%). testp6 is stored upside down; OpenCV ignores the rotation, see PROGRESS.md P9.
Without mirroring, Tasks drops to 82.31%. The old test-video evaluation (evaluate_external_test.py) 
 did not mirror, unlike training and the live app.
### 5.3 Pose model settings
- Python uses legacy `mp.solutions.pose` with `model_complexity=1` → on Android use **`pose_landmarker_full.task`**
  (MediaPipe Tasks `PoseLandmarker`, `RunningMode.LIVE_STREAM`, one pose).
- Confidence: monitoring 0.6 (detection + tracking); calibration 0.7.
- Note: Tasks `PoseLandmarker` is a newer model than legacy `solutions.pose`. Values should be close but verify
  (plan step 0.3).
- Not MoveNet (listed in the slides): it has no z coordinate, and our model needs nose/shoulder z.

### 5.4 Calibration
1. User sits straight, presses Start.
2. For **5.0 s**, collect a sample from each frame where `(visibility[11] + visibility[12]) / 2 > 0.6`.
3. If **≥ 10 samples**: calibration = mean of each of the 9 values. Otherwise: fail, ask to retry.
4. Store as `{ "nose_x": …, "nose_y": …, …, "right_shoulder_z": … }` (same keys as the Python calibration profiles).

### 5.5 Per-frame pipeline
```
features   = 9 values (5.1)
normalized = features[i] - calibration[key_i]
scaled     = (normalized - scaler.mean_) / scaler.scale_     # inside the ONNX pipeline
pred       = model.predict(scaled)          # 0 good, 1 bad
confidence = predict_proba(scaled)[pred]
```
- Run inference at most every **0.2 s (5 Hz)**; other frames reuse the last label.
- **Smoothing:** keep the last **20** predictions; smoothed label = bad if **≥ 14** (70%) of them are bad.
- **Bad timer:** when smoothed label becomes bad, start `badSince`; `badSeconds = now − badSince`.
  Smoothed label good → reset `badSince`.
- **Bad posture sign:** `badSeconds ≥ 3.0` → show red "Bad posture" sign until posture is good again.
  No vibration, no sound (D6).
- **10-minute alert:** `badSeconds ≥ 600` (i.e. 10 min of *continuous* smoothed-bad posture) → fire
  `LongBadPostureAlert` **once** for that episode (MVP: on-screen alert dialog). Smoothed label good → reset
  `badSince` and allow the alert again next episode.
- **No person detected:** reset the bad and good timers.
- **Only part of the person visible** (nose or a shoulder with MediaPipe visibility < 0.5, e.g. only the face): treated
  like "no person": not classified, timers reset, the screen says "Not fully in view". MediaPipe guesses the
  positions of out-of-view landmarks, and judging guesses mostly gave "good". (Stricter than the desktop app.)
- Real-world delay ≈ 2.8 s (smoothing fills up) + 3 s threshold ≈ 6 s. Same as the desktop app; **kept on purpose** (D7).

⚠️ Difference from desktop: Python's 10-min `STRETCH_LIMIT` is **cumulative** (bad time adds up and only
resets after 2 min of good posture, `RECOVERY_LIMIT`). The mobile 10-min alert is **continuous** bad posture (D6).

Dropped for the MVP (exists in Python): cumulative `STRETCH_LIMIT` + GIF stretch alert, 2-minute
`RECOVERY_LIMIT`, session events/statistics saving, profile list.

