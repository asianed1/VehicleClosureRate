import {
  isImminentProximity,
  labelForRungIndex,
  normalizedDiagonal,
  rungIndexForSize,
} from './scaleLadder';

export interface NormRect {
  left: number;
  top: number;
  right: number;
  bottom: number;
}

export interface VehicleDetection {
  boundingBox: NormRect;
  confidence: number;
  label: string;
  taillightIntensity?: number | null;
}

export type TrackBoxState = 'NORMAL' | 'BOUNDARY_CROSSING' | 'ALARM' | 'OFF_CORRIDOR';
export type AlertSeverity = 'CAUTION' | 'IMMINENT';

export interface TrackedVehicle {
  trackId: number;
  boundingBox: NormRect;
  confidence: number;
  label: string;
  smoothedDiagonal: number;
  rungIndex: number;
  rungLabel: string;
  inCorridor: boolean;
  boxState: TrackBoxState;
  lastCrossingTimeSec: number | null;
  activeRungElapsedSec: number | null;
}

export interface ClosureAlertEvent {
  trackId: number;
  fromRung: number;
  toRung: number;
  rungsBroken: number;
  crossingTimeSec: number;
  thresholdSec: number;
  severity: AlertSeverity;
  isImmediateDanger: boolean;
  timestampMs: number;
}

export interface BrakeLightEvent {
  trackId: number;
  intensityDelta: number;
  currentIntensity: number;
  isImminentProximity: boolean;
  rungLabel: string;
  timestampMs: number;
}

export interface ClosureTrackerConfig {
  corridorHalfWidth: number;
  speedThresholdSec: number;
  requiredFastCrossings: number;
  staleRungTimeoutMs: number;
  alertCooldownMs: number;
  brakeBeepCooldownMs: number;
  boundaryHighlightMs: number;
  alarmBannerHoldMs: number;
  brakeBannerHoldMs: number;
  trackExpirationMs: number;
  emaAlpha: number;
  minDebounceFrames: number;
}

export const DEFAULT_TRACKER_CONFIG: ClosureTrackerConfig = {
  corridorHalfWidth: 0.16,
  speedThresholdSec: 0.45,
  requiredFastCrossings: 2,
  staleRungTimeoutMs: 3000,
  alertCooldownMs: 900,
  brakeBeepCooldownMs: 2500,
  boundaryHighlightMs: 900,
  alarmBannerHoldMs: 1500,
  brakeBannerHoldMs: 1300,
  trackExpirationMs: 650,
  emaAlpha: 0.35,
  minDebounceFrames: 2,
};

export interface TrackerSnapshot {
  tracks: TrackedVehicle[];
  fastestRecentCrossingSec: number | null;
  activeCorridorRungIndex: number;
  activeCorridorRungLabel: string | null;
  activeCorridorBoxState: TrackBoxState | null;
  activeCorridorDiagonal: number | null;
  activeRungTimerSec: number | null;
  isAlarmActive: boolean;
  activeAlertEvent: ClosureAlertEvent | null;
  newlyTriggeredAlert: ClosureAlertEvent | null;
  isBrakeAlertActive: boolean;
  activeBrakeEvent: BrakeLightEvent | null;
  newlyTriggeredBrakeAlert: BrakeLightEvent | null;
  capturedFastestPassSec: number | null;
}

interface InternalTrack {
  id: number;
  box: NormRect;
  confidence: number;
  label: string;
  smoothedDiagonal: number;
  lastSeenMs: number;
  inCorridor: boolean;
  currentRungIndex: number;
  rungEntryMs: number | null;
  recentFastCrossCount: number;
  lastFastCrossMs: number;
  firstFastCrossRung: number;
  upwardExpansionFrames: number;
  previousSmoothedDiagonal: number;
  boundaryCrossedUntilMs: number;
  alertHighlightedUntilMs: number;
  lastCrossingTimeSec: number | null;
  baselineTaillightIntensity: number | null;
  brakeConfirmFrames: number;
  lastBrakeBeepMs: number;
}

function rectWidth(r: NormRect): number {
  return Math.max(0, r.right - r.left);
}

function rectHeight(r: NormRect): number {
  return Math.max(0, r.bottom - r.top);
}

function rectCenterX(r: NormRect): number {
  return (r.left + r.right) * 0.5;
}

function rectCenterY(r: NormRect): number {
  return (r.top + r.bottom) * 0.5;
}

