package com.vehicleclosurerate.tracking

import kotlin.math.hypot
import kotlin.math.sqrt

/**
 * 6-rung logarithmically/geometrically spaced scale ladder (~1.6x step ratio)
 * accounting for perspective expansion of vehicles approaching in the lane.
 */
data class ScaleRung(
    val number: Int,
    val label: String,
    val minNormalizedDiagonal: Float
)

object ScaleLadder {
    private val SQRT_2 = sqrt(2f)

    val rungs: List<ScaleRung> = listOf(
        ScaleRung(number = 1, label = "Farthest", minNormalizedDiagonal = 0.06f),
        ScaleRung(number = 2, label = "Far", minNormalizedDiagonal = 0.10f),
        ScaleRung(number = 3, label = "Medium", minNormalizedDiagonal = 0.16f),
        ScaleRung(number = 4, label = "Near", minNormalizedDiagonal = 0.26f),
        ScaleRung(number = 5, label = "Very Near", minNormalizedDiagonal = 0.42f),
        ScaleRung(number = 6, label = "Closest", minNormalizedDiagonal = 0.68f)
    )

    /**
     * Computes scale-invariant bounding-box diagonal normalized to the frame diagonal.
     * Inputs [normWidth] and [normHeight] are already in [0f, 1f] relative to frame size.
     */
    fun normalizedDiagonal(normWidth: Float, normHeight: Float): Float {
        return hypot(normWidth.coerceAtLeast(0f), normHeight.coerceAtLeast(0f)) / SQRT_2
    }

    /**
     * Returns the zero-based rung index (-1 if smaller than Rung 1 "Farthest", 0..5 for Rungs 1..6).
     */
    fun rungIndexForSize(smoothedDiagonal: Float): Int {
        var matchedIndex = -1
        for (i in rungs.indices) {
            if (smoothedDiagonal >= rungs[i].minNormalizedDiagonal) {
                matchedIndex = i
            } else {
                break
            }
        }
        return matchedIndex
    }

    fun labelForIndex(index: Int): String {
        return if (index in rungs.indices) {
            "R${rungs[index].number} ${rungs[index].label}"
        } else {
            "Below R1"
        }
    }
}
