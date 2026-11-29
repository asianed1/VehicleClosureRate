import React, { useEffect, useRef, useState } from 'react';
import {
  AlertTriangle,
  Bell,
  Camera,
  Pause,
  Play,
  RotateCcw,
  Target,
  Volume2,
  VolumeX,
} from 'lucide-react';
import { webClosureAudio } from '../engine/audioAlert';
import {
  CorridorClosureTracker,
  TrackerSnapshot,
  VehicleDetection,
} from '../engine/closureTracker';
import { SCALE_RUNGS } from '../engine/scaleLadder';

type ScenarioId =
  | 'sudden-brake'
  | 'night-taillights'
  | 'steady-cruise'
  | 'lane-cutin'
  | 'manual-test'
  | 'live-camera';

interface SimCarState {
  id: string;
  centerX: number;
  diag: number;
  braking: boolean;
  taillightIntensity: number;
  color: string;
  label: string;
}

const SCENARIOS: Array<{ id: ScenarioId; label: string; description: string }> = [
  {
    id: 'sudden-brake',
    label: 'Sudden Brake (Day)',
    description: 'Daytime lead vehicle illuminates brake lights & CHMSL first (Caution · 2 Beeps), then decelerates into Near Imminent Danger.',
  },
  {
    id: 'night-taillights',
    label: 'Night Taillights',
    description: 'Tracks paired rear lights in darkness; brake-light bloom triggers two fast early beeps before rapid closure.',
  },
  {
    id: 'steady-cruise',
    label: 'Steady Cruise',
    description: 'Lead vehicle holds distance around R2–R3 so the 3.0s stale rung timer safely resets.',
  },
  {
    id: 'lane-cutin',
    label: 'Lane Cut-In',
    description: 'Adjacent vehicles pass outside the corridor (ignored), then a car merges in-lane.',
  },
  {
    id: 'manual-test',
    label: 'Manual Track',
    description: 'Drag on the canvas or scrub target proximity to calibrate Capture Fastest Pass.',
  },
  {
    id: 'live-camera',
    label: 'Live Camera',
    description: 'Streams device camera strictly in RAM (no storage) with draggable test target.',
  },
];

function buildRectFromDiag(centerX: number, centerY: number, diag: number, aspect = 1.42) {
  // diag = hypot(w, h) / sqrt(2) -> h = diag * sqrt(2) / sqrt(1 + aspect^2)
  const h = (diag * Math.SQRT2) / Math.hypot(aspect, 1);
  const w = h * aspect;
  return {
    left: Math.max(0.01, centerX - w * 0.5),
    top: Math.max(0.05, centerY - h * 0.5),
    right: Math.min(0.99, centerX + w * 0.5),
    bottom: Math.min(0.98, centerY + h * 0.5),
  };
}

