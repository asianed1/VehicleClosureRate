export interface ScaleRung {
  number: number;
  label: string;
  minNormalizedDiagonal: number;
}

const SQRT_2 = Math.SQRT2;

export const SCALE_RUNGS: ScaleRung[] = [
  { number: 1, label: 'Farthest', minNormalizedDiagonal: 0.06 },
  { number: 2, label: 'Far', minNormalizedDiagonal: 0.10 },
  { number: 3, label: 'Medium', minNormalizedDiagonal: 0.16 },
  { number: 4, label: 'Near', minNormalizedDiagonal: 0.26 },
  { number: 5, label: 'Very Near', minNormalizedDiagonal: 0.42 },
  { number: 6, label: 'Closest', minNormalizedDiagonal: 0.68 },
];

export function normalizedDiagonal(normWidth: number, normHeight: number): number {
  const w = Math.max(0, normWidth);
  const h = Math.max(0, normHeight);
  return Math.hypot(w, h) / SQRT_2;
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

export function labelForRungIndex(index: number): string {
  if (index >= 0 && index < SCALE_RUNGS.length) {
    const r = SCALE_RUNGS[index];
    return `R${r.number} ${r.label}`;
  }
  return 'Below R1';
}