function computeIoU(a: NormRect, b: NormRect): number {
  const left = Math.max(a.left, b.left);
  const top = Math.max(a.top, b.top);
  const right = Math.min(a.right, b.right);
  const bottom = Math.min(a.bottom, b.bottom);
  if (right <= left || bottom <= top) return 0;
  const intersection = (right - left) * (bottom - top);
  const union = rectWidth(a) * rectHeight(a) + rectWidth(b) * rectHeight(b) - intersection;
  return union > 0 ? intersection / union : 0;
}

function centerDistance(a: NormRect, b: NormRect): number {
  return Math.hypot(rectCenterX(a) - rectCenterX(b), rectCenterY(a) - rectCenterY(b));
}

export class CorridorClosureTracker {
  private config: ClosureTrackerConfig;
  private nextTrackId = 1;
  private internalTracks: InternalTrack[] = [];
  private fastestRecentCrossingSec: number | null = null;
  private lastGlobalAlertMs = -1;
  private alarmActiveUntilMs = -1;
  private activeAlertEvent: ClosureAlertEvent | null = null;
  private isCapturingPass = false;
  private capturedFastestPassSec: number | null = null;
  private brakeAlertActiveUntilMs = -1;
  private activeBrakeEvent: BrakeLightEvent | null = null;

  constructor(initialConfig: Partial<ClosureTrackerConfig> = {}) {
    this.config = { ...DEFAULT_TRACKER_CONFIG, ...initialConfig };
  }

  updateConfig(partial: Partial<ClosureTrackerConfig>): void {
    this.config = { ...this.config, ...partial };
  }

  startCapturePass(): void {
    this.isCapturingPass = true;
    this.capturedFastestPassSec = null;
  }

  stopCapturePass(): number | null {
    this.isCapturingPass = false;
    return this.capturedFastestPassSec;
  }

  reset(): void {
    this.internalTracks = [];
    this.nextTrackId = 1;
    this.fastestRecentCrossingSec = null;
    this.capturedFastestPassSec = null;
    this.activeAlertEvent = null;
    this.alarmActiveUntilMs = -1;
    this.lastGlobalAlertMs = -1;
    this.activeBrakeEvent = null;
    this.brakeAlertActiveUntilMs = -1;
  }

