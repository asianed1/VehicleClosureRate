export interface ScaleRung {
  number: number;
  label: string;
  minNormalizedDiagonal: number;
  isImminentZone: boolean;
}

export const SCALE_RUNGS: ScaleRung[] = [
  { number: 1, label: 'Farthest', minNormalizedDiagonal: 0.060, isImminentZone: false },
  { number: 2, label: 'Far', minNormalizedDiagonal: 0.079, isImminentZone: false },
  { number: 3, label: 'Far+', minNormalizedDiagonal: 0.103, isImminentZone: false },
  { number: 4, label: 'Med-Far', minNormalizedDiagonal: 0.135, isImminentZone: false },
  { number: 5, label: 'Medium', minNormalizedDiagonal: 0.177, isImminentZone: false },
  { number: 6, label: 'Near', minNormalizedDiagonal: 0.232, isImminentZone: true },
  { number: 7, label: 'Near+', minNormalizedDiagonal: 0.304, isImminentZone: true },
  { number: 8, label: 'Very Near', minNormalizedDiagonal: 0.398, isImminentZone: true },
  { number: 9, label: 'Critical', minNormalizedDiagonal: 0.521, isImminentZone: true },
  { number: 10, label: 'Closest', minNormalizedDiagonal: 0.680, isImminentZone: true },
];

const SQRT_2 = Math.SQRT2;

export function normalizedDiagonal(normWidth: number, normHeight: number): number {
  return Math.hypot(Math.max(0, normWidth), Math.max(0, normHeight)) / SQRT_2;
}

export function rungIndexForSize(smoothedDiagonal: number): number {
  let matchedIndex = -1;
  for (let i = 0; i < SCALE_RUNGS.length; i++) {
    if (smoothedDiagonal >= SCALE_RUNGS[i].minNormalizedDiagonal) {
      matchedIndex = i;
    } else {
      break;
    }
  }
  return matchedIndex;
}

export function isImminentProximity(rungIndex: number): boolean {
  return rungIndex >= 0 && rungIndex < SCALE_RUNGS.length && SCALE_RUNGS[rungIndex].isImminentZone;
}

export function labelForRungIndex(index: number): string {
  if (index >= 0 && index < SCALE_RUNGS.length) {
    const rung = SCALE_RUNGS[index];
    return `R${rung.number} ${rung.label}`;
  }
  return 'Below R1';
}
