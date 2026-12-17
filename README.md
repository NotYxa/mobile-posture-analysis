# PostureGuard

An Android app that watches your sitting posture through the phone's front camera and tells you when you slouch.
A cloud backend adds accounts, friends and push notifications.

- **On the phone:** MediaPipe finds your nose and shoulders, a RandomForest model (ONNX) compares them with your
  calibrated "sitting straight" position, and the app shows a red **Bad posture** sign after 3 s and an alert after
  10 minutes of continuous bad posture. Images never leave the phone, only 9 numbers per check.
- **In the cloud:** FastAPI server on Google Cloud Run with Firebase login and push notifications and a Postgres
  database: friends, favourite friends notified about your alerts, and "hold good posture for 5 s" challenges
  verified by the same model in the cloud.
- **Classification on-device or in the cloud** (switch in Settings), to compare speed, battery and offline behaviour.

## Results

The app catches slouching correctly about **90% of the time**, and it does equally well whether the model runs on the
phone or in the cloud, because both use the same model. Running it on the phone is much faster (**1 ms** vs **~90 ms**
per check, so the warning comes about **1 s sooner**), works without internet, and sends no data. The cloud saves no
battery either (**~23–24 % per hour** in both modes), so on-device is the default.
Details: [`docs/EVALUATION.md`](docs/EVALUATION.md).

## Repository

| Folder | What |
|---|---|
| `android/` | The app (Kotlin, Jetpack Compose, CameraX, MediaPipe, ONNX Runtime). Rules for contributors: `android/AGENTS.md` |
| `cloud/` | The server (FastAPI, Docker, Cloud Run). Setup and API: `cloud/README.md` |
| `models/` | The posture model (`.onnx` for the app and server, `.pkl` source), the pose model, test cases |
| `src/collection/`, `src/training/` | Data collection and model training / evaluation notebooks |
| `src/export/` | ONNX export and equality check |
| `src/core/`, `src/evaluation/` | Evaluation on test videos and on recorded phone sessions |
| `data/` | Training data, test reports, phone session results |
| `docs/PROGRESS.md` | Progress log with problems and measurements |

Plan, decisions and team split: [`.claude/skills/posture-mobile/SKILL.md`](.claude/skills/posture-mobile/SKILL.md).

## Running it

- **App:** open `android/` in Android Studio → Sync → Run on a phone or emulator (API 26+). The default server
  address is the deployed cloud server; change it in Settings.
- **Server:** see `cloud/README.md` (tests, local run, deployment).
- **Python tools** (training, export, evaluation): Python 3.11,
  `pip install -r requirements.txt` (+ `requirements-export.txt` for the ONNX export).

## Team

Emilia Urbanek: model, on-device pipeline, evaluation · Zenon Nakamura: UI/UX and friend feature, notifications ·
Nuno Silva: cloud, accounts and notifications.