  processFrame(detections: VehicleDetection[], timestampMs: number): TrackerSnapshot {
    this.internalTracks = this.internalTracks.filter(
      (t) => timestampMs - t.lastSeenMs <= this.config.trackExpirationMs
    );

    const matchedDetections = new Array<boolean>(detections.length).fill(false);
    const matchedTracks = new Array<boolean>(this.internalTracks.length).fill(false);

    interface MatchCandidate {
      trackIdx: number;
      detIdx: number;
      score: number;
    }

    const candidates: MatchCandidate[] = [];
    for (let tIdx = 0; tIdx < this.internalTracks.length; tIdx++) {
      const track = this.internalTracks[tIdx];
      for (let dIdx = 0; dIdx < detections.length; dIdx++) {
        const det = detections[dIdx];
        const iou = computeIoU(track.box, det.boundingBox);
        const dist = centerDistance(track.box, det.boundingBox);
        const areaA = rectWidth(track.box) * rectHeight(track.box);
        const areaB = rectWidth(det.boundingBox) * rectHeight(det.boundingBox);
        const sizeRatio = Math.min(areaA, areaB) / Math.max(areaA, areaB, 1e-5);

        if (iou >= 0.15 || (dist <= 0.18 && sizeRatio >= 0.45)) {
          candidates.push({
            trackIdx: tIdx,
            detIdx: dIdx,
            score: iou * 2 + (1 - dist) + sizeRatio * 0.5,
          });
        }
      }
    }

    candidates.sort((a, b) => b.score - a.score);

    const pairs: Array<[number, number]> = [];
    for (const c of candidates) {
      if (!matchedTracks[c.trackIdx] && !matchedDetections[c.detIdx]) {
        matchedTracks[c.trackIdx] = true;
        matchedDetections[c.detIdx] = true;
        pairs.push([c.trackIdx, c.detIdx]);
      }
    }

    let newlyTriggeredAlert: ClosureAlertEvent | null = null;
    let newlyTriggeredBrakeAlert: BrakeLightEvent | null = null;

    for (const [tIdx, dIdx] of pairs) {
      const track = this.internalTracks[tIdx];
      const det = detections[dIdx];
      const rawDiag = normalizedDiagonal(rectWidth(det.boundingBox), rectHeight(det.boundingBox));
      const prevDiag = track.smoothedDiagonal;
      const smoothed = this.config.emaAlpha * rawDiag + (1 - this.config.emaAlpha) * prevDiag;

      track.box = { ...det.boundingBox };
      track.confidence = det.confidence;
      track.label = det.label;
      track.previousSmoothedDiagonal = prevDiag;
      track.smoothedDiagonal = smoothed;
      track.lastSeenMs = timestampMs;

      if (smoothed > prevDiag + 0.0012) {
        track.upwardExpansionFrames++;
      } else if (smoothed < prevDiag - 0.003) {
        track.upwardExpansionFrames = 0;
      }

      const alertFromTrack = this.evaluateCorridorAndRung(track, timestampMs);
      if (alertFromTrack) {
        newlyTriggeredAlert = alertFromTrack;
      }

      const brakeFromTrack = this.evaluateBrakeLightActivation(
        track,
        det.taillightIntensity ?? null,
        timestampMs
      );
      if (brakeFromTrack) {
        newlyTriggeredBrakeAlert = brakeFromTrack;
      }
    }

    for (let dIdx = 0; dIdx < detections.length; dIdx++) {
      if (!matchedDetections[dIdx]) {
        const det = detections[dIdx];
        const diag = normalizedDiagonal(rectWidth(det.boundingBox), rectHeight(det.boundingBox));
        const inside = Math.abs(rectCenterX(det.boundingBox) - 0.5) <= this.config.corridorHalfWidth;
        const rung = rungIndexForSize(diag);
        this.internalTracks.push({
          id: this.nextTrackId++,
          box: { ...det.boundingBox },
          confidence: det.confidence,
          label: det.label,
          smoothedDiagonal: diag,
          lastSeenMs: timestampMs,
          inCorridor: inside,
          currentRungIndex: inside ? rung : -1,
          rungEntryMs: inside && rung >= 0 ? timestampMs : null,
          recentFastCrossCount: 0,
          lastFastCrossMs: -1,
          firstFastCrossRung: -1,
          upwardExpansionFrames: 0,
          previousSmoothedDiagonal: diag,
          boundaryCrossedUntilMs: -1,
          alertHighlightedUntilMs: -1,
          lastCrossingTimeSec: null,
          baselineTaillightIntensity: inside ? det.taillightIntensity ?? null : null,
          brakeConfirmFrames: 0,
          lastBrakeBeepMs: -1,
        });
      }
    }

    const isAlarmActive = timestampMs <= this.alarmActiveUntilMs;
    if (!isAlarmActive) {
      this.activeAlertEvent = null;
    }

    const isBrakeAlertActive = timestampMs <= this.brakeAlertActiveUntilMs;
    if (!isBrakeAlertActive) {
      this.activeBrakeEvent = null;
    }

    let primaryTrack: InternalTrack | null = null;
    let primaryBoxState: TrackBoxState | null = null;
    const uiTracks: TrackedVehicle[] = this.internalTracks.map((t) => {
      let boxState: TrackBoxState = 'NORMAL';
      if (!t.inCorridor) {
        boxState = 'OFF_CORRIDOR';
      } else if (timestampMs <= t.alertHighlightedUntilMs) {
        boxState = 'ALARM';
      } else if (timestampMs <= t.boundaryCrossedUntilMs) {
        boxState = 'BOUNDARY_CROSSING';
      }

      if (t.inCorridor) {
        if (!primaryTrack || t.smoothedDiagonal > primaryTrack.smoothedDiagonal) {
          primaryTrack = t;
          primaryBoxState = boxState;
        }
      }

      const activeRungElapsedSec =
        t.inCorridor && t.rungEntryMs !== null
          ? Math.max(0, timestampMs - t.rungEntryMs) / 1000
          : null;

      return {
        trackId: t.id,
        boundingBox: { ...t.box },
        confidence: t.confidence,
        label: t.label,
        smoothedDiagonal: t.smoothedDiagonal,
        rungIndex: t.currentRungIndex,
        rungLabel: labelForRungIndex(t.currentRungIndex),
        inCorridor: t.inCorridor,
        boxState,
        lastCrossingTimeSec: t.lastCrossingTimeSec,
        activeRungElapsedSec,
      };
    });

    const primaryRef = primaryTrack as InternalTrack | null;

    return {
      tracks: uiTracks,
      fastestRecentCrossingSec: this.fastestRecentCrossingSec,
      activeCorridorRungIndex: primaryRef ? primaryRef.currentRungIndex : -1,
      activeCorridorRungLabel: primaryRef ? labelForRungIndex(primaryRef.currentRungIndex) : null,
      activeCorridorBoxState: primaryBoxState,
      activeCorridorDiagonal: primaryRef ? primaryRef.smoothedDiagonal : null,
      activeRungTimerSec:
        primaryRef && primaryRef.rungEntryMs !== null
          ? Math.max(0, timestampMs - primaryRef.rungEntryMs) / 1000
          : null,
      isAlarmActive,
      activeAlertEvent: this.activeAlertEvent,
      newlyTriggeredAlert,
      isBrakeAlertActive,
      activeBrakeEvent: this.activeBrakeEvent,
      newlyTriggeredBrakeAlert,
      capturedFastestPassSec: this.capturedFastestPassSec,
    };
  }

