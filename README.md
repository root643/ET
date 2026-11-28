# E.T. (Echo Transformers) — Non-Invasive Blood Pressure & Cardiovascular Monitoring

> 🏆 **Harvard Hackathon Finalists** — Real Colegio Complutense at Harvard University & Harvard Health Systems Innovation Lab ([Read the LinkedIn announcement](https://www.linkedin.com/feed/update/urn:li:activity:7463353268828700672/))

**E.T. (Echo Transformers)** is an Android application and on-device deep learning pipeline for non-invasive, calibration-free blood pressure estimation using smartphone sensors.

## Story & Hackathon Achievement

Built for the Hackathon Challenge organized by the **Real Colegio Complutense at Harvard University** and the **Harvard Health Systems Innovation Lab**, our team tackled a critical global health problem: **blood pressure**—the vital sign associated with the highest mortality risk, yet rarely measured as frequently as needed.

To solve this without external hardware, we designed a custom neural network called **E.T. (Echo Transformers)** that leverages **PAT (Pulse Arrival Time)**—the time it takes for the heartbeat "echo" to travel from the chest to the finger, which is inversely proportional to blood pressure.

Running **locally and in real time** on a smartphone:
- **Camera + Flash (PPG)**: Captures the pulse wave at the fingertip.
- **Accelerometer (SCG)**: Captures the mechanical heartbeat at the chest.
- **Calibration-Free Accuracy**: Achieved **±12 mmHg accuracy without prior calibration**, along with a **confidence score** so the user knows whether a measurement should be retaken.

This working prototype earned us a spot as **Finalists at the Harvard Hackathon**.

### Demo Videos
- [Elevator Pitch](https://lnkd.in/e2vf-aVi)
- [Technical Demo](https://lnkd.in/eqqjqmMG)

## Key Features

- **On-Device AI Inference**: Runs the **T-CAMU** neural network (`tcamu_samsung_npu.onnx`) locally on Android via **ONNX Runtime**.
- **Multi-Sensor Acquisition**:
  - **PPG (Photoplethysmography)** via CameraX (`CameraManager`, `PpgAnalyzer`, `PpgWaveform`).
  - **SCG (Seismocardiography) & Respiration** via the device accelerometer (`AccelerometerManager`).
  - **Proximity Detection** (`ProximityManager`) for guided measurement positioning.
- **Calibration, History & Export**: Supports user profiles (`UserProfile`, `ProfileScreen`), calibration sessions (`CalibrationSession`), local measurement history (`HistoryRepository`), and session data export (`SessionExporter`).

## Repository Structure

```text
ET/
├── app/                          # Android application (Kotlin + Jetpack Compose)
│   └── src/main/
│       ├── assets/               # On-device ONNX model (tcamu_samsung_npu.onnx)
│       └── java/com/example/et/  # App source code (sensors, UI, ONNX inference)
├── resources/
│   ├── Hackathon_IA/             # T-CAMU model training & signal analysis scripts (Python)
│   └── modelov4/                 # Trained PyTorch weights, scalers, and ONNX export scripts
├── build.gradle.kts
└── settings.gradle.kts
```

## Tech Stack

- **Android**: Kotlin, Jetpack Compose, Material 3, CameraX, ONNX Runtime Android (`minSdk 28`, `targetSdk 36`, Java 11).
- **Machine Learning**: PyTorch, ONNX, scikit-learn, NumPy, joblib (trained on VitalDB waveform & clinical context data).

## Getting Started

### Android App

1. Open the project in **Android Studio**.
2. Sync Gradle and build the `:app` module.
3. Run on a physical Android device (required for camera PPG, flash, and accelerometer sensors).

### Model Training & Export (`resources/`)

The `resources/Hackathon_IA/` and `resources/modelov4/` directories contain the Python scripts used to train the T-CAMU architecture (`entrenar_tcamu.py`) and export it to ONNX (`fix_onnx.py`).

> **Note**: Large `.npy` dataset files in `resources/` are tracked with **Git LFS**.

## Team

- **David Hernández González**
- **Héctor Svensson Mellinas** — Mathematics, UCM
- **Víctor Rodríguez Arjonilla** — Pharmacy, UCM
- **Juan Barbas** — Data Science, UCM

## Recognition

Finalists at the **Real Colegio Complutense at Harvard University** & **Harvard Health Systems Innovation Lab** Hackathon:  
🔗 https://www.linkedin.com/feed/update/urn:li:activity:7463353268828700672/
