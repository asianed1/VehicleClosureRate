class WebClosureAudioAlert {
  private ctx: AudioContext | null = null;
  public isMuted = false;

  private ensureContext(): AudioContext | null {
    if (typeof window === 'undefined') return null;
    if (!this.ctx) {
      const AudioCtx =
        window.AudioContext ||
        (window as unknown as { webkitAudioContext?: typeof AudioContext }).webkitAudioContext;
      if (AudioCtx) {
        this.ctx = new AudioCtx();
      }
    }
    if (this.ctx && this.ctx.state === 'suspended') {
      void this.ctx.resume();
    }
    return this.ctx;
  }

  public triggerAlarm(forcePlay = false, isImmediateDanger = false): void {
    if (this.isMuted && !forcePlay) return;
    const ctx = this.ensureContext();
    if (!ctx) return;

    const now = ctx.currentTime;
    const pulses = isImmediateDanger
      ? [0, 0.145, 0.29, 0.435, 0.58]
      : [0, 0.155, 0.31];
    const peakGain = isImmediateDanger ? 0.40 : 0.22;

    for (let i = 0; i < pulses.length; i++) {
      const offset = pulses[i];
      const osc = ctx.createOscillator();
      const harmonic = ctx.createOscillator();
      const gain = ctx.createGain();
      osc.type = 'sawtooth';
      harmonic.type = 'square';
      const baseFreq = i % 2 === 0 ? 2450 : 3080;
      osc.frequency.setValueAtTime(baseFreq, now + offset);
      harmonic.frequency.setValueAtTime(baseFreq * 0.5, now + offset);

      const hGain = ctx.createGain();
      hGain.gain.setValueAtTime(0.35, now + offset);

      gain.gain.setValueAtTime(0.001, now + offset);
      gain.gain.exponentialRampToValueAtTime(peakGain, now + offset + 0.006);
      gain.gain.exponentialRampToValueAtTime(0.001, now + offset + 0.115);

      osc.connect(gain);
      harmonic.connect(hGain);
      hGain.connect(gain);
      gain.connect(ctx.destination);
      osc.start(now + offset);
      harmonic.start(now + offset);
      osc.stop(now + offset + 0.125);
      harmonic.stop(now + offset + 0.125);
    }
  }

  /**
   * Two fast, crisp 95 ms C6 chimes (55 ms gap) for caution / far brake-light activation,
   * independent of the 2.4-3.1 kHz imminent collision siren.
   */
  public triggerBrakeBeep(): void {
    if (this.isMuted) return;
    const ctx = this.ensureContext();
    if (!ctx) return;

    const now = ctx.currentTime;
    const offsets = [0, 0.15];
    for (const offset of offsets) {
      const osc = ctx.createOscillator();
      const gain = ctx.createGain();
      osc.type = 'sine';
      osc.frequency.setValueAtTime(1046.5, now + offset);

      gain.gain.setValueAtTime(0.001, now + offset);
      gain.gain.exponentialRampToValueAtTime(0.24, now + offset + 0.006);
      gain.gain.exponentialRampToValueAtTime(0.001, now + offset + 0.095);

      osc.connect(gain);
      gain.connect(ctx.destination);
      osc.start(now + offset);
      osc.stop(now + offset + 0.1);
    }
  }
}

export const webClosureAudio = new WebClosureAudioAlert();
