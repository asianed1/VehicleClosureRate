package com.vehicleclosurerate

import com.vehicleclosurerate.tracking.AlertSeverity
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
    fun scaleLadderMapsTenLogarithmicRungsAndZones() {
        assertEquals(10, ScaleLadder.rungs.size)
        assertEquals(-1, ScaleLadder.rungIndexForSize(0.05f))
        assertEquals(0, ScaleLadder.rungIndexForSize(0.065f))
        assertEquals(1, ScaleLadder.rungIndexForSize(0.085f))
        assertEquals(2, ScaleLadder.rungIndexForSize(0.110f))
        assertEquals(3, ScaleLadder.rungIndexForSize(0.145f))
        assertEquals(4, ScaleLadder.rungIndexForSize(0.185f))
        assertEquals(5, ScaleLadder.rungIndexForSize(0.240f))
        assertEquals(6, ScaleLadder.rungIndexForSize(0.315f))
        assertEquals(7, ScaleLadder.rungIndexForSize(0.410f))
        assertEquals(8, ScaleLadder.rungIndexForSize(0.535f))
        assertEquals(9, ScaleLadder.rungIndexForSize(0.690f))

        // Far/medium (R1..R5 -> idx 0..4) are Caution; Near+ (R6..R10 -> idx 5..9) are Imminent
        assertFalse(ScaleLadder.isImminentProximity(0))
        assertFalse(ScaleLadder.isImminentProximity(4))
        assertTrue(ScaleLadder.isImminentProximity(5))
        assertTrue(ScaleLadder.isImminentProximity(9))
    }

    @Test
    fun offCorridorVehicleIsMutedAndIgnored() {
        val tracker = CorridorClosureTracker(
            ClosureTrackerConfig(corridorHalfWidth = 0.16f, speedThresholdSec = 0.80f, emaAlpha = 1.0f)
        )
        // Vehicle at x = 0.82 is outside [0.34, 0.66]; climbs cleanly across rungs
        tracker.processFrame(listOf(detectionAt(0.82f, 0.11f)), 0L)
        tracker.processFrame(listOf(detectionAt(0.82f, 0.15f)), 100_000_000L)
        val s2 = tracker.processFrame(listOf(detectionAt(0.82f, 0.21f)), 200_000_000L)

        assertEquals(1, s2.tracks.size)
        assertFalse(s2.tracks[0].inCorridor)
        assertEquals(TrackBoxState.OFF_CORRIDOR, s2.tracks[0].boxState)
        assertFalse(s2.isAlarmActive)
        assertNull(s2.fastestRecentCrossingSec)
    }

    @Test
    fun singleFastCrossingHighlightsRedWithoutAlarmAndSecondTriggersFarCaution() {
        val tracker = CorridorClosureTracker(
            ClosureTrackerConfig(
                corridorHalfWidth = 0.16f,
                speedThresholdSec = 0.60f,
                requiredFastCrossings = 2,
                emaAlpha = 1.0f,
                minDebounceFrames = 1
            )
        )

        // Start in R2 (0.085)
        tracker.processFrame(listOf(detectionAt(0.50f, 0.085f)), 0L)
        // 1st fast crossing into R3 (0.110) in 0.40s -> red visual cue only, no alarm yet
        val firstBreak = tracker.processFrame(listOf(detectionAt(0.50f, 0.110f)), 400_000_000L)
        assertFalse(firstBreak.isAlarmActive)
        assertNull(firstBreak.newlyTriggeredAlert)
        assertEquals(TrackBoxState.BOUNDARY_CROSSING, firstBreak.tracks[0].boxState)

        // 2nd fast crossing into R4 (0.145, still Far zone) in 0.40s -> triggers CAUTION alarm
        val secondBreak = tracker.processFrame(listOf(detectionAt(0.50f, 0.145f)), 800_000_000L)
        assertTrue(secondBreak.isAlarmActive)
        assertNotNull(secondBreak.newlyTriggeredAlert)
        assertEquals(AlertSeverity.CAUTION, secondBreak.newlyTriggeredAlert!!.severity)
        assertFalse(secondBreak.newlyTriggeredAlert!!.isImmediateDanger)
        assertEquals(2, secondBreak.newlyTriggeredAlert!!.rungsBroken)
        assertEquals(TrackBoxState.ALARM, secondBreak.tracks[0].boxState)
        assertEquals(0.40f, secondBreak.fastestRecentCrossingSec!!, 0.01f)
    }

    @Test
    fun twoFastCrossingsInNearZoneTriggerImminentDangerAlarm() {
        val tracker = CorridorClosureTracker(
            ClosureTrackerConfig(
                corridorHalfWidth = 0.16f,
                speedThresholdSec = 0.60f,
                requiredFastCrossings = 2,
                emaAlpha = 1.0f,
                minDebounceFrames = 1
            )
        )

        // Start in R6 Near (0.240) -> cross R7 (0.315) -> cross R8 Very Near (0.410)
        tracker.processFrame(listOf(detectionAt(0.50f, 0.240f)), 0L)
        val first = tracker.processFrame(listOf(detectionAt(0.50f, 0.315f)), 250_000_000L)
        assertNull(first.newlyTriggeredAlert)

        val second = tracker.processFrame(listOf(detectionAt(0.50f, 0.410f)), 500_000_000L)
        assertTrue(second.isAlarmActive)
        assertNotNull(second.newlyTriggeredAlert)
        assertEquals(AlertSeverity.IMMINENT, second.newlyTriggeredAlert!!.severity)
        assertTrue(second.newlyTriggeredAlert!!.isImmediateDanger)
        assertEquals(TrackBoxState.ALARM, second.tracks[0].boxState)
    }

    @Test
    fun staleRungTimerResetsAfterThreeSecondsWithoutFalseTrigger() {
        val tracker = CorridorClosureTracker(
            ClosureTrackerConfig(
                corridorHalfWidth = 0.16f,
                speedThresholdSec = 0.50f,
                requiredFastCrossings = 2,
                staleRungTimeoutNs = 3_000_000_000L,
                emaAlpha = 1.0f,
                minDebounceFrames = 1
            )
        )

        // Enter R3 (0.110) at t = 0 and linger past 3.0s
        tracker.processFrame(listOf(detectionAt(0.50f, 0.110f)), 0L)
        tracker.processFrame(listOf(detectionAt(0.50f, 0.115f)), 1_000_000_000L)
        tracker.processFrame(listOf(detectionAt(0.50f, 0.120f)), 2_000_000_000L)
        tracker.processFrame(listOf(detectionAt(0.50f, 0.128f)), 2_600_000_000L)
        // Past 3.0s -> stale timer clears to null
        tracker.processFrame(listOf(detectionAt(0.50f, 0.132f)), 3_150_000_000L)
        // Cross into R4 0.1s later -> must NOT falsely alarm
        val snap = tracker.processFrame(listOf(detectionAt(0.50f, 0.145f)), 3_250_000_000L)

        assertFalse(snap.isAlarmActive)
        assertNull(snap.newlyTriggeredAlert)
    }

    @Test
    fun captureFastestPassRecordsFastestCrossing() {
        val tracker = CorridorClosureTracker(
            ClosureTrackerConfig(emaAlpha = 1.0f)
        )
        tracker.startCapturePass()
        tracker.processFrame(listOf(detectionAt(0.50f, 0.065f)), 0L)
        tracker.processFrame(listOf(detectionAt(0.50f, 0.085f)), 420_000_000L)
        val captured = tracker.stopCapturePass()

        assertNotNull(captured)
        assertEquals(0.42f, captured!!, 0.01f)
    }

    @Test
    fun leavingCorridorResetsActiveRungAndCrossingStreak() {
        val tracker = CorridorClosureTracker(
            ClosureTrackerConfig(
                corridorHalfWidth = 0.16f,
                speedThresholdSec = 0.60f,
                requiredFastCrossings = 2,
                emaAlpha = 1.0f,
                minDebounceFrames = 1
            )
        )
        // Track enters R2 inside corridor and breaks 1 rung fast into R3 (streak = 1)
        tracker.processFrame(listOf(detectionAt(0.50f, 0.085f)), 0L)
        tracker.processFrame(listOf(detectionAt(0.50f, 0.110f)), 100_000_000L)

        // Drifts smoothly outside corridor boundary (0.50 + 0.16 = 0.66) over two frames
        tracker.processFrame(listOf(detectionAt(0.61f, 0.115f)), 160_000_000L)
        val outSnap = tracker.processFrame(listOf(detectionAt(0.69f, 0.120f)), 220_000_000L)
        assertEquals(1, outSnap.tracks.size)
        assertFalse(outSnap.tracks[0].inCorridor)
        assertNull(outSnap.tracks[0].activeRungElapsedSec)

        // Re-enters corridor at R4 quickly -> must NOT trigger alarm from prior exit streak
        val reEnterSnap = tracker.processFrame(listOf(detectionAt(0.58f, 0.145f)), 300_000_000L)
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
                requiredFastCrossings = 2,
                alertCooldownNs = 1_000_000_000L,
                emaAlpha = 1.0f,
                minDebounceFrames = 1
            )
        )
        // R6 -> R7 -> R8 triggers first alert at t = 0.40s
        tracker.processFrame(listOf(detectionAt(0.50f, 0.240f)), 0L)
        tracker.processFrame(listOf(detectionAt(0.50f, 0.315f)), 200_000_000L)
        val a1 = tracker.processFrame(listOf(detectionAt(0.50f, 0.410f)), 400_000_000L)
        assertNotNull(a1.newlyTriggeredAlert)

        // R8 -> R9 -> R10 within 1.0s cooldown must be suppressed
        tracker.processFrame(listOf(detectionAt(0.50f, 0.535f)), 550_000_000L)
        val a2 = tracker.processFrame(listOf(detectionAt(0.50f, 0.690f)), 700_000_000L)
        assertNull(a2.newlyTriggeredAlert)

        // Shrink back to R8 (0.500 -> IoU ~0.53 with 0.690 so track stays continuously associated) -> timer cleared
        val shrunk = tracker.processFrame(listOf(detectionAt(0.50f, 0.500f)), 850_000_000L)
        assertEquals(1, shrunk.tracks.size)
        assertNull(shrunk.tracks[0].activeRungElapsedSec)
    }

    @Test
    fun brakeLightEscalatesFromFarCautionToNearImminentIndependentlyOfClosure() {
        val tracker = CorridorClosureTracker(
            ClosureTrackerConfig(
                corridorHalfWidth = 0.16f,
                speedThresholdSec = 0.40f,
                brakeBeepCooldownNs = 500_000_000L,
                emaAlpha = 1.0f
            )
        )
        // Far zone (R4 Med-Far: diag = 0.145)
        val farDim = detectionAt(0.50f, 0.145f).copy(taillightIntensity = 0.25f)
        val farBright = detectionAt(0.50f, 0.145f).copy(taillightIntensity = 0.85f)

        tracker.processFrame(listOf(farDim), 0L)
        tracker.processFrame(listOf(farDim), 100_000_000L)
        val b1 = tracker.processFrame(listOf(farBright), 200_000_000L)
        assertNull(b1.newlyTriggeredBrakeAlert)
        val b2 = tracker.processFrame(listOf(farBright), 260_000_000L)

        assertNotNull(b2.newlyTriggeredBrakeAlert)
        assertTrue(b2.isBrakeAlertActive)
        assertFalse(b2.newlyTriggeredBrakeAlert!!.isImminentProximity)
        assertEquals("R4 Med-Far", b2.newlyTriggeredBrakeAlert!!.rungLabel)
        assertFalse(b2.isAlarmActive)
        assertNull(b2.newlyTriggeredAlert)

        // Move into Near zone (R7 Near+: diag = 0.340) slowly, wait past cooldown, brake again -> Imminent
        val nearDim = detectionAt(0.50f, 0.340f).copy(taillightIntensity = 0.25f)
        val nearBright = detectionAt(0.50f, 0.340f).copy(taillightIntensity = 0.90f)
        tracker.processFrame(listOf(nearDim), 1_500_000_000L)
        tracker.processFrame(listOf(nearDim), 2_200_000_000L)
        tracker.processFrame(listOf(nearBright), 2_300_000_000L)
        val nearBrake = tracker.processFrame(listOf(nearBright), 2_400_000_000L)

        assertNotNull(nearBrake.newlyTriggeredBrakeAlert)
        assertTrue(nearBrake.newlyTriggeredBrakeAlert!!.isImminentProximity)
        assertEquals("R7 Near+", nearBrake.newlyTriggeredBrakeAlert!!.rungLabel)
        assertEquals(TrackBoxState.ALARM, nearBrake.tracks[0].boxState)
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