  private evaluateBrakeLightActivation(
    track: InternalTrack,
    rawIntensity: number | null,
    timestampMs: number
  ): BrakeLightEvent | null {
    if (!track.inCorridor || rawIntensity === null) {
      track.baselineTaillightIntensity = null;
      track.brakeConfirmFrames = 0;
      return null;
    }

    const baseline = track.baselineTaillightIntensity;
    if (baseline === null) {
      track.baselineTaillightIntensity = rawIntensity;
      track.brakeConfirmFrames = 0;
      return null;
    }

    const delta = rawIntensity - baseline;
    const isBrightSpike = rawIntensity >= 0.45 && (delta >= 0.16 || rawIntensity >= baseline * 1.38);

    if (isBrightSpike) {
      track.brakeConfirmFrames++;
      const cooldownElapsed =
        track.lastBrakeBeepMs < 0 ||
        timestampMs - track.lastBrakeBeepMs >= this.config.brakeBeepCooldownMs;
      if (track.brakeConfirmFrames >= 2 && cooldownElapsed) {
        const imminent = isImminentProximity(track.currentRungIndex);
        track.lastBrakeBeepMs = timestampMs;
        track.brakeConfirmFrames = 0;
        track.baselineTaillightIntensity = rawIntensity;
        track.boundaryCrossedUntilMs = timestampMs + this.config.boundaryHighlightMs;
        if (imminent) {
          track.alertHighlightedUntilMs = timestampMs + this.config.alarmBannerHoldMs;
        }
        this.brakeAlertActiveUntilMs = timestampMs + this.config.brakeBannerHoldMs;
        const event: BrakeLightEvent = {
          trackId: track.id,
          intensityDelta: delta,
          currentIntensity: rawIntensity,
          isImminentProximity: imminent,
          rungLabel: labelForRungIndex(track.currentRungIndex),
          timestampMs,
        };
        this.activeBrakeEvent = event;
        return event;
      }
    } else {
      track.brakeConfirmFrames = 0;
      track.baselineTaillightIntensity = 0.14 * rawIntensity + 0.86 * baseline;
    }
    return null;
  }

