import { Download } from 'lucide-react';
import { AndroidSourceExplorer } from './components/AndroidSourceExplorer';
import { HudSimulator } from './components/HudSimulator';
import { VehicleClosureLogo } from './components/VehicleClosureLogo';
import { ANDROID_BRAND_BINARY_FILES, base64ToUint8Array } from './data/androidBrandAssets';
import { ANDROID_PROJECT_FILES } from './data/androidProjectFiles';
import { SCALE_RUNGS } from './engine/scaleLadder';
import { buildZipBlob } from './engine/zipExport';

export default function App() {
  const handleDownloadZip = () => {
    const blob = buildZipBlob([
      ...ANDROID_PROJECT_FILES.map((f) => ({
        path: f.zipPath,
        content: f.content,
      })),
      ...ANDROID_BRAND_BINARY_FILES.map((bin) => ({
        path: bin.zipPath,
        content: base64ToUint8Array(bin.base64),
      })),
    ]);
    const url = URL.createObjectURL(blob);
    const anchor = document.createElement('a');
    anchor.href = url;
    anchor.download = 'VehicleClosureRate-Android.zip';
    document.body.appendChild(anchor);
    anchor.click();
    anchor.remove();
    window.setTimeout(() => URL.revokeObjectURL(url), 1000);
  };

  return (
    <div className="min-h-screen bg-[#080B10] text-slate-100">
      {/* 3-Zone Top Bar */}
      <header className="sticky top-0 z-30 border-b border-slate-800/80 bg-[#080B10]/90 backdrop-blur-md">
        <div className="mx-auto flex max-w-7xl items-center justify-between gap-8 px-4 py-3 sm:px-6 lg:px-8">
          <a
            href="#simulator"
            className="flex items-center gap-2.5 text-lg font-bold tracking-tight text-slate-50 whitespace-nowrap shrink-0"
          >
            <VehicleClosureLogo size={42} className="shrink-0 drop-shadow-sm" />
            <span>VehicleClosureRate</span>
          </a>

          <nav className="hidden md:flex items-center gap-6 text-sm font-medium text-slate-400">
            <a href="#simulator" className="hover:text-slate-100 transition-colors whitespace-nowrap shrink-0">
              HUD Simulator
            </a>
            <a href="#scale-ladder" className="hover:text-slate-100 transition-colors whitespace-nowrap shrink-0">
              Scale Ladder
            </a>
            <a href="#kotlin-source" className="hover:text-slate-100 transition-colors whitespace-nowrap shrink-0">
              Kotlin Source
            </a>
            <a href="#architecture" className="hover:text-slate-100 transition-colors whitespace-nowrap shrink-0">
              Architecture
            </a>
          </nav>

          <div className="flex items-center shrink-0">
            <button
              type="button"
              onClick={handleDownloadZip}
              className="flex min-h-[40px] items-center gap-2 rounded-lg bg-emerald-500 px-4 py-2 text-xs font-semibold text-slate-950 hover:bg-emerald-400 whitespace-nowrap shrink-0 transition-colors cursor-pointer"
            >
              <Download className="h-3.5 w-3.5 shrink-0" />
              <span>Export Android ZIP</span>
            </button>
          </div>
        </div>
      </header>

      <main>
        {/* Interactive Live CameraX HUD Simulator */}
        <HudSimulator />

        {/* Logarithmic 10-Rung Scale Ladder Specification */}
        <section id="scale-ladder" className="mx-auto max-w-7xl px-4 py-10 sm:px-6 lg:px-8 border-t border-slate-800/80">
          <div className="mb-6 max-w-3xl">
            <h2 className="text-xl font-semibold tracking-tight text-slate-100 sm:text-2xl">
              Logarithmic 10-Rung Perspective Scale Ladder
            </h2>
            <p className="mt-1.5 text-sm leading-relaxed text-slate-400">
              Ten ~1.31× geometric rungs span 0.06–0.68 of the frame diagonal. Crossing one rung highlights the target box red immediately; breaking 2+ rungs faster than threshold sounds Caution in the Far band (R1–R5) or max-volume Imminent Collision Danger in the Near band (R6–R10).
            </p>
          </div>

          <div className="overflow-x-auto rounded-xl border border-slate-800 bg-[#0D111A]">
            <table className="w-full text-left text-sm">
              <thead className="border-b border-slate-800 text-xs font-medium text-slate-400">
                <tr>
                  <th className="px-4 py-3">Rung</th>
                  <th className="px-4 py-3">Range Band</th>
                  <th className="px-4 py-3">Alert Zone</th>
                  <th className="px-4 py-3">Min Frame Diagonal</th>
                  <th className="px-4 py-3">Timer Behavior</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-800/70 text-xs sm:text-sm">
                {SCALE_RUNGS.map((rung, idx) => (
                  <tr key={rung.number} className="text-slate-300">
                    <td className="px-4 py-3 font-mono font-semibold tabular-nums text-emerald-400">
                      Rung {rung.number}
                    </td>
                    <td className="px-4 py-3 font-medium text-slate-100">{rung.label}</td>
                    <td className="px-4 py-3 font-mono text-xs">
                      <span className={rung.isImminentZone ? 'text-red-400' : 'text-amber-300'}>
                        {rung.isImminentZone ? 'Imminent (Near)' : 'Caution (Far)'}
                      </span>
                    </td>
                    <td className="px-4 py-3 font-mono tabular-nums">
                      {rung.minNormalizedDiagonal.toFixed(3)} ({(rung.minNormalizedDiagonal * 100).toFixed(1)}%)
                    </td>
                    <td className="px-4 py-3 text-slate-400">
                      {idx === 0
                        ? 'Starts rung timer t₁ on upward entry inside center corridor'
                        : `Measures (t${rung.number} − t${rung.number - 1}); 2+ fast breaks fire ${
                            rung.isImminentZone ? 'Imminent Siren' : 'Caution'
                          }; resets after 3.0s idle`}
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        </section>

        {/* Complete Android Kotlin / Jetpack Compose Source Browser */}
        <AndroidSourceExplorer onDownloadZip={handleDownloadZip} />

        {/* Clean Architecture Breakdown */}
        <section id="architecture" className="mx-auto max-w-7xl px-4 py-10 sm:px-6 lg:px-8 border-t border-slate-800/80">
          <h2 className="mb-6 text-xl font-semibold tracking-tight text-slate-100 sm:text-2xl">
            Android Pipeline Architecture
          </h2>

          <div className="grid grid-cols-1 gap-5 md:grid-cols-2 lg:grid-cols-4">
            <div className="rounded-xl border border-slate-800 bg-[#0D111A] p-5">
              <div className="text-xs font-medium text-emerald-400">01 · Vision &amp; CameraX</div>
              <h3 className="mt-1.5 text-base font-semibold text-slate-100">Zero-Storage RAM Feed</h3>
              <p className="mt-2 text-xs leading-relaxed text-slate-400">
                Binds CameraX Preview and ImageAnalysis with STRATEGY_KEEP_ONLY_LATEST and RGBA_8888 buffers. Frames are analyzed by MediaPipe ObjectDetector in memory without storage permissions or disk writes.
              </p>
            </div>

            <div className="rounded-xl border border-slate-800 bg-[#0D111A] p-5">
              <div className="text-xs font-medium text-emerald-400">02 · Corridor &amp; Tracker</div>
              <h3 className="mt-1.5 text-base font-semibold text-slate-100">In-Lane Gate &amp; IoU ID</h3>
              <p className="mt-2 text-xs leading-relaxed text-slate-400">
                Maintains Track IDs via IoU and center-distance scoring, applies EMA diagonal smoothing, ignores adjacent-lane cars outside |centerX − 0.5| ≤ width, and resets stale timers after 3.0s.
              </p>
            </div>

            <div className="rounded-xl border border-slate-800 bg-[#0D111A] p-5">
              <div className="text-xs font-medium text-emerald-400">03 · Visual &amp; Audio Alert</div>
              <h3 className="mt-1.5 text-base font-semibold text-slate-100">Tiered FCW &amp; Brake Alerts</h3>
              <p className="mt-2 text-xs leading-relaxed text-slate-400">
                Pairs a soft-clipped 2.4–3.1 kHz LoudnessEnhancer AudioTrack siren (escalating to max SPL on Near-zone closure or close brake lights) with 2 fast C6 beeps on far braking, Vibrator haptics, thick 4–5.5dp boxes, and concentric ladder rings.
              </p>
            </div>

            <div className="rounded-xl border border-slate-800 bg-[#0D111A] p-5">
              <div className="text-xs font-medium text-emerald-400">04 · Jetpack Compose HUD</div>
              <h3 className="mt-1.5 text-base font-semibold text-slate-100">Field Calibration UI</h3>
              <p className="mt-2 text-xs leading-relaxed text-slate-400">
                Handles runtime CAMERA permissions, FLAG_KEEP_SCREEN_ON while monitoring, threshold and corridor-width sliders, Capture Fastest Pass calibration, Mute, Pause/Resume, and Test Alarm.
              </p>
            </div>
          </div>
        </section>
      </main>

      <footer className="border-t border-slate-800/80 py-6 text-center text-xs text-slate-500">
        VehicleClosureRate · Zero-Storage CameraX &amp; Jetpack Compose Reference Application
      </footer>
    </div>
  );
}
