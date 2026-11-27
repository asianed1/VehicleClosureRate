package com.vehicleclosurerate

import com.vehicleclosurerate.tracking.ClosureTrackerConfig
import com.vehicleclosurerate.tracking.CorridorClosureTracker
import com.vehicleclosurerate.tracking.NormRect
import com.vehicleclosurerate.tracking.ScaleLadder
import com.vehicleclosurerate.tracking.TrackBoxState
import com.vehicleclosurerate.tracking.VehicleDetection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.hypot
import kotlin.math.sqrt

class CorridorClosureTrackerTest {

    private fun detectionAt(centerX: Float, targetDiag: Float): VehicleDetection {
        val aspect = 1.4f
        val h = (targetDiag * sqrt(2f)) / hypot(aspect, 1f)
        val w = h * aspect
        return VehicleDetection(
            boundingBox = NormRect(
                left = (centerX - w * 0.5f).coerceIn(0f, 1f),
                top = (0.5f - h * 0.5f).coerceIn(0f, 1f),
                right = (centerX + w * 0.5f).coerceIn(0f, 1f),
                bottom = (0.5f + h * 0.5f).coerceIn(0f, 1f)
            ),
            confidence = 0.95f,
            label = "car"
        )
    }

    @Test
    fun scaleLadderMapsSixLogarithmicRungs() {
        assertEquals(-1, ScaleLadder.rungIndexForSize(0.05f))
        assertEquals(0, ScaleLadder.rungIndexForSize(0.065f))
        assertEquals(1, ScaleLadder.rungIndexForSize(0.11f))
        assertEquals(2, ScaleLadder.rungIndexForSize(0.17f))
        assertEquals(3, ScaleLadder.rungIndexForSize(0.28f))
        assertEquals(4, ScaleLadder.rungIndexForSize(0.45f))
        assertEquals(5, ScaleLadder.rungIndexForSize(0.70f))
    }

    @Test
    fun offCorridorVehicleIsMutedAndIgnored() {
        val tracker = CorridorClosureTracker(
            ClosureTrackerConfig(corridorHalfWidth = 0.16f, speedThresholdSec = 0.80f, emaAlpha = 1.0f)
        )
        // Vehicle at x = 0.82 is outside [0.34, 0.66]
        val s1 = tracker.processFrame(listOf(detectionAt(0.82f, 0.12f)), 0L)
        val s2 = tracker.processFrame(listOf(detectionAt(0.82f, 0.30f)), 200_000_000L)

        assertEquals(1, s2.tracks.size)
        assertFalse(s2.tracks[0].inCorridor)
        assertEquals(TrackBoxState.OFF_CORRIDOR, s2.tracks[0].boxState)
        assertFalse(s2.isAlarmActive)
        assertNull(s2.fastestRecentCrossingSec)
    }

    @Test
    fun fastAdjacentCrossingTriggersAlertWithRedBox() {
        val tracker = CorridorClosureTracker(
            ClosureTrackerConfig(
                corridorHalfWidth = 0.16f,
                speedThresholdSec = 0.60f,
                emaAlpha = 1.0f,
                minDebounceFrames = 1
            )
        )

        // Start in Rung 2 (0.11)
        tracker.processFrame(listOf(detectionAt(0.50f, 0.11f)), 0L)
        // Cross into Rung 3 (0.17) in 0.25s (< 0.60s threshold)
        val snap = tracker.processFrame(listOf(detectionAt(0.50f, 0.17f)), 250_000_000L)

        assertTrue(snap.isAlarmActive)
        assertNotNull(snap.newlyTriggeredAlert)
        assertTrue(snap.newlyTriggeredAlert!!.isImmediateDanger)
        assertEquals(TrackBoxState.ALARM, snap.tracks[0].boxState)
        assertEquals(0.25f, snap.fastestRecentCrossingSec!!, 0.01f)
    }

    @Test
    fun staleRungTimerResetsAfterThreeSecondsWithoutFalseTrigger() {
        val tracker = CorridorClosureTracker(
            ClosureTrackerConfig(
                corridorHalfWidth = 0.16f,
                speedThresholdSec = 0.50f,
                staleRungTimeoutNs = 3_000_000_000L,
                emaAlpha = 1.0f,
                minDebounceFrames = 1
            )
        )

        // Enter Rung 2 at t = 0 and remain continuously tracked on Rung 2 past 3.0s
        tracker.processFrame(listOf(detectionAt(0.50f, 0.12f)), 0L)
        tracker.processFrame(listOf(detectionAt(0.50f, 0.122f)), 1_000_000_000L)
        tracker.processFrame(listOf(detectionAt(0.50f, 0.125f)), 2_000_000_000L)
        tracker.processFrame(listOf(detectionAt(0.50f, 0.128f)), 2_600_000_000L)
        // Past 3.0s -> stale timer clears to null
        tracker.processFrame(listOf(detectionAt(0.50f, 0.13f)), 3_150_000_000L)
        // Cross slightly into Rung 3 0.1s later -> must NOT falsely alarm
        val snap = tracker.processFrame(listOf(detectionAt(0.50f, 0.17f)), 3_250_000_000L)

        assertFalse(snap.isAlarmActive)
        assertNull(snap.newlyTriggeredAlert)
    }

