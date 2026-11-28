package com.vehicleclosurerate.tracking

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

data class NormRect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float
) {
    fun width(): Float = (right - left).coerceAtLeast(0f)
    fun height(): Float = (bottom - top).coerceAtLeast(0f)
    fun centerX(): Float = (left + right) * 0.5f
    fun centerY(): Float = (top + bottom) * 0.5f
}

data class VehicleDetection(
    val boundingBox: NormRect, // Normalized [0f..1f] in upright frame coordinates
    val confidence: Float,
    val label: String,
    val taillightIntensity: Float? = null
)

enum class TrackBoxState {
    NORMAL,
    BOUNDARY_CROSSING,
    ALARM,
    OFF_CORRIDOR
}

enum class AlertSeverity {
    CAUTION,
    IMMINENT
}

data class TrackedVehicle(
    val trackId: Int,
    val boundingBox: NormRect,
    val confidence: Float,
    val label: String,
    val smoothedDiagonal: Float,
    val rungIndex: Int,
    val rungLabel: String,
    val inCorridor: Boolean,
    val boxState: TrackBoxState,
    val lastCrossingTimeSec: Float?,
    val activeRungElapsedSec: Float?
)

data class ClosureAlertEvent(
    val trackId: Int,
    val fromRung: Int,
    val toRung: Int,
    val rungsBroken: Int,
    val crossingTimeSec: Float,
    val thresholdSec: Float,
    val severity: AlertSeverity,
    val isImmediateDanger: Boolean,
    val timestampNs: Long
)

data class BrakeLightEvent(
    val trackId: Int,
    val intensityDelta: Float,
    val currentIntensity: Float,
    val isImminentProximity: Boolean,
    val rungLabel: String,
    val timestampNs: Long
)

data class ClosureTrackerConfig(
    val corridorHalfWidth: Float = 0.16f,
    val speedThresholdSec: Float = 0.45f,
    val requiredFastCrossings: Int = 2,
    val staleRungTimeoutNs: Long = 3_000_000_000L,
    val alertCooldownNs: Long = 900_000_000L,
    val brakeBeepCooldownNs: Long = 2_500_000_000L,
    val boundaryHighlightNs: Long = 900_000_000L,
    val alarmBannerHoldNs: Long = 1_500_000_000L,
    val brakeBannerHoldNs: Long = 1_300_000_000L,
    val trackExpirationNs: Long = 650_000_000L,
    val emaAlpha: Float = 0.35f,
    val minDebounceFrames: Int = 2
)

data class TrackerSnapshot(
    val tracks: List<TrackedVehicle>,
    val fastestRecentCrossingSec: Float?,
    val activeCorridorRungIndex: Int,
    val activeCorridorRungLabel: String?,
    val activeCorridorBoxState: TrackBoxState?,
    val activeRungTimerSec: Float?,
    val isAlarmActive: Boolean,
    val activeAlertEvent: ClosureAlertEvent?,
    val newlyTriggeredAlert: ClosureAlertEvent?,
    val isBrakeAlertActive: Boolean,
    val activeBrakeEvent: BrakeLightEvent?,
    val newlyTriggeredBrakeAlert: BrakeLightEvent?,
    val capturedFastestPassSec: Float?
)

/**
 * Maintains multi-frame vehicle track IDs using IoU + center-distance association,
 * filters to the configurable center corridor ("directly in front" rule),
 * tracks upward crossings across the 10-rung logarithmic scale ladder,
 * requires 2+ fast boundary crossings (or a multi-rung jump) before firing a closure alert,
 * and escalates severity from Caution (far) to Imminent (near/closest) for both
 * rapid closure and brake-light activation.
 */
