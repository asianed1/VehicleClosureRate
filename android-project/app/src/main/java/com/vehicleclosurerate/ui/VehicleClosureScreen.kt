package com.vehicleclosurerate.ui

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.view.WindowManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.vehicleclosurerate.R
import com.vehicleclosurerate.alert.ClosureAlertManager
import com.vehicleclosurerate.tracking.AlertSeverity
import com.vehicleclosurerate.tracking.ClosureTrackerConfig
import com.vehicleclosurerate.tracking.CorridorClosureTracker
import com.vehicleclosurerate.tracking.TrackerSnapshot
import com.vehicleclosurerate.vision.CameraPipeline
import com.vehicleclosurerate.vision.NightTaillightDetector
import androidx.compose.material.icons.filled.NightsStay
import androidx.compose.material3.TextButton
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale

@Composable
fun VehicleClosureScreen() {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()

    var hasCameraPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
        )
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasCameraPermission = granted
    }

    LaunchedEffect(Unit) {
        if (!hasCameraPermission) {
            permissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    var isPaused by remember { mutableStateOf(false) }
    var isMuted by remember { mutableStateOf(false) }
    var speedThresholdSec by remember { mutableFloatStateOf(0.45f) }
    var corridorHalfWidth by remember { mutableFloatStateOf(0.16f) }
    var isCapturingPass by remember { mutableStateOf(false) }
    var testAlarmActive by remember { mutableStateOf(false) }
    var showTuneControls by remember { mutableStateOf(false) }
    var nightMode by remember { mutableStateOf(NightTaillightDetector.NightMode.AUTO) }
    var isNightActive by remember { mutableStateOf(false) }
    var detectorError by remember { mutableStateOf<String?>(null) }

    var snapshot by remember {
        mutableStateOf(
            TrackerSnapshot(
                tracks = emptyList(),
                fastestRecentCrossingSec = null,
                activeCorridorRungIndex = -1,
                activeCorridorRungLabel = null,
                activeCorridorBoxState = null,
                activeRungTimerSec = null,
                isAlarmActive = false,
                activeAlertEvent = null,
                newlyTriggeredAlert = null,
                isBrakeAlertActive = false,
                activeBrakeEvent = null,
                newlyTriggeredBrakeAlert = null,
                capturedFastestPassSec = null
            )
        )
    }
    var frameWidth by remember { mutableIntStateOf(1280) }
    var frameHeight by remember { mutableIntStateOf(720) }

    val tracker = remember { CorridorClosureTracker() }
    val alertManager = remember { ClosureAlertManager(context) }

    // Keep screen awake while active monitoring is running
    DisposableEffect(hasCameraPermission, isPaused) {
        val window = (context as? Activity)?.window
        if (hasCameraPermission && !isPaused) {
            window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        onDispose {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    // Sync configuration updates into the tracker
    LaunchedEffect(speedThresholdSec, corridorHalfWidth) {
        tracker.updateConfig(
            ClosureTrackerConfig(
                corridorHalfWidth = corridorHalfWidth,
                speedThresholdSec = speedThresholdSec
            )
        )
    }

    LaunchedEffect(isMuted) {
        alertManager.isMuted = isMuted
    }

    DisposableEffect(Unit) {
        onDispose {
            alertManager.release()
        }
    }

    if (!hasCameraPermission) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xFF090D14))
                .padding(24.dp),
            contentAlignment = Alignment.Center
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Image(
                    painter = painterResource(id = R.drawable.ic_brand_logo),
                    contentDescription = "VehicleClosureRate logo",
                    modifier = Modifier.size(96.dp),
                    contentScale = ContentScale.Fit
                )
                Text(
                    text = "Camera Access Required",
                    color = Color.White,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "VehicleClosureRate processes live camera frames strictly in RAM without saving video files to storage.",
                    color = Color(0xFF94A3B8),
                    fontSize = 14.sp
                )
                Button(
                    onClick = { permissionLauncher.launch(Manifest.permission.CAMERA) },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF22C55E))
                ) {
                    Text("Grant Camera Permission", color = Color.Black, fontWeight = FontWeight.SemiBold)
                }
            }
        }
        return
    }

    val previewView = remember {
        PreviewView(context).apply {
            scaleType = PreviewView.ScaleType.FILL_CENTER
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        }
    }

    val cameraPipeline = remember {
        CameraPipeline(
            context = context,
            tracker = tracker,
            onFrameTracked = { newSnapshot, w, h, nightOn ->
                snapshot = newSnapshot
                frameWidth = w
                frameHeight = h
                isNightActive = nightOn
                val closureAlert = newSnapshot.newlyTriggeredAlert
                val brakeAlert = newSnapshot.newlyTriggeredBrakeAlert
                if (closureAlert != null) {
                    alertManager.triggerFastClosureAlarm(isImmediateDanger = closureAlert.isImmediateDanger)
                } else if (brakeAlert != null) {
                    if (brakeAlert.isImminentProximity) {
                        alertManager.triggerFastClosureAlarm(
                            isImmediateDanger = true,
                            voicePhraseOverride = "Brake now! Vehicle close"
                        )
                    } else {
                        alertManager.triggerBrakeLightBeep()
                    }
                }
            },
            onDetectorError = { err -> detectorError = err }
        )
    }

    LaunchedEffect(isPaused) {
        cameraPipeline.setPaused(isPaused)
    }

    LaunchedEffect(nightMode) {
        cameraPipeline.setNightMode(nightMode)
    }

    DisposableEffect(lifecycleOwner) {
        cameraPipeline.bind(lifecycleOwner, previewView)
        onDispose {
            cameraPipeline.release()
        }
    }

    val isImminentBrakeActive = snapshot.isBrakeAlertActive &&
        (snapshot.activeBrakeEvent?.isImminentProximity == true)
    val isAlarmShowing = snapshot.isAlarmActive || isImminentBrakeActive || testAlarmActive

    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        // Full-screen CameraX live preview
        AndroidView(
            factory = { previewView },
            modifier = Modifier.fillMaxSize()
        )

        // Graphic overlay: corridor guides + 10-rung concentric ladder + thick green/red boxes + alarm border
        HudOverlayCanvas(
            tracks = snapshot.tracks,
            frameWidth = frameWidth,
            frameHeight = frameHeight,
            corridorHalfWidth = corridorHalfWidth,
            activeCorridorRungIndex = snapshot.activeCorridorRungIndex,
            activeCorridorBoxState = snapshot.activeCorridorBoxState,
            isAlarmActive = isAlarmShowing,
            modifier = Modifier.fillMaxSize()
        )

        // Top HUD Status & High-Visibility Alarm Banner
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xCC0B1018), RoundedCornerShape(12.dp))
                    .border(1.dp, Color(0x3394A3B8), RoundedCornerShape(12.dp))
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Image(
                        painter = painterResource(id = R.drawable.ic_brand_logo),
                        contentDescription = "VehicleClosureRate logo",
                        modifier = Modifier.size(38.dp),
                        contentScale = ContentScale.Fit
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = "VehicleClosureRate",
                            color = Color.White,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold
                        )
                        val fastestText = snapshot.fastestRecentCrossingSec?.let {
                            String.format(Locale.US, "%.2fs", it)
                        } ?: "--"
                        val rungText = snapshot.activeCorridorRungLabel ?: "No Lead Car"
                        val nightLabel = if (isNightActive) " · Night" else ""
                        Text(
                            text = "Fastest: $fastestText  ·  Active: $rungText$nightLabel",
                            color = Color(0xFFCBD5E1),
                            fontSize = 12.sp,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(
                        onClick = {
                            nightMode = when (nightMode) {
                                NightTaillightDetector.NightMode.AUTO -> NightTaillightDetector.NightMode.FORCE_ON
                                NightTaillightDetector.NightMode.FORCE_ON -> NightTaillightDetector.NightMode.OFF
                                NightTaillightDetector.NightMode.OFF -> NightTaillightDetector.NightMode.AUTO
                            }
                        }
                    ) {
                        Icon(
                            imageVector = Icons.Default.NightsStay,
                            contentDescription = "Night taillight mode",
                            tint = if (isNightActive) Color(0xFFF59E0B) else Color(0xFF94A3B8)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = when (nightMode) {
                                NightTaillightDetector.NightMode.AUTO -> "Auto"
                                NightTaillightDetector.NightMode.FORCE_ON -> "Night"
                                NightTaillightDetector.NightMode.OFF -> "Day"
                            },
                            color = Color.White,
                            fontSize = 11.sp
                        )
                    }
                    IconButton(
                        onClick = { isPaused = !isPaused }
                    ) {
                        Icon(
                            imageVector = if (isPaused) Icons.Default.PlayArrow else Icons.Default.Pause,
                            contentDescription = if (isPaused) "Resume" else "Pause",
                            tint = Color.White
                        )
                    }
                    IconButton(
                        onClick = { isMuted = !isMuted }
                    ) {
                        Icon(
                            imageVector = if (isMuted) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
                            contentDescription = if (isMuted) "Unmute" else "Mute",
                            tint = if (isMuted) Color(0xFFF59E0B) else Color.White
                        )
                    }
                }
            }

            if (isAlarmShowing) {
                val isCautionOnly = !testAlarmActive &&
                    !isImminentBrakeActive &&
                    snapshot.activeAlertEvent?.severity == AlertSeverity.CAUTION
                val bannerColor = if (isCautionOnly) Color(0xEED97706) else Color(0xEEB91C1C)
                val textColor = if (isCautionOnly) Color.Black else Color.White
                val subTextColor = if (isCautionOnly) Color(0xFF1E293B) else Color(0xFFFEE2E2)

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(bannerColor, RoundedCornerShape(12.dp))
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Warning,
                        contentDescription = "Closure Alert",
                        tint = textColor
                    )
                    Column {
                        val bannerTitle = when {
                            testAlarmActive -> "IMMEDIATE COLLISION DANGER"
                            isImminentBrakeActive -> "IMMINENT DANGER · BRAKE LIGHTS CLOSE"
                            isCautionOnly -> "CAUTION · FAST CLOSURE (FAR)"
                            else -> "IMMEDIATE COLLISION DANGER"
                        }
                        Text(
                            text = bannerTitle,
                            color = textColor,
                            fontWeight = FontWeight.Bold,
                            fontSize = 15.sp
                        )
                        val detail = when {
                            isImminentBrakeActive -> snapshot.activeBrakeEvent?.let {
                                String.format(
                                    Locale.US,
                                    "Track #%d braking in %s (+%.0f%%) · Max Siren",
                                    it.trackId, it.rungLabel, it.intensityDelta * 100f
                                )
                            } ?: "Close lead vehicle braking"
                            snapshot.activeAlertEvent != null -> snapshot.activeAlertEvent!!.let {
                                String.format(
                                    Locale.US,
                                    "Track #%d broke %d rungs (R%d → R%d) at %.2fs/rung",
                                    it.trackId, it.rungsBroken, it.fromRung, it.toRung, it.crossingTimeSec
                                )
                            }
                            else -> "Test collision alarm triggered"
                        }
                        Text(
                            text = detail,
                            color = subTextColor,
                            fontSize = 12.sp,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                }
            } else if (snapshot.isBrakeAlertActive) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color(0xE6D97706), RoundedCornerShape(12.dp))
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Warning,
                        contentDescription = "Brake Lights Ahead",
                        tint = Color.Black
                    )
                    Column {
                        Text(
                            text = "CAUTION · BRAKE LIGHTS AHEAD",
                            color = Color.Black,
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp
                        )
                        val detail = snapshot.activeBrakeEvent?.let {
                            String.format(
                                Locale.US,
                                "Track #%d (%s) intensified (+%.0f%%) · 2 Fast Beeps",
                                it.trackId, it.rungLabel, it.intensityDelta * 100f
                            )
                        } ?: "Lead vehicle braking"
                        Text(
                            text = detail,
                            color = Color(0xFF1E293B),
                            fontSize = 12.sp,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                }
            }

            if (detectorError != null) {
                Surface(
                    color = Color(0xCC78350F),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Text(
                        text = "Detector asset note: $detectorError",
                        color = Color(0xFFFEF3C7),
                        fontSize = 12.sp,
                        modifier = Modifier.padding(10.dp)
                    )
                }
            }
        }

        // Bottom Landscape-Friendly Calibration & Control Dock
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 14.dp, vertical = 10.dp)
                .background(Color(0xD90B1018), RoundedCornerShape(14.dp))
                .border(1.dp, Color(0x3394A3B8), RoundedCornerShape(14.dp))
                .padding(horizontal = 14.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (showTuneControls) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Min Rung Crossing Time",
                                color = Color.White,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = String.format(Locale.US, "%.2f s", speedThresholdSec),
                                color = Color(0xFF22C55E),
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                        Slider(
                            value = speedThresholdSec,
                            onValueChange = { speedThresholdSec = it },
                            valueRange = 0.10f..1.50f,
                            colors = SliderDefaults.colors(
                                thumbColor = Color(0xFF22C55E),
                                activeTrackColor = Color(0xFF22C55E)
                            )
                        )
                    }

                    Column(modifier = Modifier.weight(1f)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Center Corridor Width",
                                color = Color.White,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = String.format(Locale.US, "±%.0f%%", corridorHalfWidth * 100f),
                                color = Color(0xFFCBD5E1),
                                fontSize = 13.sp,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                        Slider(
                            value = corridorHalfWidth,
                            onValueChange = { corridorHalfWidth = it },
                            valueRange = 0.06f..0.32f,
                            colors = SliderDefaults.colors(
                                thumbColor = Color(0xFFE2E8F0),
                                activeTrackColor = Color(0xFF94A3B8)
                            )
                        )
                    }
                }
            }

            // Compact Horizontal Action Strip
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (!showTuneControls) {
                    Text(
                        text = String.format(
                            Locale.US,
                            "Threshold %.2fs  ·  Corridor ±%.0f%%",
                            speedThresholdSec,
                            corridorHalfWidth * 100f
                        ),
                        color = Color(0xFFCBD5E1),
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace
                    )
                    Spacer(modifier = Modifier.weight(1f))
                } else {
                    Spacer(modifier = Modifier.weight(1f))
                }

                OutlinedButton(
                    onClick = { showTuneControls = !showTuneControls }
                ) {
                    Icon(
                        imageVector = Icons.Default.Tune,
                        contentDescription = null,
                        tint = if (showTuneControls) Color(0xFF22C55E) else Color(0xFFCBD5E1)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (showTuneControls) "Hide Sliders" else "Calibrate",
                        color = Color.White,
                        fontSize = 12.sp
                    )
                }

                Button(
                    onClick = {
                        if (!isCapturingPass) {
                            tracker.startCapturePass()
                            isCapturingPass = true
                        } else {
                            val captured = tracker.stopCapturePass()
                            isCapturingPass = false
                            if (captured != null) {
                                speedThresholdSec = (captured + 0.08f).coerceIn(0.10f, 1.50f)
                            }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (isCapturingPass) Color(0xFFF59E0B) else Color(0xFF1E293B)
                    )
                ) {
                    val label = if (isCapturingPass) {
                        val c = snapshot.capturedFastestPassSec?.let {
                            String.format(Locale.US, " (%.2fs)", it)
                        } ?: ""
                        "Stop Capture$c"
                    } else {
                        "Capture Fastest Pass"
                    }
                    Text(label, color = if (isCapturingPass) Color.Black else Color.White, fontSize = 12.sp)
                }

                OutlinedButton(
                    onClick = {
                        alertManager.triggerTestAlarm()
                        scope.launch {
                            testAlarmActive = true
                            delay(1100L)
                            testAlarmActive = false
                        }
                    }
                ) {
                    Icon(
                        imageVector = Icons.Default.NotificationsActive,
                        contentDescription = null,
                        tint = Color(0xFFEF4444)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Test Alarm", color = Color.White, fontSize = 12.sp)
                }
            }
        }
    }
}