  private evaluateCorridorAndRung(
    track: InternalTrack,
    timestampMs: number
  ): ClosureAlertEvent | null {
    const centerX = rectCenterX(track.box);
    const nowInCorridor = Math.abs(centerX - 0.5) <= this.config.corridorHalfWidth;

    if (!nowInCorridor) {
      track.inCorridor = false;
      track.currentRungIndex = -1;
      track.rungEntryMs = null;
      track.recentFastCrossCount = 0;
      track.lastFastCrossMs = -1;
      track.firstFastCrossRung = -1;
      track.boundaryCrossedUntilMs = -1;
      track.alertHighlightedUntilMs = -1;
      return null;
    }

    const newRung = rungIndexForSize(track.smoothedDiagonal);

    if (!track.inCorridor) {
      track.inCorridor = true;
      track.currentRungIndex = newRung;
      track.rungEntryMs = newRung >= 0 ? timestampMs : null;
      track.recentFastCrossCount = 0;
      track.lastFastCrossMs = -1;
      track.firstFastCrossRung = -1;
      return null;
    }

    if (
      track.rungEntryMs !== null &&
      timestampMs - track.rungEntryMs > this.config.staleRungTimeoutMs
    ) {
      track.rungEntryMs = null;
      track.recentFastCrossCount = 0;
      track.lastFastCrossMs = -1;
      track.firstFastCrossRung = -1;
    }

    const fastWindowMs = Math.max(1200, this.config.speedThresholdSec * 2200);
    if (track.lastFastCrossMs >= 0 && timestampMs - track.lastFastCrossMs > fastWindowMs) {
      track.recentFastCrossCount = 0;
      track.lastFastCrossMs = -1;
      track.firstFastCrossRung = -1;
    }

    const prevRung = track.currentRungIndex;
    let triggeredAlert: ClosureAlertEvent | null = null;

    if (newRung > prevRung) {
      track.boundaryCrossedUntilMs = timestampMs + this.config.boundaryHighlightMs;

      if (prevRung >= 0 && track.rungEntryMs !== null) {
        const stepsCrossed = Math.max(1, newRung - prevRung);
        const rawElapsedSec = (timestampMs - track.rungEntryMs) / 1000;
        const perStepSec = rawElapsedSec / stepsCrossed;

        if (rawElapsedSec > 0 && rawElapsedSec <= this.config.staleRungTimeoutMs / 1000) {
          track.lastCrossingTimeSec = perStepSec;

          if (this.fastestRecentCrossingSec === null || perStepSec < this.fastestRecentCrossingSec) {
            this.fastestRecentCrossingSec = perStepSec;
          }

          if (this.isCapturingPass) {
            if (this.capturedFastestPassSec === null || perStepSec < this.capturedFastestPassSec) {
              this.capturedFastestPassSec = perStepSec;
            }
          }

          const persistenceMet =
            track.upwardExpansionFrames >= this.config.minDebounceFrames || stepsCrossed > 1;
          const cooldownElapsed =
            this.lastGlobalAlertMs < 0 ||
            timestampMs - this.lastGlobalAlertMs >= this.config.alertCooldownMs;

          if (perStepSec <= this.config.speedThresholdSec && persistenceMet) {
            if (track.recentFastCrossCount === 0) {
              track.firstFastCrossRung = prevRung + 1;
            }
            track.recentFastCrossCount += stepsCrossed;
            track.lastFastCrossMs = timestampMs;

            const requiredCount = Math.max(1, this.config.requiredFastCrossings);
            if (track.recentFastCrossCount >= requiredCount && cooldownElapsed) {
              const nearProximity = isImminentProximity(newRung);
              const severeSpeed = perStepSec <= this.config.speedThresholdSec * 0.55;
              const imminent = nearProximity || (severeSpeed && newRung >= 4);

              const severity: AlertSeverity = imminent ? 'IMMINENT' : 'CAUTION';
              const rungsBroken = track.recentFastCrossCount;
              const startRung =
                track.firstFastCrossRung > 0 ? track.firstFastCrossRung : prevRung + 1;

              this.lastGlobalAlertMs = timestampMs;
              this.alarmActiveUntilMs = timestampMs + this.config.alarmBannerHoldMs;
              track.alertHighlightedUntilMs = timestampMs + this.config.alarmBannerHoldMs;
              track.recentFastCrossCount = 0;
              track.lastFastCrossMs = -1;
              track.firstFastCrossRung = -1;

              const event: ClosureAlertEvent = {
                trackId: track.id,
                fromRung: startRung,
                toRung: newRung + 1,
                rungsBroken,
                crossingTimeSec: perStepSec,
                thresholdSec: this.config.speedThresholdSec,
                severity,
                isImmediateDanger: imminent,
                timestampMs,
              };
              this.activeAlertEvent = event;
              triggeredAlert = event;
            }
          } else if (perStepSec > this.config.speedThresholdSec) {
            track.recentFastCrossCount = 0;
            track.lastFastCrossMs = -1;
            track.firstFastCrossRung = -1;
          }
        }
      }

      track.currentRungIndex = newRung;
      track.rungEntryMs = timestampMs;
    } else if (newRung < prevRung) {
      track.currentRungIndex = newRung;
      track.rungEntryMs = null;
      track.recentFastCrossCount = 0;
      track.lastFastCrossMs = -1;
      track.firstFastCrossRung = -1;
    }

    return triggeredAlert;
  }
}