export const HudSimulator: React.FC = () => {
  const canvasRef = useRef<HTMLCanvasElement | null>(null);
  const videoRef = useRef<HTMLVideoElement | null>(null);
  const trackerRef = useRef<CorridorClosureTracker>(new CorridorClosureTracker());
  const streamRef = useRef<MediaStream | null>(null);

  const [scenario, setScenario] = useState<ScenarioId>('sudden-brake');
  const [isPaused, setIsPaused] = useState(false);
  const [isMuted, setIsMuted] = useState(false);
  const [speedThresholdSec, setSpeedThresholdSec] = useState(0.55);
  const [corridorHalfWidth, setCorridorHalfWidth] = useState(0.16);
  const [isCapturingPass, setIsCapturingPass] = useState(false);
  const [capturedBaselineSec, setCapturedBaselineSec] = useState<number | null>(null);
  const [testAlarmActive, setTestAlarmActive] = useState(false);
  const [cameraError, setCameraError] = useState<string | null>(null);

  // Manual target controls for 'manual-test' & 'live-camera'
  const manualTargetRef = useRef({ centerX: 0.5, diag: 0.14 });
  const [manualDiagUi, setManualDiagUi] = useState(0.14);
  const isDraggingRef = useRef(false);

  const [snapshot, setSnapshot] = useState<TrackerSnapshot>({
    tracks: [],
    fastestRecentCrossingSec: null,
    activeCorridorRungIndex: -1,
    activeCorridorRungLabel: null,
    activeCorridorBoxState: null,
    activeCorridorDiagonal: null,
    activeRungTimerSec: null,
    isAlarmActive: false,
    activeAlertEvent: null,
    newlyTriggeredAlert: null,
    isBrakeAlertActive: false,
    activeBrakeEvent: null,
    newlyTriggeredBrakeAlert: null,
    capturedFastestPassSec: null,
  });

  // Sync tracker configuration
  useEffect(() => {
    trackerRef.current.updateConfig({
      corridorHalfWidth,
      speedThresholdSec,
    });
  }, [corridorHalfWidth, speedThresholdSec]);

  useEffect(() => {
    webClosureAudio.isMuted = isMuted;
  }, [isMuted]);

  // Manage optional live camera stream in RAM only (zero storage)
  useEffect(() => {
    let active = true;
    const stopStream = () => {
      if (streamRef.current) {
        for (const track of streamRef.current.getTracks()) {
          track.stop();
        }
        streamRef.current = null;
      }
      if (videoRef.current) {
        videoRef.current.srcObject = null;
      }
    };

    if (scenario !== 'live-camera') {
      stopStream();
      setCameraError(null);
      return;
    }

    if (!navigator.mediaDevices?.getUserMedia) {
      setCameraError('Browser camera API unavailable in this environment.');
      return;
    }

    navigator.mediaDevices
      .getUserMedia({
        video: { facingMode: 'environment', width: { ideal: 1280 }, height: { ideal: 720 } },
        audio: false,
      })
      .then((mediaStream) => {
        if (!active) {
          mediaStream.getTracks().forEach((t) => t.stop());
          return;
        }
        streamRef.current = mediaStream;
        setCameraError(null);
        if (videoRef.current) {
          videoRef.current.srcObject = mediaStream;
          void videoRef.current.play();
        }
      })
      .catch((err: unknown) => {
        if (!active) return;
        const msg = err instanceof Error ? err.message : 'Camera permission denied';
        setCameraError(msg);
      });

    return () => {
      active = false;
      stopStream();
    };
  }, [scenario]);

  // Refs synced for lock-free 60fps RAF loop
  const isPausedRef = useRef(isPaused);
  const corridorHalfWidthRef = useRef(corridorHalfWidth);
  const testAlarmActiveRef = useRef(testAlarmActive);
  const scenarioClockMsRef = useRef(0);
  const latestSnapshotRef = useRef<TrackerSnapshot>(snapshot);

  useEffect(() => {
    isPausedRef.current = isPaused;
  }, [isPaused]);

  useEffect(() => {
    corridorHalfWidthRef.current = corridorHalfWidth;
  }, [corridorHalfWidth]);

  useEffect(() => {
    testAlarmActiveRef.current = testAlarmActive;
  }, [testAlarmActive]);

  // Reset tracker and scenario clock when scenario changes
  useEffect(() => {
    trackerRef.current.reset();
    scenarioClockMsRef.current = 0;
    manualTargetRef.current = { centerX: 0.5, diag: 0.14 };
    setManualDiagUi(0.14);
    const emptySnap: TrackerSnapshot = {
      tracks: [],
      fastestRecentCrossingSec: null,
      activeCorridorRungIndex: -1,
      activeCorridorRungLabel: null,
      activeCorridorBoxState: null,
      activeCorridorDiagonal: null,
      activeRungTimerSec: null,
      isAlarmActive: false,
      activeAlertEvent: null,
      newlyTriggeredAlert: null,
      isBrakeAlertActive: false,
      activeBrakeEvent: null,
      newlyTriggeredBrakeAlert: null,
      capturedFastestPassSec: null,
    };
    latestSnapshotRef.current = emptySnap;
    setSnapshot(emptySnap);
  }, [scenario]);

  // Main 60fps simulation & Canvas HUD render loop
  useEffect(() => {
    let rafId = 0;
    let lastFrameTime = performance.now();
    let lastUiCommitTime = 0;

    const renderFrame = (now: number) => {
      const dtMs = Math.min(50, now - lastFrameTime);
      lastFrameTime = now;

      if (!isPausedRef.current) {
        scenarioClockMsRef.current += dtMs;
      }

      const canvas = canvasRef.current;
      if (canvas) {
        const dpr = window.devicePixelRatio || 1;
        const rect = canvas.getBoundingClientRect();
        const targetW = Math.max(1, Math.round(rect.width * dpr));
        const targetH = Math.max(1, Math.round(rect.height * dpr));
        if (canvas.width !== targetW || canvas.height !== targetH) {
          canvas.width = targetW;
          canvas.height = targetH;
        }

        const ctx = canvas.getContext('2d');
        if (ctx) {
          ctx.save();
          ctx.scale(dpr, dpr);
          const w = rect.width;
          const h = rect.height;

          // 1. Compute simulated vehicle positions for active scenario
          const simCars: SimCarState[] = [];
          const tSec = scenarioClockMsRef.current / 1000;

          if (scenario === 'sudden-brake') {
            const cycle = tSec % 6.8;
            let leadDiag = 0.085;
            let braking = false;
            if (cycle < 1.6) {
              leadDiag = 0.085 + (cycle / 1.6) * 0.025;
            } else if (cycle < 4.5) {
              const p = (cycle - 1.6) / 2.9;
              leadDiag = 0.11 + 0.55 * Math.pow(p, 1.85);
              braking = true;
            } else {
              const fade = (cycle - 4.5) / 2.3;
              leadDiag = 0.66 - fade * 0.575;
            }
            simCars.push({
              id: 'lead',
              centerX: 0.5 + Math.sin(tSec * 1.1) * 0.012,
              diag: leadDiag,
              braking,
              taillightIntensity: braking ? 0.88 : 0.28,
              color: '#CBD5E1',
              label: 'car',
            });
            const adjProgress = (tSec * 0.35) % 1;
            simCars.push({
              id: 'adj',
              centerX: 0.81,
              diag: 0.07 + adjProgress * 0.24,
              braking: false,
              taillightIntensity: 0.26,
              color: '#64748B',
              label: 'car',
            });
          } else if (scenario === 'night-taillights') {
            // 8.2s night cycle:
            // 0..2.0s: dim steady taillights at R2 (no alarm)
            // 2.0..3.1s: driver taps brakes -> instant bright bloom BEFORE rapid closure -> 2 fast beeps!
            // 3.1..5.8s: car decelerates rapidly across R2 -> R3 -> R4 -> R5 -> full collision alarm!
            // 5.8..8.2s: car pulls away & resets
            const cycle = tSec % 8.2;
            let diag = 0.12;
            let braking = false;
            if (cycle < 2.0) {
              diag = 0.12 + (cycle / 2.0) * 0.01;
              braking = false;
            } else if (cycle < 3.1) {
              diag = 0.13 + ((cycle - 2.0) / 1.1) * 0.02;
              braking = true;
            } else if (cycle < 5.8) {
              const p = (cycle - 3.1) / 2.7;
              diag = 0.15 + Math.pow(p, 1.75) * 0.50;
              braking = true;
            } else {
              const p = (cycle - 5.8) / 2.4;
              diag = 0.65 - p * 0.53;
              braking = false;
            }
            simCars.push({
              id: 'night-lead',
              centerX: 0.5 + Math.sin(tSec * 0.8) * 0.01,
              diag,
              braking,
              taillightIntensity: braking ? 0.91 : 0.24,
              color: '#111622',
              label: 'taillights',
            });
            simCars.push({
              id: 'night-adj',
              centerX: 0.19,
              diag: 0.11 + ((tSec * 0.28) % 1) * 0.28,
              braking: true,
              taillightIntensity: 0.85,
              color: '#0F141E',
              label: 'taillights',
            });
          } else if (scenario === 'steady-cruise') {
            const diag = 0.13 + Math.sin(tSec * 0.75) * 0.024;
            simCars.push({
              id: 'cruise',
              centerX: 0.5 + Math.sin(tSec * 0.5) * 0.02,
              diag,
              braking: false,
              taillightIntensity: 0.25,
              color: '#94A3B8',
              label: 'car',
            });
            simCars.push({
              id: 'left-pass',
              centerX: 0.2,
              diag: 0.09 + ((tSec * 0.45) % 1) * 0.36,
              braking: false,
              taillightIntensity: 0.25,
              color: '#475569',
              label: 'truck',
            });
          } else if (scenario === 'lane-cutin') {
            const cycle = tSec % 7.5;
            let cx = 0.74;
            let diag = 0.12;
            let braking = false;
            if (cycle < 2.2) {
              cx = 0.74;
              diag = 0.11 + (cycle / 2.2) * 0.14;
            } else if (cycle < 3.4) {
              const p = (cycle - 2.2) / 1.2;
              cx = 0.74 - p * 0.23;
              diag = 0.25 + p * 0.05;
            } else if (cycle < 5.4) {
              const p = (cycle - 3.4) / 2.0;
              cx = 0.51;
              diag = 0.30 + Math.pow(p, 1.5) * 0.36;
              braking = true;
            } else {
              const p = (cycle - 5.4) / 2.1;
              cx = 0.51;
              diag = 0.66 - p * 0.54;
            }
            simCars.push({
              id: 'cutin',
              centerX: cx,
              diag,
              braking,
              taillightIntensity: braking ? 0.88 : 0.26,
              color: '#E2E8F0',
              label: 'car',
            });
            simCars.push({
              id: 'far-left',
              centerX: 0.18,
              diag: 0.16,
              braking: false,
              taillightIntensity: 0.25,
              color: '#475569',
              label: 'car',
            });
          } else {
            const isClose = manualTargetRef.current.diag > 0.35;
            simCars.push({
              id: 'manual',
              centerX: manualTargetRef.current.centerX,
              diag: manualTargetRef.current.diag,
              braking: isClose,
              taillightIntensity: isClose ? 0.85 : 0.28,
              color: '#E2E8F0',
              label: 'car',
            });
          }

          // 2. Render background (live video feed or perspective highway canvas)
          if (scenario === 'live-camera' && videoRef.current && videoRef.current.readyState >= 2) {
            const vid = videoRef.current;
            const scale = Math.max(w / vid.videoWidth, h / vid.videoHeight);
            const drawW = vid.videoWidth * scale;
            const drawH = vid.videoHeight * scale;
            const dx = (w - drawW) * 0.5;
            const dy = (h - drawH) * 0.5;
            ctx.drawImage(vid, dx, dy, drawW, drawH);
            ctx.fillStyle = 'rgba(8, 11, 16, 0.22)';
            ctx.fillRect(0, 0, w, h);
          } else {
            drawSyntheticHighway(ctx, w, h, tSec, simCars, scenario === 'night-taillights');
          }

          // 3. Process detections through the CorridorClosureTracker
          if (!isPausedRef.current) {
            const detections: VehicleDetection[] = simCars.map((c) => {
              const centerY = 0.52 + (c.diag - 0.08) * 0.18;
              return {
                boundingBox: buildRectFromDiag(c.centerX, centerY, c.diag),
                confidence: 0.94,
                label: c.label,
                taillightIntensity: c.taillightIntensity,
              };
            });

            const nextSnap = trackerRef.current.processFrame(detections, now);
            const prevAlarmActive = latestSnapshotRef.current.isAlarmActive;
            const prevBrakeActive = latestSnapshotRef.current.isBrakeAlertActive;
            latestSnapshotRef.current = nextSnap;
            if (nextSnap.newlyTriggeredAlert) {
              webClosureAudio.triggerAlarm(false, nextSnap.newlyTriggeredAlert.isImmediateDanger);
            } else if (nextSnap.newlyTriggeredBrakeAlert) {
              if (nextSnap.newlyTriggeredBrakeAlert.isImminentProximity) {
                webClosureAudio.triggerAlarm(false, true);
              } else {
                webClosureAudio.triggerBrakeBeep();
              }
            }

            // Update React HUD readouts at ~20Hz or immediately on alert/rung change
            if (
              now - lastUiCommitTime >= 50 ||
              nextSnap.newlyTriggeredAlert !== null ||
              nextSnap.newlyTriggeredBrakeAlert !== null ||
              nextSnap.isAlarmActive !== prevAlarmActive ||
              nextSnap.isBrakeAlertActive !== prevBrakeActive
            ) {
              lastUiCommitTime = now;
              if (nextSnap.capturedFastestPassSec !== null) {
                setCapturedBaselineSec(nextSnap.capturedFastestPassSec);
              }
              setSnapshot(nextSnap);
            }
          }

          // 4. Draw HUD overlay (Corridor guides + 10-rung concentric ladder + thick bounding boxes)
          const activeSnap = latestSnapshotRef.current;
          drawHudOverlay(
            ctx,
            w,
            h,
            corridorHalfWidthRef.current,
            activeSnap.tracks,
            activeSnap.activeCorridorRungIndex,
            activeSnap.activeCorridorBoxState,
            activeSnap.isAlarmActive ||
              (activeSnap.isBrakeAlertActive &&
                (activeSnap.activeBrakeEvent?.isImminentProximity ?? false)) ||
              testAlarmActiveRef.current
          );

          ctx.restore();
        }
      }

      rafId = requestAnimationFrame(renderFrame);
    };

    rafId = requestAnimationFrame(renderFrame);
    return () => cancelAnimationFrame(rafId);
  }, [scenario]);

  const handleCanvasPointer = (e: React.PointerEvent<HTMLCanvasElement>) => {
    if (scenario !== 'manual-test' && scenario !== 'live-camera') return;
    const rect = e.currentTarget.getBoundingClientRect();
    const normX = Math.min(0.9, Math.max(0.1, (e.clientX - rect.left) / rect.width));
    const normY = Math.min(0.95, Math.max(0.25, (e.clientY - rect.top) / rect.height));
    // Vertical position maps smoothly to scale diagonal (lower = closer)
    const mappedDiag = Number((0.055 + ((normY - 0.25) / 0.7) * 0.66).toFixed(3));
    manualTargetRef.current = { centerX: normX, diag: mappedDiag };
    setManualDiagUi(mappedDiag);
  };

  const toggleCapturePass = () => {
    if (!isCapturingPass) {
      trackerRef.current.startCapturePass();
      setCapturedBaselineSec(null);
      setIsCapturingPass(true);
    } else {
      const captured = trackerRef.current.stopCapturePass();
      setIsCapturingPass(false);
      if (captured !== null) {
        setCapturedBaselineSec(captured);
        setSpeedThresholdSec(Number(Math.min(1.5, Math.max(0.1, captured + 0.08)).toFixed(2)));
      }
    }
  };

  const triggerTestAlarm = () => {
    webClosureAudio.triggerAlarm(true, true);
    setTestAlarmActive(true);
    window.setTimeout(() => setTestAlarmActive(false), 1100);
  };

  const isImminentBrakeActive =
    snapshot.isBrakeAlertActive && (snapshot.activeBrakeEvent?.isImminentProximity ?? false);
  const isAlarmShowing = snapshot.isAlarmActive || isImminentBrakeActive || testAlarmActive;
  const isCautionOnly =
    !testAlarmActive &&
    !isImminentBrakeActive &&
    snapshot.activeAlertEvent?.severity === 'CAUTION';
  const activeScenarioMeta = SCENARIOS.find((s) => s.id === scenario);

  return (
    <section id="simulator" className="mx-auto max-w-7xl px-4 py-6 sm:px-6 lg:px-8">
      {/* Hidden RAM-only video element for optional Live Camera mode */}
      <video ref={videoRef} playsInline muted className="hidden" />

      {/* Scenario Bar */}
      <div className="mb-5 flex flex-col gap-3 border-b border-slate-800/80 pb-4 lg:flex-row lg:items-center lg:justify-between">
        <div>
          <h1 className="text-xl font-semibold tracking-tight text-slate-50 sm:text-2xl">
            Live Forward-Corridor Closure HUD
          </h1>
          <p className="mt-1 text-sm text-slate-400">
            {activeScenarioMeta?.description}
          </p>
        </div>

        <div className="flex flex-wrap items-center gap-1.5 rounded-lg border border-slate-800 bg-[#0F141D] p-1">
          {SCENARIOS.map((item) => {
            const active = item.id === scenario;
            return (
              <button
                key={item.id}
                type="button"
                onClick={() => setScenario(item.id)}
                className={`min-h-[38px] rounded-md px-3 py-1.5 text-xs font-medium whitespace-nowrap shrink-0 transition-colors cursor-pointer ${
                  active
                    ? 'bg-emerald-500/15 text-emerald-300 border border-emerald-500/40'
                    : 'text-slate-400 hover:text-slate-200 border border-transparent'
                }`}
              >
                {item.label}
              </button>
            );
          })}
        </div>
      </div>

      {/* Asymmetric Split Console: Main HUD Viewport (Left/Center) + Calibration Panel (Right) */}
      <div className="grid grid-cols-1 gap-6 lg:grid-cols-12 lg:items-stretch">
        {/* Main CameraX HUD Canvas Stage (16:9 Horizontal Orientation) */}
        <div className="lg:col-span-8 flex flex-col">
          <div className="relative aspect-[16/9] w-full overflow-hidden rounded-xl border border-slate-800 bg-[#05080D]">
            <canvas
              ref={canvasRef}
              onPointerDown={(e) => {
                isDraggingRef.current = true;
                handleCanvasPointer(e);
              }}
              onPointerMove={(e) => {
                if (isDraggingRef.current) handleCanvasPointer(e);
              }}
              onPointerUp={() => {
                isDraggingRef.current = false;
              }}
              onPointerLeave={() => {
                isDraggingRef.current = false;
              }}
              className={`h-full w-full block ${
                scenario === 'manual-test' || scenario === 'live-camera'
                  ? 'cursor-crosshair'
                  : 'cursor-default'
              }`}
            />

            {/* Flashing Perimeter Border during active alarm */}
            {isAlarmShowing && (
              <div
                className={`animate-alarm-border pointer-events-none absolute inset-0 rounded-xl border-[12px] ${
                  isCautionOnly ? 'border-amber-400' : 'border-red-500'
                }`}
              />
            )}

            {/* Top HUD Telemetry Ribbon */}
            <div className="pointer-events-none absolute top-3 left-3 right-3 flex flex-wrap items-start justify-between gap-2">
              <div className="pointer-events-auto flex items-center gap-4 rounded-lg border border-slate-700/70 bg-slate-950/85 px-3.5 py-2 backdrop-blur-sm">
                <div>
                  <div className="text-[11px] font-medium text-slate-400">Fastest Crossing</div>
                  <div className="font-mono text-base font-semibold tabular-nums text-slate-100">
                    {snapshot.fastestRecentCrossingSec !== null
                      ? `${snapshot.fastestRecentCrossingSec.toFixed(2)} s`
                      : '--'}
                  </div>
                </div>
                <div className="h-7 w-px bg-slate-800" />
                <div>
                  <div className="text-[11px] font-medium text-slate-400">Active In-Lane Rung</div>
                  <div className="font-mono text-base font-semibold tabular-nums text-emerald-400">
                    {snapshot.activeCorridorRungLabel ?? 'No Lead Target'}
                  </div>
                </div>
                <div className="hidden sm:block h-7 w-px bg-slate-800" />
                <div className="hidden sm:block">
                  <div className="text-[11px] font-medium text-slate-400">Rung Timer (3.0s Reset)</div>
                  <div className="font-mono text-base font-semibold tabular-nums text-slate-200">
                    {snapshot.activeRungTimerSec !== null
                      ? `${snapshot.activeRungTimerSec.toFixed(2)} s`
                      : '0.00 s'}
                  </div>
                </div>
              </div>

              <div className="pointer-events-auto flex items-center gap-2">
                <button
                  type="button"
                  onClick={() => setIsPaused((p) => !p)}
                  aria-label={isPaused ? 'Resume monitoring' : 'Pause monitoring'}
                  className="flex min-h-[40px] items-center gap-1.5 rounded-lg border border-slate-700/80 bg-slate-950/85 px-3 py-2 text-xs font-medium text-slate-200 hover:border-slate-500 whitespace-nowrap shrink-0 cursor-pointer"
                >
                  {isPaused ? <Play className="h-3.5 w-3.5 text-emerald-400" /> : <Pause className="h-3.5 w-3.5" />}
                  <span>{isPaused ? 'Resume' : 'Pause'}</span>
                </button>
                <button
                  type="button"
                  onClick={() => setIsMuted((m) => !m)}
                  aria-label={isMuted ? 'Unmute alarm audio' : 'Mute alarm audio'}
                  className={`flex min-h-[40px] items-center gap-1.5 rounded-lg border px-3 py-2 text-xs font-medium whitespace-nowrap shrink-0 cursor-pointer ${
                    isMuted
                      ? 'border-amber-500/50 bg-amber-950/70 text-amber-200'
                      : 'border-slate-700/80 bg-slate-950/85 text-slate-200 hover:border-slate-500'
                  }`}
                >
                  {isMuted ? <VolumeX className="h-3.5 w-3.5" /> : <Volume2 className="h-3.5 w-3.5" />}
                  <span>{isMuted ? 'Muted' : 'Audio On'}</span>
                </button>
                <button
                  type="button"
                  onClick={() => {
                    trackerRef.current.reset();
                    setCapturedBaselineSec(null);
                  }}
                  aria-label="Reset tracker telemetry"
                  className="flex min-h-[40px] items-center gap-1.5 rounded-lg border border-slate-700/80 bg-slate-950/85 px-3 py-2 text-xs font-medium text-slate-300 hover:border-slate-500 whitespace-nowrap shrink-0 cursor-pointer"
                >
                  <RotateCcw className="h-3.5 w-3.5" />
                  <span>Reset</span>
                </button>
              </div>
            </div>

            {/* High-Visibility Onscreen Alert Banner */}
            {isAlarmShowing ? (
              <div
                className={`pointer-events-none absolute top-20 left-1/2 -translate-x-1/2 flex items-center gap-3 rounded-lg border px-4 py-2.5 shadow-lg ${
                  isCautionOnly
                    ? 'border-amber-300/70 bg-amber-500/95 text-slate-950'
                    : 'border-red-400/70 bg-red-700/95 text-white'
                }`}
              >
                <AlertTriangle className="h-5 w-5 shrink-0" />
                <div>
                  <div className="text-xs font-bold tracking-wide">
                    {testAlarmActive
                      ? 'IMMEDIATE COLLISION DANGER'
                      : isImminentBrakeActive
                      ? 'IMMINENT DANGER · BRAKE LIGHTS CLOSE'
                      : isCautionOnly
                      ? 'CAUTION · FAST CLOSURE (FAR)'
                      : 'IMMEDIATE COLLISION DANGER'}
                  </div>
                  <div
                    className={`font-mono text-xs tabular-nums ${
                      isCautionOnly ? 'text-slate-900' : 'text-red-100'
                    }`}
                  >
                    {isImminentBrakeActive && snapshot.activeBrakeEvent
                      ? `Track #${snapshot.activeBrakeEvent.trackId} braking in ${snapshot.activeBrakeEvent.rungLabel} (+${Math.round(snapshot.activeBrakeEvent.intensityDelta * 100)}%) · Max Siren`
                      : snapshot.activeAlertEvent
                      ? `Track #${snapshot.activeAlertEvent.trackId} broke ${snapshot.activeAlertEvent.rungsBroken} rungs (R${snapshot.activeAlertEvent.fromRung} → R${snapshot.activeAlertEvent.toRung}) at ${snapshot.activeAlertEvent.crossingTimeSec.toFixed(2)}s/rung`
                      : 'Manual test alarm triggered'}
                  </div>
                </div>
              </div>
            ) : (
              snapshot.isBrakeAlertActive && (
                <div className="pointer-events-none absolute top-20 left-1/2 -translate-x-1/2 flex items-center gap-3 rounded-lg border border-amber-400/70 bg-amber-500/95 px-4 py-2 text-slate-950 shadow-lg">
                  <AlertTriangle className="h-4 w-4 shrink-0" />
                  <div>
                    <div className="text-xs font-bold tracking-wide">CAUTION · BRAKE LIGHTS AHEAD</div>
                    <div className="font-mono text-[11px] tabular-nums text-slate-900">
                      {snapshot.activeBrakeEvent
                        ? `Track #${snapshot.activeBrakeEvent.trackId} (${snapshot.activeBrakeEvent.rungLabel}) brightened (+${Math.round(snapshot.activeBrakeEvent.intensityDelta * 100)}%) · 2 Fast Beeps`
                        : 'Lead vehicle braking'}
                    </div>
                  </div>
                </div>
              )
            )}

            {/* Live Camera fallback note */}
            {scenario === 'live-camera' && cameraError && (
              <div className="absolute bottom-3 left-3 right-3 flex items-center justify-between gap-3 rounded-lg border border-amber-500/40 bg-amber-950/90 px-3.5 py-2.5 text-xs text-amber-100">
                <div className="flex items-center gap-2">
                  <Camera className="h-4 w-4 shrink-0 text-amber-300" />
                  <span>Camera unavailable ({cameraError}). Drag anywhere on canvas to move the test vehicle.</span>
                </div>
              </div>
            )}

            {/* Interactive Scrub Bar for Manual Test / Live Camera */}
            {(scenario === 'manual-test' || scenario === 'live-camera') && (
              <div className="absolute bottom-3 left-3 right-3 flex items-center gap-3 rounded-lg border border-slate-700/70 bg-slate-950/85 px-3.5 py-2 backdrop-blur-sm">
                <span className="text-xs font-medium text-slate-300 whitespace-nowrap shrink-0">
                  Target Proximity
                </span>
                <input
                  type="range"
                  min={0.05}
                  max={0.74}
                  step={0.005}
                  value={manualDiagUi}
                  onChange={(e) => {
                    const v = parseFloat(e.target.value);
                    manualTargetRef.current.diag = v;
                    setManualDiagUi(v);
                  }}
                  aria-label="Manual target size diagonal"
                  className="w-full accent-emerald-400 cursor-pointer"
                />
                <span className="font-mono text-xs tabular-nums text-slate-300 whitespace-nowrap shrink-0">
                  d = {manualDiagUi.toFixed(2)}
                </span>
              </div>
            )}
          </div>

          {/* Live 10-Rung Logarithmic Scale Ladder Bar */}
          <div className="mt-4 rounded-xl border border-slate-800 bg-[#0D111A] p-4">
            <div className="mb-3 flex flex-wrap items-center justify-between gap-2 text-xs">
              <span className="font-semibold text-slate-200">
                10-Rung Logarithmic Perspective Scale Ladder (2+ Fast Crossings to Alarm)
              </span>
              <span className="font-mono tabular-nums text-slate-400">
                {snapshot.activeCorridorDiagonal !== null
                  ? `Smoothed Diag: ${snapshot.activeCorridorDiagonal.toFixed(3)} · Stale Reset: ${(snapshot.activeRungTimerSec ?? 0).toFixed(1)}s / 3.0s`
                  : 'Awaiting in-corridor vehicle'}
              </span>
            </div>

            <div className="grid grid-cols-2 gap-2 sm:grid-cols-5">
              {SCALE_RUNGS.map((rung, idx) => {
                const isReached = snapshot.activeCorridorRungIndex >= idx;
                const isCurrent = snapshot.activeCorridorRungIndex === idx;
                const isBreakingOrAlarm =
                  isCurrent &&
                  (isAlarmShowing || snapshot.activeCorridorBoxState === 'BOUNDARY_CROSSING');
                return (
                  <div
                    key={rung.number}
                    className={`rounded-lg border px-2.5 py-2 transition-colors ${
                      isBreakingOrAlarm
                        ? 'border-red-500/80 bg-red-500/15 text-red-200'
                        : isCurrent
                        ? rung.isImminentZone
                          ? 'border-amber-400/70 bg-amber-500/15 text-amber-200'
                          : 'border-emerald-500/70 bg-emerald-500/15 text-emerald-200'
                        : isReached
                        ? rung.isImminentZone
                          ? 'border-amber-800/50 bg-amber-950/25 text-slate-300'
                          : 'border-emerald-800/60 bg-emerald-950/30 text-slate-300'
                        : 'border-slate-800 bg-[#090C12] text-slate-500'
                    }`}
                  >
                    <div className="flex items-center justify-between text-[11px] font-mono tabular-nums">
                      <span>
                        R{rung.number}{' '}
                        <span className={rung.isImminentZone ? 'text-amber-400' : 'text-emerald-400'}>
                          · {rung.isImminentZone ? 'Near' : 'Far'}
                        </span>
                      </span>
                      <span>≥ {rung.minNormalizedDiagonal.toFixed(2)}</span>
                    </div>
                    <div className="mt-0.5 text-xs font-medium truncate">{rung.label}</div>
                  </div>
                );
              })}
            </div>
          </div>
        </div>

        {/* Right Calibration & Alert Control Column */}
        <aside className="lg:col-span-4 flex flex-col justify-between gap-4 rounded-xl border border-slate-800 bg-[#0D111A] p-5">
          <div className="space-y-5">
            <div>
              <h2 className="text-base font-semibold text-slate-100">
                Calibration &amp; Threshold Controls
              </h2>
              <p className="mt-1 text-xs leading-relaxed text-slate-400">
                Tune the minimum adjacent-rung crossing time and align the forward center corridor with your windshield mount.
              </p>
            </div>

            {/* Threshold Slider */}
            <div className="space-y-2 border-t border-slate-800/80 pt-4">
              <div className="flex items-center justify-between">
                <label htmlFor="threshold-slider" className="text-sm font-medium text-slate-200">
                  Min Crossing-Time Threshold
                </label>
                <span className="font-mono text-base font-semibold tabular-nums text-emerald-400">
                  {speedThresholdSec.toFixed(2)} s
                </span>
              </div>
              <input
                id="threshold-slider"
                type="range"
                min={0.1}
                max={1.5}
                step={0.01}
                value={speedThresholdSec}
                onChange={(e) => setSpeedThresholdSec(parseFloat(e.target.value))}
                className="w-full accent-emerald-400 cursor-pointer"
              />
              <div className="flex justify-between text-[11px] text-slate-400">
                <span>0.10s · Faster / Less Sensitive</span>
                <span>1.50s · Slower / More Sensitive</span>
              </div>
            </div>

            {/* Capture Fastest Pass Helper */}
            <div className="space-y-2.5 rounded-lg border border-slate-800 bg-[#090C12] p-3.5">
              <div className="flex items-center justify-between">
                <span className="text-xs font-medium text-slate-300">Safe Test Calibration</span>
                <span className="font-mono text-xs tabular-nums text-slate-400">
                  {capturedBaselineSec !== null
                    ? `Captured: ${capturedBaselineSec.toFixed(2)} s`
                    : 'No pass captured'}
                </span>
              </div>
              <button
                type="button"
                onClick={toggleCapturePass}
                className={`flex min-h-[42px] w-full items-center justify-center gap-2 rounded-lg px-4 py-2 text-xs font-semibold whitespace-nowrap shrink-0 transition-colors cursor-pointer ${
                  isCapturingPass
                    ? 'bg-amber-400 text-slate-950 hover:bg-amber-300'
                    : 'border border-slate-700 bg-slate-800/90 text-slate-100 hover:bg-slate-700'
                }`}
              >
                <Target className="h-4 w-4 shrink-0" />
                <span>
                  {isCapturingPass
                    ? capturedBaselineSec !== null
                      ? `Stop & Apply (${(capturedBaselineSec + 0.08).toFixed(2)}s)`
                      : 'Recording Pass · Click to Stop'
                    : 'Capture Fastest Pass'}
                </span>
              </button>
              <p className="text-[11px] leading-relaxed text-slate-400">
                Arm during a safe test run to record the fastest adjacent-rung crossing, then position the threshold just above it.
              </p>
            </div>

            {/* Center Corridor Width Slider */}
            <div className="space-y-2 border-t border-slate-800/80 pt-4">
              <div className="flex items-center justify-between">
                <label htmlFor="corridor-slider" className="text-sm font-medium text-slate-200">
                  Center Corridor Width
                </label>
                <span className="font-mono text-sm font-semibold tabular-nums text-slate-200">
                  ±{Math.round(corridorHalfWidth * 100)}%
                </span>
              </div>
              <input
                id="corridor-slider"
                type="range"
                min={0.06}
                max={0.32}
                step={0.01}
                value={corridorHalfWidth}
                onChange={(e) => setCorridorHalfWidth(parseFloat(e.target.value))}
                className="w-full accent-slate-300 cursor-pointer"
              />
              <div className="flex justify-between text-[11px] text-slate-400">
                <span>Narrow (±6%)</span>
                <span>Wide (±32%)</span>
              </div>
            </div>

            {/* Box Stroke Legend (Text + Color) */}
            <div className="space-y-1.5 border-t border-slate-800/80 pt-4 text-xs text-slate-300">
              <div className="font-medium text-slate-200">Overlay Signal Key (3× Thick Stroke · 12–16.5px)</div>
              <div className="flex items-center justify-between text-slate-400">
                <span>Normal In-Corridor Track</span>
                <span className="font-mono text-emerald-400">Green 12px</span>
              </div>
              <div className="flex items-center justify-between text-slate-400">
                <span>Rung Broken / 2+ Fast Closure</span>
                <span className="font-mono text-red-400">Red 14–16.5px</span>
              </div>
              <div className="flex items-center justify-between text-slate-400">
                <span>Brake Lights (Day &amp; Night)</span>
                <span className="font-mono text-amber-400">Far Caution / Near Siren</span>
              </div>
              <div className="flex items-center justify-between text-slate-400">
                <span>Outside Center Corridor</span>
                <span className="font-mono text-slate-500">Muted · Ignored</span>
              </div>
            </div>
          </div>

          {/* Test Alarm CTA */}
          <div className="border-t border-slate-800/80 pt-4">
            <button
              type="button"
              onClick={triggerTestAlarm}
              className="flex min-h-[44px] w-full items-center justify-center gap-2 rounded-lg border border-red-500/40 bg-red-500/15 px-4 py-2.5 text-sm font-semibold text-red-200 hover:bg-red-500/25 whitespace-nowrap shrink-0 transition-colors cursor-pointer"
            >
              <Bell className="h-4 w-4 shrink-0 text-red-400" />
              <span>Test Visual &amp; Audio Alarm</span>
            </button>
          </div>
        </aside>
      </div>
    </section>
  );
};

