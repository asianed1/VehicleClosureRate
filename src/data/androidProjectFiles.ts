import mainActivityKt from '../../android-project/app/src/main/java/com/vehicleclosurerate/MainActivity.kt?raw';
import scaleLadderKt from '../../android-project/app/src/main/java/com/vehicleclosurerate/tracking/ScaleLadder.kt?raw';
import corridorClosureTrackerKt from '../../android-project/app/src/main/java/com/vehicleclosurerate/tracking/CorridorClosureTracker.kt?raw';
import cameraPipelineKt from '../../android-project/app/src/main/java/com/vehicleclosurerate/vision/CameraPipeline.kt?raw';
import nightTaillightDetectorKt from '../../android-project/app/src/main/java/com/vehicleclosurerate/vision/NightTaillightDetector.kt?raw';
import vehicleDetectorKt from '../../android-project/app/src/main/java/com/vehicleclosurerate/vision/VehicleDetector.kt?raw';
import closureAlertManagerKt from '../../android-project/app/src/main/java/com/vehicleclosurerate/alert/ClosureAlertManager.kt?raw';
import hudOverlayCanvasKt from '../../android-project/app/src/main/java/com/vehicleclosurerate/ui/HudOverlayCanvas.kt?raw';
import vehicleClosureScreenKt from '../../android-project/app/src/main/java/com/vehicleclosurerate/ui/VehicleClosureScreen.kt?raw';
import androidManifestXml from '../../android-project/app/src/main/AndroidManifest.xml?raw';
import appBuildGradleKts from '../../android-project/app/build.gradle.kts?raw';
import rootBuildGradleKts from '../../android-project/build.gradle.kts?raw';
import settingsGradleKts from '../../android-project/settings.gradle.kts?raw';
import libsVersionsToml from '../../android-project/gradle/libs.versions.toml?raw';
import gradleProperties from '../../android-project/gradle.properties?raw';
import proguardRulesPro from '../../android-project/app/proguard-rules.pro?raw';
import stringsXml from '../../android-project/app/src/main/res/values/strings.xml?raw';
import themesXml from '../../android-project/app/src/main/res/values/themes.xml?raw';
import readmeMd from '../../android-project/README.md?raw';
import buildAndroidYml from '../../android-project/.github/workflows/build-android.yml?raw';
import gradleWrapperProps from '../../android-project/gradle/wrapper/gradle-wrapper.properties?raw';
import trackerTestKt from '../../android-project/app/src/test/java/com/vehicleclosurerate/CorridorClosureTrackerTest.kt?raw';
import icLauncherXml from '../../android-project/app/src/main/res/mipmap-anydpi-v26/ic_launcher.xml?raw';
import icLauncherRoundXml from '../../android-project/app/src/main/res/mipmap-anydpi-v26/ic_launcher_round.xml?raw';

export interface AndroidSourceFile {
  id: string;
  path: string;
  zipPath: string;
  layer: 'Tracking' | 'Vision' | 'Alert' | 'Compose UI' | 'Gradle & Config';
  summary: string;
  content: string;
}

