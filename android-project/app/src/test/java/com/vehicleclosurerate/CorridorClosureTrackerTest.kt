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

        // Enter Rung 2 at t = 0
        tracker.processFrame(listOf(detectionAt(0.50f, 0.12f)), 0L)
        // Linger on Rung 2 for 3.2s -> stale timer clears
        tracker.processFrame(listOf(detectionAt(0.50f, 0.13f)), 3_200_000_000L)
        // Cross slightly into Rung 3 0.1s later -> must NOT falsely alarm
        val snap = tracker.processFrame(listOf(detectionAt(0.50f, 0.17f)), 3_300_000_000L)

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
}