function drawSyntheticHighway(
  ctx: CanvasRenderingContext2D,
  w: number,
  h: number,
  tSec: number,
  cars: SimCarState[],
  isNightMode: boolean
): void {
  // Sky gradient (pitch dark in Night Taillights mode)
  const skyGrad = ctx.createLinearGradient(0, 0, 0, h * 0.44);
  skyGrad.addColorStop(0, isNightMode ? '#020305' : '#070B12');
  skyGrad.addColorStop(1, isNightMode ? '#060910' : '#151E2E');
  ctx.fillStyle = skyGrad;
  ctx.fillRect(0, 0, w, h * 0.44);

  // Asphalt road surface
  const horizonY = h * 0.43;
  const roadGrad = ctx.createLinearGradient(0, horizonY, 0, h);
  roadGrad.addColorStop(0, isNightMode ? '#07090F' : '#181E29');
  roadGrad.addColorStop(1, isNightMode ? '#030407' : '#0B0E14');
  ctx.fillStyle = roadGrad;
  ctx.fillRect(0, horizonY, w, h - horizonY);

  // Horizon line
  ctx.strokeStyle = isNightMode ? 'rgba(148, 163, 184, 0.08)' : 'rgba(148, 163, 184, 0.2)';
  ctx.lineWidth = 1;
  ctx.beginPath();
  ctx.moveTo(0, horizonY);
  ctx.lineTo(w, horizonY);
  ctx.stroke();

  // Perspective lane lines (3 lanes)
  const vanishX = w * 0.5;
  const laneOffsets = [-0.62, -0.21, 0.21, 0.62];
  for (let i = 0; i < laneOffsets.length; i++) {
    const bottomX = w * (0.5 + laneOffsets[i]);
    const isOuter = i === 0 || i === laneOffsets.length - 1;
    ctx.strokeStyle = isNightMode
      ? 'rgba(226, 232, 240, 0.11)'
      : isOuter
      ? 'rgba(226, 232, 240, 0.22)'
      : 'rgba(226, 232, 240, 0.26)';
    ctx.lineWidth = isOuter ? 2 : 1.5;
    if (!isOuter) {
      ctx.setLineDash([18, 20]);
      ctx.lineDashOffset = -(tSec * 240) % 38;
    } else {
      ctx.setLineDash([]);
    }
    ctx.beginPath();
    ctx.moveTo(vanishX + laneOffsets[i] * 28, horizonY);
    ctx.lineTo(bottomX, h);
    ctx.stroke();
  }
  ctx.setLineDash([]);

  // Render cars sorted far-to-near
  const sorted = [...cars].sort((a, b) => a.diag - b.diag);
  for (const car of sorted) {
    const centerY = 0.52 + (car.diag - 0.08) * 0.18;
    const rect = buildRectFromDiag(car.centerX, centerY, car.diag);
    const x = rect.left * w;
    const y = rect.top * h;
    const bw = (rect.right - rect.left) * w;
    const bh = (rect.bottom - rect.top) * h;

    // Ground shadow
    ctx.fillStyle = isNightMode ? 'rgba(0, 0, 0, 0.8)' : 'rgba(0, 0, 0, 0.55)';
    ctx.beginPath();
    ctx.ellipse(x + bw * 0.5, y + bh * 0.96, bw * 0.52, Math.max(3, bh * 0.12), 0, 0, Math.PI * 2);
    ctx.fill();

    // Car rear silhouette (near-black in night mode so taillights dominate)
    ctx.fillStyle = isNightMode ? '#0C1018' : car.color;
    ctx.beginPath();
    ctx.roundRect(x + bw * 0.06, y + bh * 0.36, bw * 0.88, bh * 0.56, Math.max(4, bw * 0.08));
    ctx.fill();

    // Cabin / rear glass
    ctx.fillStyle = isNightMode ? '#06080D' : '#1E293B';
    ctx.beginPath();
    ctx.roundRect(x + bw * 0.16, y + bh * 0.08, bw * 0.68, bh * 0.34, Math.max(3, bw * 0.08));
    ctx.fill();

    // Taillight glow corona when braking or at night
    const lightW = bw * 0.18;
    const lightH = Math.max(3, bh * 0.12);
    const leftLightX = x + bw * 0.1;
    const rightLightX = x + bw * 0.72;
    const lightY = y + bh * 0.46;

    if (isNightMode || car.braking) {
      const glowRadius = Math.max(12, bw * (car.braking ? 0.34 : 0.16));
      const glowAlpha = car.braking ? 0.62 : 0.28;
      for (const lx of [leftLightX + lightW * 0.5, rightLightX + lightW * 0.5]) {
        const g = ctx.createRadialGradient(lx, lightY + lightH * 0.5, 1, lx, lightY + lightH * 0.5, glowRadius);
        g.addColorStop(0, `rgba(255, 70, 70, ${glowAlpha})`);
        g.addColorStop(1, 'rgba(239, 68, 68, 0)');
        ctx.fillStyle = g;
        ctx.beginPath();
        ctx.arc(lx, lightY + lightH * 0.5, glowRadius, 0, Math.PI * 2);
        ctx.fill();
      }
    }

    // Left & right rear lamps (bright core when braking)
    ctx.fillStyle = car.braking ? '#FF4D4D' : isNightMode ? '#B91C1C' : '#991B1B';
    ctx.fillRect(leftLightX, lightY, lightW, lightH);
    ctx.fillRect(rightLightX, lightY, lightW, lightH);

    if (car.braking) {
      // High-mount center 3rd brake light (CHMSL) + saturated hot core
      ctx.fillStyle = '#FFE4E6';
      ctx.fillRect(leftLightX + lightW * 0.25, lightY + lightH * 0.2, lightW * 0.5, lightH * 0.6);
      ctx.fillRect(rightLightX + lightW * 0.25, lightY + lightH * 0.2, lightW * 0.5, lightH * 0.6);
      ctx.fillStyle = '#EF4444';
      ctx.fillRect(x + bw * 0.38, y + bh * 0.35, bw * 0.24, Math.max(2, bh * 0.05));
    }
  }
}

