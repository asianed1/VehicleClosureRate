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
import com.vehicleclosurerate.tracking.TrackBoxState
import com.vehicleclosurerate.tracking.TrackedVehicle
import kotlin.math.max

/**
 * Renders the live ADAS overlay directly atop CameraX PreviewView:
 * - Subtle vertical corridor boundary guides
 * - 3-pixel stroke bounding boxes (green normal, red on rung boundary crossing or fast-closure alert,
 *   muted gray for off-corridor vehicles)
 * - Track ID + current scale rung label near each box
 * - Pulsing red screen perimeter border during active alarms
 */
@Composable
fun HudOverlayCanvas(
    tracks: List<TrackedVehicle>,
    frameWidth: Int,
    frameHeight: Int,
    corridorHalfWidth: Float,
    isAlarmActive: Boolean,
    modifier: Modifier = Modifier
) {
    val infiniteTransition = rememberInfiniteTransition(label = "alarmBorderPulse")
    val pulseAlpha by infiniteTransition.animateFloat(
        initialValue = 0.35f,
        targetValue = 0.95f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 240),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulseAlpha"
    )

    val labelTextPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = 34f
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

        // 1. Subtle vertical center-corridor boundary guides
        val leftGuideX = mapX((0.5f - corridorHalfWidth).coerceIn(0f, 1f))
        val rightGuideX = mapX((0.5f + corridorHalfWidth).coerceIn(0f, 1f))
        val centerX = mapX(0.5f)

        val dashEffect = PathEffect.dashPathEffect(floatArrayOf(18f, 14f), 0f)
        val guideColor = if (isAlarmActive) Color(0xAAEF4444) else Color(0x88E2E8F0)

        drawLine(
            color = guideColor,
            start = Offset(leftGuideX, 0f),
            end = Offset(leftGuideX, canvasH),
            strokeWidth = 2f,
            pathEffect = dashEffect
        )
        drawLine(
            color = guideColor,
            start = Offset(rightGuideX, 0f),
            end = Offset(rightGuideX, canvasH),
            strokeWidth = 2f,
            pathEffect = dashEffect
        )
        drawLine(
            color = Color(0x3894A3B8),
            start = Offset(centerX, canvasH * 0.35f),
            end = Offset(centerX, canvasH * 0.65f),
            strokeWidth = 1.5f
        )

        // 2. Detected vehicle bounding boxes (exact 3-pixel stroke width)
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
                TrackBoxState.ALARM -> Color(0xFFEF4444) // Red on rung crossing or fast-closure alert
                TrackBoxState.OFF_CORRIDOR -> Color(0x6E94A3B8) // Muted off-center vehicle
            }

            drawRect(
                color = boxColor,
                topLeft = Offset(left, top),
                size = Size(boxW, boxH),
                style = Stroke(width = 3f)
            )

            val labelText = if (track.inCorridor) {
                "#${track.trackId} · ${track.rungLabel}"
            } else {
                "#${track.trackId} · Off-Lane"
            }

            labelTextPaint.color = if (track.inCorridor) {
                android.graphics.Color.WHITE
            } else {
                android.graphics.Color.argb(175, 203, 213, 225)
            }
            labelBgPaint.color = when (track.boxState) {
                TrackBoxState.NORMAL -> android.graphics.Color.argb(200, 21, 128, 61)
                TrackBoxState.BOUNDARY_CROSSING,
                TrackBoxState.ALARM -> android.graphics.Color.argb(230, 185, 28, 28)
                TrackBoxState.OFF_CORRIDOR -> android.graphics.Color.argb(120, 15, 23, 42)
            }

            val textWidth = labelTextPaint.measureText(labelText)
            val padX = 12f
            val pillH = 42f
            val labelTop = (top - pillH - 6f).coerceAtLeast(8f)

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
                    labelTop + pillH - 11f,
                    labelTextPaint
                )
            }
        }

        // 3. Flashing red border around screen when fast-closure alarm is active
        if (isAlarmActive) {
            val borderStroke = 16f
            drawRect(
                color = Color(0xFFEF4444).copy(alpha = pulseAlpha),
                topLeft = Offset(borderStroke * 0.5f, borderStroke * 0.5f),
                size = Size(canvasW - borderStroke, canvasH - borderStroke),
                style = Stroke(width = borderStroke)
            )
        }
    }
}
