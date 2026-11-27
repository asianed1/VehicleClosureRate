# VehicleClosureRate (Android / Kotlin / Jetpack Compose / CameraX)

Real-time forward collision closure-rate monitor that processes live camera frames strictly in memory (`ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST`) without saving video files to storage.

## Architecture

- `vision/CameraPipeline.kt` — CameraX `Preview` + `ImageAnalysis` using reusable RGBA_8888 RAM buffers and hardware sensor timestamps.
- `vision/VehicleDetector.kt` — On-device MediaPipe `ObjectDetector` (`efficientdet_lite0.tflite`) filtering `car`, `truck`, `bus`, and `motorcycle` with GPU/CPU fallback.
- `vision/NightTaillightDetector.kt` — Low-light red-halo taillight pair detector, MediaPipe fusion, and rear brake-light intensity analyzer.
- `tracking/ScaleLadder.kt` — 6-rung logarithmic perspective scale ladder (`0.06`, `0.10`, `0.16`, `0.26`, `0.42`, `0.68` of frame diagonal).
- `tracking/CorridorClosureTracker.kt` — IoU + center-distance multi-frame ID tracker, configurable center-corridor filter, upward rung crossing timer, 3.0s stale timer reset, persistence debounce, cooldown, and independent brake-light trigger.
- `alert/ClosureAlertManager.kt` — 0 dBFS `AudioTrack` siren (`USAGE_ALARM` + `FLAG_AUDIBILITY_ENFORCED` with `STREAM_ALARM` bypass boost), two fast C6 brake-light beeps, `Vibrator` haptics, optional TTS, mute toggle, and test alarm.
- `ui/HudOverlayCanvas.kt` & `ui/VehicleClosureScreen.kt` — Compose Canvas overlay with corridor guides, 3-pixel green/red bounding boxes, pulsing red screen border, Night mode toggle, brake banner, and calibration controls.

## Building in Android Studio

1. Open the `android-project/` folder in Android Studio Ladybug or newer.
2. Gradle automatically runs `downloadDetectorModel` before `preBuild` to place `efficientdet_lite0.tflite` into `app/src/main/assets/`.
3. Deploy to a physical Android device (API 26+) and grant camera permission.
