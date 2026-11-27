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
      ? [0, 0.14, 0.28, 0.42, 0.56]
      : [0, 0.15, 0.30];
    const peakGain = isImmediateDanger ? 0.32 : 0.2;

    for (let i = 0; i < pulses.length; i++) {
      const offset = pulses[i];
      const osc = ctx.createOscillator();
      const gain = ctx.createGain();
      osc.type = 'sawtooth';
      const baseFreq = i % 2 === 0 ? 1560 : 1980;
      osc.frequency.setValueAtTime(baseFreq, now + offset);

      gain.gain.setValueAtTime(0.001, now + offset);
      gain.gain.exponentialRampToValueAtTime(peakGain, now + offset + 0.008);
      gain.gain.exponentialRampToValueAtTime(0.001, now + offset + 0.115);

      osc.connect(gain);
      gain.connect(ctx.destination);
      osc.start(now + offset);
      osc.stop(now + offset + 0.125);
    }
  }

  /**
   * Two fast, crisp 95 ms C6 chimes (55 ms gap) for lead-car brake-light activation,
   * giving unmistakable early warning independent of the bounding-box closure siren.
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
