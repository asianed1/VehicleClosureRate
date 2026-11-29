# VehicleClosureRate (Android / Kotlin / Jetpack Compose / CameraX)

Real-time forward collision closure-rate monitor that processes live camera frames strictly in memory (`ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST`) without saving video files to storage.

## Architecture

- `vision/CameraPipeline.kt` — CameraX `Preview` + `ImageAnalysis` using reusable RGBA_8888 RAM buffers and hardware sensor timestamps.
- `vision/VehicleDetector.kt` — On-device MediaPipe `ObjectDetector` (`efficientdet_lite0.tflite`) filtering `car`, `truck`, `bus`, and `motorcycle` with GPU/CPU fallback.
- `vision/NightTaillightDetector.kt` — Daytime + nighttime rear brake-light & 3rd brake-light analyzer, plus dark-scene red-halo pair detector and MediaPipe fusion.
- `tracking/ScaleLadder.kt` — 10-rung logarithmic perspective scale ladder (`0.060` to `0.680` of frame diagonal, ~1.31× step) split into Far Caution (`R1–R5`) and Near Imminent (`R6–R10`) zones.
- `tracking/CorridorClosureTracker.kt` — IoU + center-distance multi-frame ID tracker, configurable center-corridor filter, 2-rung fast-crossing confirmation, 3.0s stale timer reset, Caution vs Imminent escalation, and proximity-tiered brake-light alerts.
- `alert/ClosureAlertManager.kt` — Soft-clipped `2.4–3.1 kHz` `AudioTrack` siren with `LoudnessEnhancer` DSP gain (`USAGE_ALARM` + `FLAG_AUDIBILITY_ENFORCED` + `STREAM_ALARM` boost), two fast C6 brake-light beeps, `Vibrator` haptics, optional TTS, mute toggle, and test alarm.
- `ui/HudOverlayCanvas.kt` & `ui/VehicleClosureScreen.kt` — `sensorLandscape` horizontal CameraX HUD with thick corridor guides (`7.5dp`), concentric 10-rung reference frames (`6.5–10.5dp`), 3× thick (`12–16.5dp`) green/red bounding boxes, pulsing red screen border (`14dp`), Night mode toggle, Caution/Imminent banners, and collapsible calibration sliders.

## Building in Android Studio

1. Open the `android-project/` folder in Android Studio Ladybug or newer.
2. Gradle automatically runs `downloadDetectorModel` before `preBuild` to place `efficientdet_lite0.tflite` into `app/src/main/assets/`.
3. Deploy to a physical Android device (API 26+) and grant camera permission.