export const ANDROID_PROJECT_FILES: AndroidSourceFile[] = [
  {
    id: 'corridor-tracker',
    path: 'tracking/CorridorClosureTracker.kt',
    zipPath: 'VehicleClosureRate/app/src/main/java/com/vehicleclosurerate/tracking/CorridorClosureTracker.kt',
    layer: 'Tracking',
    summary: 'IoU + center-distance ID tracker, center-corridor gate, 2-rung fast-crossing confirmation, Caution/Imminent tiers, and 3.0s stale reset.',
    content: corridorClosureTrackerKt,
  },
  {
    id: 'scale-ladder',
    path: 'tracking/ScaleLadder.kt',
    zipPath: 'VehicleClosureRate/app/src/main/java/com/vehicleclosurerate/tracking/ScaleLadder.kt',
    layer: 'Tracking',
    summary: '10-rung logarithmic scale ladder (0.06 to 0.68) with Far Caution (R1–R5) vs Near Imminent (R6–R10) proximity zones.',
    content: scaleLadderKt,
  },
  {
    id: 'camera-pipeline',
    path: 'vision/CameraPipeline.kt',
    zipPath: 'VehicleClosureRate/app/src/main/java/com/vehicleclosurerate/vision/CameraPipeline.kt',
    layer: 'Vision',
    summary: 'Zero-storage CameraX Preview + ImageAnalysis (STRATEGY_KEEP_ONLY_LATEST) with reusable RGBA_8888 RAM buffer.',
    content: cameraPipelineKt,
  },
  {
    id: 'night-taillight-detector',
    path: 'vision/NightTaillightDetector.kt',
    zipPath: 'VehicleClosureRate/app/src/main/java/com/vehicleclosurerate/vision/NightTaillightDetector.kt',
    layer: 'Vision',
    summary: 'Daytime + nighttime rear brake-light & CHMSL analyzer, plus dark-scene red-halo pair fusion.',
    content: nightTaillightDetectorKt,
  },
  {
    id: 'vehicle-detector',
    path: 'vision/VehicleDetector.kt',
    zipPath: 'VehicleClosureRate/app/src/main/java/com/vehicleclosurerate/vision/VehicleDetector.kt',
    layer: 'Vision',
    summary: 'On-device MediaPipe ObjectDetector filtering car, truck, bus, and motorcycle with GPU/CPU fallback.',
    content: vehicleDetectorKt,
  },
  {
    id: 'alert-manager',
    path: 'alert/ClosureAlertManager.kt',
    zipPath: 'VehicleClosureRate/app/src/main/java/com/vehicleclosurerate/alert/ClosureAlertManager.kt',
    layer: 'Alert',
    summary: 'Soft-clipped 2.4–3.1 kHz AudioTrack siren with LoudnessEnhancer DSP boost, 2 fast C6 brake beeps, Vibrator haptics, and optional TTS.',
    content: closureAlertManagerKt,
  },
  {
    id: 'hud-overlay',
    path: 'ui/HudOverlayCanvas.kt',
    zipPath: 'VehicleClosureRate/app/src/main/java/com/vehicleclosurerate/ui/HudOverlayCanvas.kt',
    layer: 'Compose UI',
    summary: 'Compose Canvas drawing thick corridor guides, concentric 10-rung ladder frames, 3x-thick 12–16.5dp boxes, and 14dp pulsing border.',
    content: hudOverlayCanvasKt,
  },
  {
    id: 'closure-screen',
    path: 'ui/VehicleClosureScreen.kt',
    zipPath: 'VehicleClosureRate/app/src/main/java/com/vehicleclosurerate/ui/VehicleClosureScreen.kt',
    layer: 'Compose UI',
    summary: 'Horizontal sensorLandscape CameraX HUD, permission flow, FLAG_KEEP_SCREEN_ON, collapsible sliders, and Capture Fastest Pass.',
    content: vehicleClosureScreenKt,
  },
  {
    id: 'main-activity',
    path: 'MainActivity.kt',
    zipPath: 'VehicleClosureRate/app/src/main/java/com/vehicleclosurerate/MainActivity.kt',
    layer: 'Compose UI',
    summary: 'Edge-to-edge ComponentActivity entrypoint hosting VehicleClosureScreen.',
    content: mainActivityKt,
  },
  {
    id: 'app-gradle',
    path: 'app/build.gradle.kts',
    zipPath: 'VehicleClosureRate/app/build.gradle.kts',
    layer: 'Gradle & Config',
    summary: 'Module Gradle config with CameraX, Compose BOM, MediaPipe Vision, and preBuild TFLite model download task.',
    content: appBuildGradleKts,
  },
  {
    id: 'manifest',
    path: 'app/src/main/AndroidManifest.xml',
    zipPath: 'VehicleClosureRate/app/src/main/AndroidManifest.xml',
    layer: 'Gradle & Config',
    summary: 'Locks MainActivity to sensorLandscape and requests CAMERA and VIBRATE permissions only — zero storage permissions.',
    content: androidManifestXml,
  },
  {
    id: 'libs-toml',
    path: 'gradle/libs.versions.toml',
    zipPath: 'VehicleClosureRate/gradle/libs.versions.toml',
    layer: 'Gradle & Config',
    summary: 'Gradle version catalog pinning CameraX 1.4.0, MediaPipe 0.10.18, and Jetpack Compose.',
    content: libsVersionsToml,
  },
  {
    id: 'root-gradle',
    path: 'build.gradle.kts',
    zipPath: 'VehicleClosureRate/build.gradle.kts',
    layer: 'Gradle & Config',
    summary: 'Root Gradle plugin declarations.',
    content: rootBuildGradleKts,
  },
  {
    id: 'settings-gradle',
    path: 'settings.gradle.kts',
    zipPath: 'VehicleClosureRate/settings.gradle.kts',
    layer: 'Gradle & Config',
    summary: 'Gradle project settings and repository resolution.',
    content: settingsGradleKts,
  },
  {
    id: 'gradle-props',
    path: 'gradle.properties',
    zipPath: 'VehicleClosureRate/gradle.properties',
    layer: 'Gradle & Config',
    summary: 'JVM heap and AndroidX settings.',
    content: gradleProperties,
  },
  {
    id: 'proguard',
    path: 'app/proguard-rules.pro',
    zipPath: 'VehicleClosureRate/app/proguard-rules.pro',
    layer: 'Gradle & Config',
    summary: 'ProGuard keep rules for MediaPipe.',
    content: proguardRulesPro,
  },
  {
    id: 'strings-xml',
    path: 'app/src/main/res/values/strings.xml',
    zipPath: 'VehicleClosureRate/app/src/main/res/values/strings.xml',
    layer: 'Gradle & Config',
    summary: 'Android app name string resource.',
    content: stringsXml,
  },
  {
    id: 'themes-xml',
    path: 'app/src/main/res/values/themes.xml',
    zipPath: 'VehicleClosureRate/app/src/main/res/values/themes.xml',
    layer: 'Gradle & Config',
    summary: 'Dark full-screen window theme.',
    content: themesXml,
  },
  {
    id: 'ic-launcher-xml',
    path: 'app/src/main/res/mipmap-anydpi-v26/ic_launcher.xml',
    zipPath: 'VehicleClosureRate/app/src/main/res/mipmap-anydpi-v26/ic_launcher.xml',
    layer: 'Gradle & Config',
    summary: 'Adaptive launcher icon referencing white background and inline-cars logo foreground.',
    content: icLauncherXml,
  },
  {
    id: 'ic-launcher-round-xml',
    path: 'app/src/main/res/mipmap-anydpi-v26/ic_launcher_round.xml',
    zipPath: 'VehicleClosureRate/app/src/main/res/mipmap-anydpi-v26/ic_launcher_round.xml',
    layer: 'Gradle & Config',
    summary: 'Adaptive circular launcher icon referencing white background and logo foreground.',
    content: icLauncherRoundXml,
  },
  {
    id: 'tracker-test',
    path: 'app/src/test/.../CorridorClosureTrackerTest.kt',
    zipPath: 'VehicleClosureRate/app/src/test/java/com/vehicleclosurerate/CorridorClosureTrackerTest.kt',
    layer: 'Tracking',
    summary: 'JVM unit tests verifying 10-rung ladder, 2-crossing rule, Caution/Imminent escalation, corridor gate, and 3.0s stale reset.',
    content: trackerTestKt,
  },
  {
    id: 'gh-workflow',
    path: '.github/workflows/build-android.yml',
    zipPath: 'VehicleClosureRate/.github/workflows/build-android.yml',
    layer: 'Gradle & Config',
    summary: 'GitHub Actions workflow building Debug APK, Release APK, and Release AAB artifacts on push.',
    content: buildAndroidYml,
  },
  {
    id: 'gradle-wrapper',
    path: 'gradle/wrapper/gradle-wrapper.properties',
    zipPath: 'VehicleClosureRate/gradle/wrapper/gradle-wrapper.properties',
    layer: 'Gradle & Config',
    summary: 'Gradle 8.9 distribution properties.',
    content: gradleWrapperProps,
  },
  {
    id: 'readme-md',
    path: 'README.md',
    zipPath: 'VehicleClosureRate/README.md',
    layer: 'Gradle & Config',
    summary: 'Architecture summary and Android Studio setup instructions.',
    content: readmeMd,
  },
];