function drawHudOverlay(
  ctx: CanvasRenderingContext2D,
  w: number,
  h: number,
  corridorHalfWidth: number,
  tracks: TrackerSnapshot['tracks'],
  activeCorridorRungIndex: number,
  activeCorridorBoxState: TrackerSnapshot['activeCorridorBoxState'],
  isAlarmActive: boolean
): void {
  const leftGuideX = (0.5 - corridorHalfWidth) * w;
  const rightGuideX = (0.5 + corridorHalfWidth) * w;
  const centerX = w * 0.5;
  const centerY = h * 0.50;

  // Subtle shaded out-of-corridor margins
  ctx.fillStyle = 'rgba(2, 6, 23, 0.25)';
  ctx.fillRect(0, 0, leftGuideX, h);
  ctx.fillRect(rightGuideX, 0, w - rightGuideX, h);

  // High-visibility 3x thickened vertical corridor guides
  ctx.save();
  ctx.strokeStyle = isAlarmActive ? 'rgba(239, 68, 68, 0.90)' : 'rgba(226, 232, 240, 0.68)';
  ctx.lineWidth = 7.5;
  ctx.setLineDash([22, 16]);
  ctx.beginPath();
  ctx.moveTo(leftGuideX, 0);
  ctx.lineTo(leftGuideX, h);
  ctx.moveTo(rightGuideX, 0);
  ctx.lineTo(rightGuideX, h);
  ctx.stroke();

  // Concentric 10-rung logarithmic reference ladder centered in the corridor (3x thick)
  ctx.setLineDash([]);
  const frameDiag = Math.hypot(w, h);
  const isBreakingOrAlarm =
    activeCorridorBoxState === 'BOUNDARY_CROSSING' ||
    activeCorridorBoxState === 'ALARM' ||
    isAlarmActive;

  for (let i = 0; i < SCALE_RUNGS.length; i++) {
    const rung = SCALE_RUNGS[i];
    const diagPx = rung.minNormalizedDiagonal * frameDiag;
    const rH = diagPx * 0.604;
    const rW = rH * 1.32;
    const rLeft = centerX - rW * 0.5;
    const rTop = centerY - rH * 0.5;
    const isCurrentRung = i === activeCorridorRungIndex;

    if (isCurrentRung && isBreakingOrAlarm) {
      ctx.strokeStyle = 'rgba(239, 68, 68, 0.92)';
    } else if (isCurrentRung) {
      ctx.strokeStyle = 'rgba(34, 197, 94, 0.85)';
    } else if (rung.isImminentZone && isAlarmActive) {
      ctx.strokeStyle = 'rgba(239, 68, 68, 0.38)';
    } else if (rung.isImminentZone) {
      ctx.strokeStyle = 'rgba(245, 158, 11, 0.28)';
    } else {
      ctx.strokeStyle = 'rgba(34, 197, 94, 0.28)';
    }
    ctx.lineWidth = isCurrentRung ? 10.5 : 6;
    ctx.strokeRect(rLeft, rTop, rW, rH);
  }
  ctx.restore();

  // High-visibility 3x thick bounding boxes
  ctx.font = '600 12px "JetBrains Mono", monospace';
  for (const track of tracks) {
    const x = track.boundingBox.left * w;
    const y = track.boundingBox.top * h;
    const bw = (track.boundingBox.right - track.boundingBox.left) * w;
    const bh = (track.boundingBox.bottom - track.boundingBox.top) * h;

    let strokeColor = '#22C55E';
    let labelBg = 'rgba(21, 128, 61, 0.88)';
    let labelTextColor = '#FFFFFF';
    let strokeWidth = 12;

    if (track.boxState === 'OFF_CORRIDOR') {
      strokeColor = 'rgba(148, 163, 184, 0.55)';
      labelBg = 'rgba(15, 23, 42, 0.68)';
      labelTextColor = 'rgba(203, 213, 225, 0.82)';
      strokeWidth = 7.5;
    } else if (track.boxState === 'ALARM') {
      strokeColor = '#EF4444';
      labelBg = 'rgba(185, 28, 28, 0.94)';
      strokeWidth = 16.5;
    } else if (track.boxState === 'BOUNDARY_CROSSING') {
      strokeColor = '#EF4444';
      labelBg = 'rgba(185, 28, 28, 0.92)';
      strokeWidth = 14;
    }

    ctx.lineWidth = strokeWidth;
    ctx.strokeStyle = strokeColor;
    ctx.strokeRect(x, y, bw, bh);

    const text = track.inCorridor
      ? `#${track.trackId} · ${track.rungLabel}`
      : `#${track.trackId} · Off-Lane`;

    const textW = ctx.measureText(text).width;
    const tagW = textW + 14;
    const tagH = 22;
    const tagY = Math.max(6, y - tagH - strokeWidth * 0.5 - 4);

    ctx.fillStyle = labelBg;
    ctx.beginPath();
    ctx.roundRect(x, tagY, tagW, tagH, 5);
    ctx.fill();

    ctx.fillStyle = labelTextColor;
    ctx.fillText(text, x + 7, tagY + 15);
  }
}
