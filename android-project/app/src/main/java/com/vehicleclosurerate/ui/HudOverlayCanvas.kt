package com.vehicleclosurerate.ui

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.unit.dp
import com.vehicleclosurerate.tracking.ScaleLadder
import com.vehicleclosurerate.tracking.TrackBoxState
import com.vehicleclosurerate.tracking.TrackedVehicle
import kotlin.math.max

/**
 * Renders the live ADAS overlay directly atop horizontal CameraX PreviewView:
 * - High-contrast 3x-thick strokes (12.dp normal, 14.dp crossing, 16.5.dp alarm)
 * - Concentric 10-rung logarithmic scale ladder frames inside the active corridor
 * - Thick vertical corridor boundary guides (7.5.dp)
 * - Detected car bounding boxes (green normal, red on rung crossing or alarm, muted gray off-corridor)
 * - Track ID + current scale rung label near each box
 * - Pulsing thick red screen perimeter border (14.dp) during active alarms
 */
@Composable
fun HudOverlayCanvas(
    tracks: List<TrackedVehicle>,
    frameWidth: Int,
    frameHeight: Int,
    corridorHalfWidth: Float,
    activeCorridorRungIndex: Int,
    activeCorridorBoxState: TrackBoxState?,
    isAlarmActive: Boolean,
    modifier: Modifier = Modifier
) {
    val infiniteTransition = rememberInfiniteTransition(label = "alarmBorderPulse")
    val pulseAlpha by infiniteTransition.animateFloat(
        initialValue = 0.40f,
        targetValue = 0.98f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 220),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulseAlpha"
    )

    val labelTextPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = 36f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        }
    }
    val labelBgPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
        }
    }

    Canvas(modifier = modifier.fillMaxSize()) {
        val canvasW = size.width
        val canvasH = size.height
        val srcW = frameWidth.coerceAtLeast(1).toFloat()
        val srcH = frameHeight.coerceAtLeast(1).toFloat()

        // Match PreviewView.ScaleType.FILL_CENTER projection
        val scale = max(canvasW / srcW, canvasH / srcH)
        val scaledW = srcW * scale
        val scaledH = srcH * scale
        val offsetX = (canvasW - scaledW) * 0.5f
        val offsetY = (canvasH - scaledH) * 0.5f

        fun mapX(normX: Float): Float = offsetX + normX * scaledW
        fun mapY(normY: Float): Float = offsetY + normY * scaledH

        val boxStrokeNormal = 12.dp.toPx()
        val boxStrokeCrossing = 14.dp.toPx()
        val boxStrokeAlarm = 16.5.dp.toPx()
        val corridorStroke = 7.5.dp.toPx()
        val ladderStroke = 6.5.dp.toPx()
        val ladderActiveStroke = 10.5.dp.toPx()

        // 1. High-visibility vertical center-corridor boundary guides
        val leftGuideX = mapX((0.5f - corridorHalfWidth).coerceIn(0f, 1f))
        val rightGuideX = mapX((0.5f + corridorHalfWidth).coerceIn(0f, 1f))
        val centerX = mapX(0.5f)
        val centerY = mapY(0.50f)

        val dashEffect = PathEffect.dashPathEffect(floatArrayOf(36f, 24f), 0f)
        val guideColor = if (isAlarmActive) Color(0xE6EF4444) else Color(0xBBE2E8F0)

        drawLine(
            color = guideColor,
            start = Offset(leftGuideX, 0f),
            end = Offset(leftGuideX, canvasH),
            strokeWidth = corridorStroke,
            pathEffect = dashEffect
        )
        drawLine(
            color = guideColor,
            start = Offset(rightGuideX, 0f),
            end = Offset(rightGuideX, canvasH),
            strokeWidth = corridorStroke,
            pathEffect = dashEffect
        )

        // 2. Concentric 10-rung logarithmic reference ladder centered on the lane
        val isBreakingOrAlarm = activeCorridorBoxState == TrackBoxState.BOUNDARY_CROSSING ||
            activeCorridorBoxState == TrackBoxState.ALARM ||
            isAlarmActive
        for (i in ScaleLadder.rungs.indices) {
            val rung = ScaleLadder.rungs[i]
            val diagPx = rung.minNormalizedDiagonal * kotlin.math.hypot(scaledW, scaledH)
            // Use 1.32:1 rear vehicle aspect ratio for concentric reference frames
            val rH = diagPx * 0.604f
            val rW = rH * 1.32f
            val rLeft = centerX - rW * 0.5f
            val rTop = centerY - rH * 0.5f

            val isCurrentRung = i == activeCorridorRungIndex
            val ringColor = when {
                isCurrentRung && isBreakingOrAlarm -> Color(0xE6EF4444)
                isCurrentRung -> Color(0xBB22C55E)
                rung.isImminentZone && isAlarmActive -> Color(0x55EF4444)
                rung.isImminentZone -> Color(0x38F59E0B)
                else -> Color(0x3822C55E)
            }
            drawRect(
                color = ringColor,
                topLeft = Offset(rLeft, rTop),
                size = Size(rW, rH),
                style = Stroke(width = if (isCurrentRung) ladderActiveStroke else ladderStroke)
            )
        }

        // 3. Detected vehicle bounding boxes (high-visibility dp-scaled thick stroke)
        for (track in tracks) {
            val left = mapX(track.boundingBox.left)
            val top = mapY(track.boundingBox.top)
            val right = mapX(track.boundingBox.right)
            val bottom = mapY(track.boundingBox.bottom)
            val boxW = (right - left).coerceAtLeast(1f)
            val boxH = (bottom - top).coerceAtLeast(1f)

            val boxColor = when (track.boxState) {
                TrackBoxState.NORMAL -> Color(0xFF22C55E) // Green default inside corridor
                TrackBoxState.BOUNDARY_CROSSING,
                TrackBoxState.ALARM -> Color(0xFFEF4444) // Thick Red on rung crossing or fast-closure alert
                TrackBoxState.OFF_CORRIDOR -> Color(0x8894A3B8) // Muted off-center vehicle
            }

            val strokeWidth = when (track.boxState) {
                TrackBoxState.ALARM -> boxStrokeAlarm
                TrackBoxState.BOUNDARY_CROSSING -> boxStrokeCrossing
                TrackBoxState.NORMAL -> boxStrokeNormal
                TrackBoxState.OFF_CORRIDOR -> corridorStroke
            }

            drawRect(
                color = boxColor,
                topLeft = Offset(left, top),
                size = Size(boxW, boxH),
                style = Stroke(width = strokeWidth)
            )

            val labelText = if (track.inCorridor) {
                "#${track.trackId} · ${track.rungLabel}"
            } else {
                "#${track.trackId} · Off-Lane"
            }

            labelTextPaint.color = if (track.inCorridor) {
                android.graphics.Color.WHITE
            } else {
                android.graphics.Color.argb(185, 203, 213, 225)
            }
            labelBgPaint.color = when (track.boxState) {
                TrackBoxState.NORMAL -> android.graphics.Color.argb(215, 21, 128, 61)
                TrackBoxState.BOUNDARY_CROSSING,
                TrackBoxState.ALARM -> android.graphics.Color.argb(240, 185, 28, 28)
                TrackBoxState.OFF_CORRIDOR -> android.graphics.Color.argb(130, 15, 23, 42)
            }

            val textWidth = labelTextPaint.measureText(labelText)
            val padX = 14f
            val pillH = 44f
            val labelTop = (top - pillH - strokeWidth * 0.5f - 6f).coerceAtLeast(8f)

            drawContext.canvas.nativeCanvas.apply {
                drawRoundRect(
                    left,
                    labelTop,
                    left + textWidth + padX * 2f,
                    labelTop + pillH,
                    8f,
                    8f,
                    labelBgPaint
                )
                drawText(
                    labelText,
                    left + padX,
                    labelTop + pillH - 12f,
                    labelTextPaint
                )
            }
        }

        // 4. Flashing thick red border around screen when fast-closure alarm is active
        if (isAlarmActive) {
            val borderStroke = 14.dp.toPx()
            drawRect(
                color = Color(0xFFEF4444).copy(alpha = pulseAlpha),
                topLeft = Offset(borderStroke * 0.5f, borderStroke * 0.5f),
                size = Size(canvasW - borderStroke, canvasH - borderStroke),
                style = Stroke(width = borderStroke)
            )
        }
    }
}
