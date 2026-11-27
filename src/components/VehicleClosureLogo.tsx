import React from 'react';

interface VehicleClosureLogoProps {
  size?: number;
  className?: string;
}

/**
 * Circular white brand emblem featuring two inline side-view cars and
 * the unbroken wordmark "VehicleClosureRate" (blue + black) along the bottom.
 */
export const VehicleClosureLogo: React.FC<VehicleClosureLogoProps> = ({
  size = 48,
  className = '',
}) => {
  return (
    <svg
      width={size}
      height={size}
      viewBox="0 0 512 512"
      role="img"
      aria-label="VehicleClosureRate logo"
      className={className}
    >
      {/* Circular white background */}
      <circle cx="256" cy="256" r="244" fill="#FFFFFF" stroke="#CBD5E1" strokeWidth="6" />

      {/* Road baseline */}
      <line
        x1="64"
        y1="274"
        x2="448"
        y2="274"
        stroke="#CBD5E1"
        strokeWidth="6"
        strokeLinecap="round"
      />

      {/* Closure chevrons centered between cars */}
      <path
        d="M 240 220 L 252 232 L 240 244"
        fill="none"
        stroke="#3B82F6"
        strokeWidth="7"
        strokeLinecap="round"
        strokeLinejoin="round"
      />
      <path
        d="M 257 220 L 269 232 L 257 244"
        fill="none"
        stroke="#1D4ED8"
        strokeWidth="7"
        strokeLinecap="round"
        strokeLinejoin="round"
      />

      {/* Trailing Car (left, inline side-view facing right, blue) */}
      <g transform="translate(64, 188)">
        <path
          d="M 6 62 L 4 44 Q 4 35 13 33 L 25 31 L 43 10 Q 48 5 60 5 L 95 5 Q 106 5 115 14 L 136 32 L 166 36 Q 176 38 176 49 L 175 62 Q 175 68 168 68 L 11 68 Q 6 68 6 62 Z"
          fill="#1D4ED8"
        />
        <path d="M 34 31 L 48 13 Q 51 10 59 10 L 75 10 L 75 31 Z" fill="#EFF6FF" />
        <path d="M 81 10 L 93 10 Q 101 10 109 17 L 126 31 L 81 31 Z" fill="#EFF6FF" />
        <rect x="165" y="42" width="10" height="7" rx="3" fill="#FDE047" />
        <circle cx="42" cy="68" r="16" fill="#000000" />
        <circle cx="42" cy="68" r="8" fill="#E2E8F0" />
        <circle cx="140" cy="68" r="16" fill="#000000" />
        <circle cx="140" cy="68" r="8" fill="#E2E8F0" />
      </g>

      {/* Lead Car (right, inline side-view facing right, black with red taillight) */}
      <g transform="translate(274, 188)">
        <path
          d="M 6 62 L 4 44 Q 4 35 13 33 L 25 31 L 43 10 Q 48 5 60 5 L 95 5 Q 106 5 115 14 L 136 32 L 166 36 Q 176 38 176 49 L 175 62 Q 175 68 168 68 L 11 68 Q 6 68 6 62 Z"
          fill="#000000"
        />
        <path d="M 34 31 L 48 13 Q 51 10 59 10 L 75 10 L 75 31 Z" fill="#E2E8F0" />
        <path d="M 81 10 L 93 10 Q 101 10 109 17 L 126 31 L 81 31 Z" fill="#E2E8F0" />
        <rect x="4" y="40" width="10" height="11" rx="3" fill="#EF4444" />
        <circle cx="42" cy="68" r="16" fill="#000000" stroke="#64748B" strokeWidth="2" />
        <circle cx="42" cy="68" r="8" fill="#E2E8F0" />
        <circle cx="140" cy="68" r="16" fill="#000000" stroke="#64748B" strokeWidth="2" />
        <circle cx="140" cy="68" r="8" fill="#E2E8F0" />
      </g>

      {/* Single word VehicleClosureRate at the bottom (blue + black) */}
      <text
        x="256"
        y="356"
        textAnchor="middle"
        fontFamily="'Plus Jakarta Sans', 'DejaVu Sans', Arial, sans-serif"
        fontWeight="800"
        fontSize="40"
        letterSpacing="-0.7"
      >
        <tspan fill="#1D4ED8">VehicleClosure</tspan>
        <tspan fill="#000000">Rate</tspan>
      </text>
    </svg>
  );
};