class CorridorClosureTracker(
    initialConfig: ClosureTrackerConfig = ClosureTrackerConfig()
) {
    private var config: ClosureTrackerConfig = initialConfig
    private var nextTrackId = 1

    private val internalTracks = mutableListOf<InternalTrack>()
    private var fastestRecentCrossingSec: Float? = null
    private var lastGlobalAlertNs: Long = -1L
    private var alarmActiveUntilNs: Long = -1L
    private var activeAlertEvent: ClosureAlertEvent? = null

    private var isCapturingPass: Boolean = false
    private var capturedFastestPassSec: Float? = null
    private var brakeAlertActiveUntilNs: Long = -1L
    private var activeBrakeEvent: BrakeLightEvent? = null

    private data class InternalTrack(
        val id: Int,
        var box: NormRect,
        var confidence: Float,
        var label: String,
        var smoothedDiagonal: Float,
        var lastSeenNs: Long,
        var inCorridor: Boolean,
        var currentRungIndex: Int,
        var rungEntryNs: Long?,
        var recentFastCrossCount: Int,
        var lastFastCrossNs: Long,
        var firstFastCrossRung: Int,
        var upwardExpansionFrames: Int,
        var previousSmoothedDiagonal: Float,
        var boundaryCrossedUntilNs: Long,
        var alertHighlightedUntilNs: Long,
        var lastCrossingTimeSec: Float?,
        var baselineTaillightIntensity: Float?,
        var brakeConfirmFrames: Int,
        var lastBrakeBeepNs: Long
    )

    @Synchronized
    fun updateConfig(newConfig: ClosureTrackerConfig) {
        config = newConfig
    }

    @Synchronized
    fun startCapturePass() {
        isCapturingPass = true
        capturedFastestPassSec = null
    }

    @Synchronized
    fun stopCapturePass(): Float? {
        isCapturingPass = false
        return capturedFastestPassSec
    }

    @Synchronized
    fun resetStats() {
        internalTracks.clear()
        fastestRecentCrossingSec = null
        capturedFastestPassSec = null
        activeAlertEvent = null
        alarmActiveUntilNs = -1L
        lastGlobalAlertNs = -1L
        activeBrakeEvent = null
        brakeAlertActiveUntilNs = -1L
    }

    @Synchronized
    fun processFrame(
        detections: List<VehicleDetection>,
        timestampNs: Long
    ): TrackerSnapshot {
        // 1. Prune expired tracks
        internalTracks.removeAll { timestampNs - it.lastSeenNs > config.trackExpirationNs }

        // 2. Match detections to existing tracks (IoU + center distance)
        val matchedDetections = BooleanArray(detections.size)
        val matchedTracks = BooleanArray(internalTracks.size)

        data class MatchCandidate(val trackIdx: Int, val detIdx: Int, val score: Float)
        val candidates = mutableListOf<MatchCandidate>()

        for (tIdx in internalTracks.indices) {
            val track = internalTracks[tIdx]
            for (dIdx in detections.indices) {
                val det = detections[dIdx]
                val iou = computeIoU(track.box, det.boundingBox)
                val dist = centerDistance(track.box, det.boundingBox)
                val sizeRatio = min(
                    track.box.width() * track.box.height(),
                    det.boundingBox.width() * det.boundingBox.height()
                ) / max(
                    track.box.width() * track.box.height(),
                    det.boundingBox.width() * det.boundingBox.height()
                ).coerceAtLeast(1e-5f)

                if (iou >= 0.15f || (dist <= 0.18f && sizeRatio >= 0.45f)) {
                    val score = iou * 2.0f + (1f - dist) + sizeRatio * 0.5f
                    candidates.add(MatchCandidate(tIdx, dIdx, score))
                }
            }
        }

        candidates.sortByDescending { it.score }

        val pairs = mutableListOf<Pair<Int, Int>>()
        for (c in candidates) {
            if (!matchedTracks[c.trackIdx] && !matchedDetections[c.detIdx]) {
                matchedTracks[c.trackIdx] = true
                matchedDetections[c.detIdx] = true
                pairs.add(c.trackIdx to c.detIdx)
            }
        }

        var newlyTriggeredAlert: ClosureAlertEvent? = null
        var newlyTriggeredBrakeAlert: BrakeLightEvent? = null

        // 3. Update matched tracks
        for ((tIdx, dIdx) in pairs) {
            val track = internalTracks[tIdx]
            val det = detections[dIdx]
            val rawDiag = ScaleLadder.normalizedDiagonal(
                det.boundingBox.width(),
                det.boundingBox.height()
            )
            val prevDiag = track.smoothedDiagonal
            val smoothed = config.emaAlpha * rawDiag + (1f - config.emaAlpha) * prevDiag

            track.box = det.boundingBox.copy()
            track.confidence = det.confidence
            track.label = det.label
            track.previousSmoothedDiagonal = prevDiag
            track.smoothedDiagonal = smoothed
            track.lastSeenNs = timestampNs

            if (smoothed > prevDiag + 0.0012f) {
                track.upwardExpansionFrames++
            } else if (smoothed < prevDiag - 0.003f) {
                track.upwardExpansionFrames = 0
            }

            val alertFromTrack = evaluateCorridorAndRung(track, timestampNs)
            if (alertFromTrack != null) {
                newlyTriggeredAlert = alertFromTrack
            }

            val brakeFromTrack = evaluateBrakeLightActivation(track, det.taillightIntensity, timestampNs)
            if (brakeFromTrack != null) {
                newlyTriggeredBrakeAlert = brakeFromTrack
            }
        }

        // 4. Create new tracks for unmatched detections
        for (dIdx in detections.indices) {
            if (!matchedDetections[dIdx]) {
                val det = detections[dIdx]
                val diag = ScaleLadder.normalizedDiagonal(
                    det.boundingBox.width(),
                    det.boundingBox.height()
                )
                val centerX = det.boundingBox.centerX()
                val inside = abs(centerX - 0.5f) <= config.corridorHalfWidth
                val rung = ScaleLadder.rungIndexForSize(diag)
                internalTracks.add(
                    InternalTrack(
                        id = nextTrackId++,
                        box = det.boundingBox.copy(),
                        confidence = det.confidence,
                        label = det.label,
                        smoothedDiagonal = diag,
                        lastSeenNs = timestampNs,
                        inCorridor = inside,
                        currentRungIndex = if (inside) rung else -1,
                        rungEntryNs = if (inside && rung >= 0) timestampNs else null,
                        recentFastCrossCount = 0,
                        lastFastCrossNs = -1L,
                        firstFastCrossRung = -1,
                        upwardExpansionFrames = 0,
                        previousSmoothedDiagonal = diag,
                        boundaryCrossedUntilNs = -1L,
                        alertHighlightedUntilNs = -1L,
                        lastCrossingTimeSec = null,
                        baselineTaillightIntensity = if (inside) det.taillightIntensity else null,
                        brakeConfirmFrames = 0,
                        lastBrakeBeepNs = -1L
                    )
                )
            }
        }

        val alarmActive = timestampNs <= alarmActiveUntilNs
        if (!alarmActive) {
            activeAlertEvent = null
        }

        val brakeActive = timestampNs <= brakeAlertActiveUntilNs
        if (!brakeActive) {
            activeBrakeEvent = null
        }

        // 5. Build immutable UI snapshot
        var primaryInCorridorTrack: InternalTrack? = null
        var primaryTrackState: TrackBoxState? = null
        val uiTracks = internalTracks.map { t ->
            val state = when {
                !t.inCorridor -> TrackBoxState.OFF_CORRIDOR
                timestampNs <= t.alertHighlightedUntilNs -> TrackBoxState.ALARM
                timestampNs <= t.boundaryCrossedUntilNs -> TrackBoxState.BOUNDARY_CROSSING
                else -> TrackBoxState.NORMAL
            }

            if (t.inCorridor) {
                if (primaryInCorridorTrack == null ||
                    t.smoothedDiagonal > primaryInCorridorTrack!!.smoothedDiagonal
                ) {
                    primaryInCorridorTrack = t
                    primaryTrackState = state
                }
            }

            val elapsedSec = t.rungEntryNs?.let { entryNs ->
                ((timestampNs - entryNs).coerceAtLeast(0L) / 1_000_000_000.0).toFloat()
            }

            TrackedVehicle(
                trackId = t.id,
                boundingBox = t.box.copy(),
                confidence = t.confidence,
                label = t.label,
                smoothedDiagonal = t.smoothedDiagonal,
                rungIndex = t.currentRungIndex,
                rungLabel = ScaleLadder.labelForIndex(t.currentRungIndex),
                inCorridor = t.inCorridor,
                boxState = state,
                lastCrossingTimeSec = t.lastCrossingTimeSec,
                activeRungElapsedSec = if (t.inCorridor) elapsedSec else null
            )
        }

        val activeRungElapsed = primaryInCorridorTrack?.rungEntryNs?.let {
            ((timestampNs - it).coerceAtLeast(0L) / 1_000_000_000.0).toFloat()
        }

        return TrackerSnapshot(
            tracks = uiTracks,
            fastestRecentCrossingSec = fastestRecentCrossingSec,
            activeCorridorRungIndex = primaryInCorridorTrack?.currentRungIndex ?: -1,
            activeCorridorRungLabel = primaryInCorridorTrack?.let {
                ScaleLadder.labelForIndex(it.currentRungIndex)
            },
            activeCorridorBoxState = primaryTrackState,
            activeRungTimerSec = activeRungElapsed,
            isAlarmActive = alarmActive,
            activeAlertEvent = activeAlertEvent,
            newlyTriggeredAlert = newlyTriggeredAlert,
            isBrakeAlertActive = brakeActive,
            activeBrakeEvent = activeBrakeEvent,
            newlyTriggeredBrakeAlert = newlyTriggeredBrakeAlert,
            capturedFastestPassSec = capturedFastestPassSec
        )
    }

    private fun evaluateBrakeLightActivation(
        track: InternalTrack,
        rawIntensity: Float?,
        timestampNs: Long
    ): BrakeLightEvent? {
        if (!track.inCorridor || rawIntensity == null) {
            track.baselineTaillightIntensity = null
            track.brakeConfirmFrames = 0
            return null
        }

        val baseline = track.baselineTaillightIntensity
        if (baseline == null) {
            track.baselineTaillightIntensity = rawIntensity
            track.brakeConfirmFrames = 0
            return null
        }

        val delta = rawIntensity - baseline
        val isBrightSpike = rawIntensity >= 0.45f && (delta >= 0.16f || rawIntensity >= baseline * 1.38f)

        if (isBrightSpike) {
            track.brakeConfirmFrames++
            val cooldownElapsed = track.lastBrakeBeepNs < 0L ||
                (timestampNs - track.lastBrakeBeepNs) >= config.brakeBeepCooldownNs
            if (track.brakeConfirmFrames >= 2 && cooldownElapsed) {
                val imminent = ScaleLadder.isImminentProximity(track.currentRungIndex)
                track.lastBrakeBeepNs = timestampNs
                track.brakeConfirmFrames = 0
                track.baselineTaillightIntensity = rawIntensity
                track.boundaryCrossedUntilNs = timestampNs + config.boundaryHighlightNs
                if (imminent) {
                    track.alertHighlightedUntilNs = timestampNs + config.alarmBannerHoldNs
                }
                brakeAlertActiveUntilNs = timestampNs + config.brakeBannerHoldNs
                val event = BrakeLightEvent(
                    trackId = track.id,
                    intensityDelta = delta,
                    currentIntensity = rawIntensity,
                    isImminentProximity = imminent,
                    rungLabel = ScaleLadder.labelForIndex(track.currentRungIndex),
                    timestampNs = timestampNs
                )
                activeBrakeEvent = event
                return event
            }
        } else {
            track.brakeConfirmFrames = 0
            track.baselineTaillightIntensity = 0.14f * rawIntensity + 0.86f * baseline
        }
        return null
    }

    private fun evaluateCorridorAndRung(
        track: InternalTrack,
        timestampNs: Long
    ): ClosureAlertEvent? {
        val centerX = track.box.centerX()
        val nowInCorridor = abs(centerX - 0.5f) <= config.corridorHalfWidth

        // Reset active rung timers immediately if vehicle leaves center corridor
        if (!nowInCorridor) {
            track.inCorridor = false
            track.currentRungIndex = -1
            track.rungEntryNs = null
            track.recentFastCrossCount = 0
            track.lastFastCrossNs = -1L
            track.firstFastCrossRung = -1
            track.boundaryCrossedUntilNs = -1L
            track.alertHighlightedUntilNs = -1L
            return null
        }

        val newRung = ScaleLadder.rungIndexForSize(track.smoothedDiagonal)

        // Just entered center corridor
        if (!track.inCorridor) {
            track.inCorridor = true
            track.currentRungIndex = newRung
            track.rungEntryNs = if (newRung >= 0) timestampNs else null
            track.recentFastCrossCount = 0
            track.lastFastCrossNs = -1L
            track.firstFastCrossRung = -1
            return null
        }

        // Reset stale rung timer (> 3.0s lingering on same rung)
        val entryNs = track.rungEntryNs
        if (entryNs != null && (timestampNs - entryNs) > config.staleRungTimeoutNs) {
            track.rungEntryNs = null
            track.recentFastCrossCount = 0
            track.lastFastCrossNs = -1L
            track.firstFastCrossRung = -1
        }

        // Expire fast-crossing streak if gap between crossings exceeds sliding window
        val fastWindowNs = ((config.speedThresholdSec * 2.2f).coerceAtLeast(1.2f) * 1_000_000_000f).toLong()
        if (track.lastFastCrossNs >= 0L && (timestampNs - track.lastFastCrossNs) > fastWindowNs) {
            track.recentFastCrossCount = 0
            track.lastFastCrossNs = -1L
            track.firstFastCrossRung = -1
        }

        val prevRung = track.currentRungIndex
        var triggeredAlert: ClosureAlertEvent? = null

        if (newRung > prevRung) {
            // Upward crossing into new scale rung: highlight box red immediately as visual cue
            track.boundaryCrossedUntilNs = timestampNs + config.boundaryHighlightNs

            if (prevRung >= 0 && track.rungEntryNs != null) {
                val stepsCrossed = (newRung - prevRung).coerceAtLeast(1)
                val rawElapsedSec = ((timestampNs - track.rungEntryNs!!) / 1_000_000_000.0).toFloat()
                val perStepSec = rawElapsedSec / stepsCrossed

                if (rawElapsedSec > 0f && rawElapsedSec <= (config.staleRungTimeoutNs / 1_000_000_000f)) {
                    track.lastCrossingTimeSec = perStepSec

                    val currentFastest = fastestRecentCrossingSec
                    if (currentFastest == null || perStepSec < currentFastest) {
                        fastestRecentCrossingSec = perStepSec
                    }

                    if (isCapturingPass) {
                        val captured = capturedFastestPassSec
                        if (captured == null || perStepSec < captured) {
                            capturedFastestPassSec = perStepSec
                        }
                    }

                    val persistenceMet = track.upwardExpansionFrames >= config.minDebounceFrames || stepsCrossed > 1
                    val cooldownElapsed = lastGlobalAlertNs < 0L || (timestampNs - lastGlobalAlertNs) >= config.alertCooldownNs

                    if (perStepSec <= config.speedThresholdSec && persistenceMet) {
                        if (track.recentFastCrossCount == 0) {
                            track.firstFastCrossRung = prevRung + 1
                        }
                        track.recentFastCrossCount += stepsCrossed
                        track.lastFastCrossNs = timestampNs

                        val requiredCount = config.requiredFastCrossings.coerceAtLeast(1)
                        if (track.recentFastCrossCount >= requiredCount && cooldownElapsed) {
                            val nearProximity = ScaleLadder.isImminentProximity(newRung)
                            val severeSpeed = perStepSec <= (config.speedThresholdSec * 0.55f)
                            val imminent = nearProximity || (severeSpeed && newRung >= 4)

                            val severity = if (imminent) AlertSeverity.IMMINENT else AlertSeverity.CAUTION
                            val rungsBroken = track.recentFastCrossCount
                            val startRung = if (track.firstFastCrossRung > 0) track.firstFastCrossRung else prevRung + 1

                            lastGlobalAlertNs = timestampNs
                            alarmActiveUntilNs = timestampNs + config.alarmBannerHoldNs
                            track.alertHighlightedUntilNs = timestampNs + config.alarmBannerHoldNs
                            track.recentFastCrossCount = 0
                            track.lastFastCrossNs = -1L
                            track.firstFastCrossRung = -1

                            val event = ClosureAlertEvent(
                                trackId = track.id,
                                fromRung = startRung,
                                toRung = newRung + 1,
                                rungsBroken = rungsBroken,
                                crossingTimeSec = perStepSec,
                                thresholdSec = config.speedThresholdSec,
                                severity = severity,
                                isImmediateDanger = imminent,
                                timestampNs = timestampNs
                            )
                            activeAlertEvent = event
                            triggeredAlert = event
                        }
                    } else if (perStepSec > config.speedThresholdSec) {
                        // Slow crossing breaks the fast streak
                        track.recentFastCrossCount = 0
                        track.lastFastCrossNs = -1L
                        track.firstFastCrossRung = -1
                    }
                }
            }

            track.currentRungIndex = newRung
            track.rungEntryNs = timestampNs
        } else if (newRung < prevRung) {
            // Car shrank / pulled away: reset rung and fast-crossing timers
            track.currentRungIndex = newRung
            track.rungEntryNs = null
            track.recentFastCrossCount = 0
            track.lastFastCrossNs = -1L
            track.firstFastCrossRung = -1
        }

        return triggeredAlert
    }

    private fun computeIoU(a: NormRect, b: NormRect): Float {
        val left = max(a.left, b.left)
        val top = max(a.top, b.top)
        val right = min(a.right, b.right)
        val bottom = min(a.bottom, b.bottom)
        if (right <= left || bottom <= top) return 0f
        val intersection = (right - left) * (bottom - top)
        val union = (a.width() * a.height()) + (b.width() * b.height()) - intersection
        return if (union > 0f) intersection / union else 0f
    }

    private fun centerDistance(a: NormRect, b: NormRect): Float {
        return hypot(a.centerX() - b.centerX(), a.centerY() - b.centerY())
    }
}
