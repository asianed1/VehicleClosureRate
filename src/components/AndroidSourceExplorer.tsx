import React, { useState } from 'react';
import { Check, Copy, Download, FileCode2 } from 'lucide-react';
import { ANDROID_PROJECT_FILES, AndroidSourceFile } from '../data/androidProjectFiles';

interface AndroidSourceExplorerProps {
  onDownloadZip: () => void;
}

const LAYERS: Array<AndroidSourceFile['layer'] | 'All'> = [
  'All',
  'Tracking',
  'Vision',
  'Alert',
  'Compose UI',
  'Gradle & Config',
];

export const AndroidSourceExplorer: React.FC<AndroidSourceExplorerProps> = ({ onDownloadZip }) => {
  const [layerFilter, setLayerFilter] = useState<AndroidSourceFile['layer'] | 'All'>('All');
  const [selectedId, setSelectedId] = useState<string>(ANDROID_PROJECT_FILES[0].id);
  const [copiedId, setCopiedId] = useState<string | null>(null);

  const visibleFiles =
    layerFilter === 'All'
      ? ANDROID_PROJECT_FILES
      : ANDROID_PROJECT_FILES.filter((f) => f.layer === layerFilter);

  const activeFile =
    ANDROID_PROJECT_FILES.find((f) => f.id === selectedId) ?? ANDROID_PROJECT_FILES[0];

  const handleCopy = async () => {
    try {
      await navigator.clipboard.writeText(activeFile.content);
      setCopiedId(activeFile.id);
      window.setTimeout(() => setCopiedId(null), 1500);
    } catch {
      // Clipboard blocked in restricted context
    }
  };

  return (
    <section id="kotlin-source" className="mx-auto max-w-7xl px-4 py-10 sm:px-6 lg:px-8 border-t border-slate-800/80">
      <div className="mb-6 flex flex-col gap-4 sm:flex-row sm:items-end sm:justify-between">
        <div>
          <h2 className="text-xl font-semibold tracking-tight text-slate-100 sm:text-2xl">
            Android Kotlin &amp; Jetpack Compose Source
          </h2>
          <p className="mt-1 text-sm text-slate-400">
            Complete CameraX + MediaPipe ObjectDetector project ready to open in Android Studio.
          </p>
        </div>

        <button
          type="button"
          onClick={onDownloadZip}
          className="flex min-h-[42px] items-center gap-2 rounded-lg bg-emerald-500 px-4 py-2 text-sm font-semibold text-slate-950 hover:bg-emerald-400 whitespace-nowrap shrink-0 transition-colors cursor-pointer"
        >
          <Download className="h-4 w-4 shrink-0" />
          <span>Download Gradle Project (.zip)</span>
        </button>
      </div>

      {/* Layer filter bar */}
      <div className="mb-4 flex flex-wrap items-center gap-1.5">
        {LAYERS.map((layer) => {
          const active = layer === layerFilter;
          return (
            <button
              key={layer}
              type="button"
              onClick={() => setLayerFilter(layer)}
              className={`min-h-[36px] rounded-md px-3 py-1.5 text-xs font-medium whitespace-nowrap shrink-0 transition-colors cursor-pointer ${
                active
                  ? 'bg-slate-800 text-slate-100 border border-slate-600'
                  : 'text-slate-400 hover:text-slate-200 border border-slate-800/80 bg-[#0D111A]'
              }`}
            >
              {layer}
            </button>
          );
        })}
      </div>

      <div className="grid grid-cols-1 gap-5 lg:grid-cols-12">
        {/* File Tree */}
        <div className="lg:col-span-4 rounded-xl border border-slate-800 bg-[#0D111A] p-2 max-h-[560px] overflow-y-auto">
          <div className="space-y-1">
            {visibleFiles.map((file) => {
              const isSelected = file.id === activeFile.id;
              return (
                <button
                  key={file.id}
                  type="button"
                  onClick={() => setSelectedId(file.id)}
                  className={`flex w-full items-start gap-2.5 rounded-lg px-3 py-2.5 text-left transition-colors cursor-pointer ${
                    isSelected
                      ? 'bg-emerald-500/10 text-emerald-300 border border-emerald-500/30'
                      : 'text-slate-300 hover:bg-slate-800/50 border border-transparent'
                  }`}
                >
                  <FileCode2 className="mt-0.5 h-4 w-4 shrink-0 text-slate-400" />
                  <div className="min-w-0 flex-1">
                    <div className="font-mono text-xs font-medium truncate">{file.path}</div>
                    <div className="mt-0.5 text-[11px] text-slate-400 line-clamp-2">
                      {file.summary}
                    </div>
                  </div>
                </button>
              );
            })}
          </div>
        </div>

        {/* Code Viewer */}
        <div className="lg:col-span-8 flex flex-col overflow-hidden rounded-xl border border-slate-800 bg-[#070A0F]">
          <div className="flex items-center justify-between gap-4 border-b border-slate-800 bg-[#0D111A] px-4 py-3">
            <div className="min-w-0">
              <div className="font-mono text-xs font-semibold text-slate-100 truncate">
                {activeFile.zipPath}
              </div>
              <div className="mt-0.5 text-xs text-slate-400 truncate">
                {activeFile.layer} · {activeFile.summary}
              </div>
            </div>

            <button
              type="button"
              onClick={handleCopy}
              className="flex min-h-[36px] items-center gap-1.5 rounded-md border border-slate-700 bg-slate-800/80 px-3 py-1.5 text-xs font-medium text-slate-200 hover:bg-slate-700 whitespace-nowrap shrink-0 cursor-pointer"
            >
              {copiedId === activeFile.id ? (
                <>
                  <Check className="h-3.5 w-3.5 text-emerald-400" />
                  <span>Copied</span>
                </>
              ) : (
                <>
                  <Copy className="h-3.5 w-3.5" />
                  <span>Copy</span>
                </>
              )}
            </button>
          </div>

          <pre className="max-h-[500px] overflow-auto p-4 font-mono text-xs leading-relaxed text-slate-300">
            <code>{activeFile.content}</code>
          </pre>
        </div>
      </div>
    </section>
  );
};