    @Test
    fun captureFastestPassRecordsFastestCrossing() {
        val tracker = CorridorClosureTracker(
            ClosureTrackerConfig(emaAlpha = 1.0f)
        )
        tracker.startCapturePass()
        tracker.processFrame(listOf(detectionAt(0.50f, 0.07f)), 0L)
        tracker.processFrame(listOf(detectionAt(0.50f, 0.11f)), 420_000_000L)
        val captured = tracker.stopCapturePass()

        assertNotNull(captured)
        assertEquals(0.42f, captured!!, 0.01f)
    }

    @Test
    fun leavingCorridorResetsActiveRungTimer() {
        val tracker = CorridorClosureTracker(
            ClosureTrackerConfig(corridorHalfWidth = 0.16f, speedThresholdSec = 0.60f, emaAlpha = 1.0f, minDebounceFrames = 1)
        )
        // Track enters Rung 2 inside corridor at t = 0
        tracker.processFrame(listOf(detectionAt(0.50f, 0.11f)), 0L)
        // Drifts outside corridor boundary (0.50 + 0.16 = 0.66) over two frames
        tracker.processFrame(listOf(detectionAt(0.61f, 0.12f)), 70_000_000L)
        val outSnap = tracker.processFrame(listOf(detectionAt(0.69f, 0.14f)), 150_000_000L)
        assertEquals(1, outSnap.tracks.size)
        assertFalse(outSnap.tracks[0].inCorridor)
        assertNull(outSnap.tracks[0].activeRungElapsedSec)

        // Drifts back inside corridor at Rung 3 -> must NOT trigger false crossing from before exit
        val reEnterSnap = tracker.processFrame(listOf(detectionAt(0.58f, 0.17f)), 250_000_000L)
        assertEquals(1, reEnterSnap.tracks.size)
        assertTrue(reEnterSnap.tracks[0].inCorridor)
        assertFalse(reEnterSnap.isAlarmActive)
        assertNull(reEnterSnap.newlyTriggeredAlert)
    }

    @Test
    fun shrinkingCarResetsTimerAndAlertCooldownSuppressesSpam() {
        val tracker = CorridorClosureTracker(
            ClosureTrackerConfig(
                corridorHalfWidth = 0.16f,
                speedThresholdSec = 0.70f,
                alertCooldownNs = 1_000_000_000L,
                emaAlpha = 1.0f,
                minDebounceFrames = 1
            )
        )
        // R2 -> R3 triggers first alert at t = 0.20s
        tracker.processFrame(listOf(detectionAt(0.50f, 0.11f)), 0L)
        val a1 = tracker.processFrame(listOf(detectionAt(0.50f, 0.17f)), 200_000_000L)
        assertNotNull(a1.newlyTriggeredAlert)

        // R3 -> R4 within cooldown (t = 0.45s < 1.20s) must be suppressed by cooldown
        val a2 = tracker.processFrame(listOf(detectionAt(0.50f, 0.27f)), 450_000_000L)
        assertNull(a2.newlyTriggeredAlert)

        // Shrink back to R2 at t = 0.60s -> timer cleared
        val shrunk = tracker.processFrame(listOf(detectionAt(0.50f, 0.11f)), 600_000_000L)
        assertNull(shrunk.tracks[0].activeRungElapsedSec)
    }

    @Test
    fun brakeLightActivationTriggersDoubleBeepIndependentlyOfRungCrossing() {
        val tracker = CorridorClosureTracker(
            ClosureTrackerConfig(corridorHalfWidth = 0.16f, speedThresholdSec = 0.40f, emaAlpha = 1.0f)
        )
        val dimCar = detectionAt(0.50f, 0.14f).copy(taillightIntensity = 0.25f)
        val brightBrakeCar = detectionAt(0.50f, 0.14f).copy(taillightIntensity = 0.85f)

        // Establish steady dim baseline
        tracker.processFrame(listOf(dimCar), 0L)
        tracker.processFrame(listOf(dimCar), 100_000_000L)
        // Two consecutive brake bloom frames without changing bounding box size/rung
        val b1 = tracker.processFrame(listOf(brightBrakeCar), 200_000_000L)
        assertNull(b1.newlyTriggeredBrakeAlert)
        val b2 = tracker.processFrame(listOf(brightBrakeCar), 260_000_000L)

        assertNotNull(b2.newlyTriggeredBrakeAlert)
        assertTrue(b2.isBrakeAlertActive)
        // Closure alarm must remain false since no rung was crossed
        assertFalse(b2.isAlarmActive)
        assertNull(b2.newlyTriggeredAlert)
    }

    @Test
    fun offCorridorBrakeLightsAreIgnored() {
        val tracker = CorridorClosureTracker(ClosureTrackerConfig(corridorHalfWidth = 0.16f))
        val adjDim = detectionAt(0.82f, 0.14f).copy(taillightIntensity = 0.24f)
        val adjBright = detectionAt(0.82f, 0.14f).copy(taillightIntensity = 0.90f)

        tracker.processFrame(listOf(adjDim), 0L)
        tracker.processFrame(listOf(adjBright), 100_000_000L)
        val snap = tracker.processFrame(listOf(adjBright), 180_000_000L)

        assertNull(snap.newlyTriggeredBrakeAlert)
        assertFalse(snap.isBrakeAlertActive)
    }
}
