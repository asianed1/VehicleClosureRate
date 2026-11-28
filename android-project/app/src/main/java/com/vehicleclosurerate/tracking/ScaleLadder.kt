package com.vehicleclosurerate.tracking

import kotlin.math.hypot
import kotlin.math.sqrt

/**
 * 10-rung logarithmically/geometrically spaced scale ladder (~1.31x step ratio)
 * spanning 0.06 to 0.68 of the normalized frame diagonal.
 *
 * Rungs 1..5 (Farthest..Medium) represent the Far Caution band.
 * Rungs 6..10 (Near..Closest) represent the Near Imminent-Collision band.
 */
data class ScaleRung(
    val number: Int,
    val label: String,
    val minNormalizedDiagonal: Float,
    val isImminentZone: Boolean
)

object ScaleLadder {
    private val SQRT_2 = sqrt(2f)

    val rungs: List<ScaleRung> = listOf(
        ScaleRung(number = 1, label = "Farthest", minNormalizedDiagonal = 0.060f, isImminentZone = false),
        ScaleRung(number = 2, label = "Far", minNormalizedDiagonal = 0.079f, isImminentZone = false),
        ScaleRung(number = 3, label = "Far+", minNormalizedDiagonal = 0.103f, isImminentZone = false),
        ScaleRung(number = 4, label = "Med-Far", minNormalizedDiagonal = 0.135f, isImminentZone = false),
        ScaleRung(number = 5, label = "Medium", minNormalizedDiagonal = 0.177f, isImminentZone = false),
        ScaleRung(number = 6, label = "Near", minNormalizedDiagonal = 0.232f, isImminentZone = true),
        ScaleRung(number = 7, label = "Near+", minNormalizedDiagonal = 0.304f, isImminentZone = true),
        ScaleRung(number = 8, label = "Very Near", minNormalizedDiagonal = 0.398f, isImminentZone = true),
        ScaleRung(number = 9, label = "Critical", minNormalizedDiagonal = 0.521f, isImminentZone = true),
        ScaleRung(number = 10, label = "Closest", minNormalizedDiagonal = 0.680f, isImminentZone = true)
    )

    /**
     * Computes scale-invariant bounding-box diagonal normalized to the frame diagonal.
     * Inputs [normWidth] and [normHeight] are already in [0f, 1f] relative to frame size.
     */
    fun normalizedDiagonal(normWidth: Float, normHeight: Float): Float {
        return hypot(normWidth.coerceAtLeast(0f), normHeight.coerceAtLeast(0f)) / SQRT_2
    }

    /**
     * Returns the zero-based rung index (-1 if smaller than Rung 1 "Farthest", 0..9 for Rungs 1..10).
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

    fun isImminentProximity(rungIndex: Int): Boolean {
        return rungIndex in rungs.indices && rungs[rungIndex].isImminentZone
    }

    fun labelForIndex(index: Int): String {
        return if (index in rungs.indices) {
            "R${rungs[index].number} ${rungs[index].label}"
        } else {
            "Below R1"
        }
    }
}
