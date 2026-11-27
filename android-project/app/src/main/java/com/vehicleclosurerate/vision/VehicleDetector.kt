package com.vehicleclosurerate.vision

import android.content.Context
import android.graphics.Bitmap
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.core.Delegate
import com.google.mediapipe.tasks.vision.core.ImageProcessingOptions
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.objectdetector.ObjectDetector
import com.vehicleclosurerate.tracking.NormRect
import com.vehicleclosurerate.tracking.VehicleDetection
import java.io.Closeable

/**
 * On-device MediaPipe ObjectDetector wrapper running synchronously in RAM
 * on live CameraX ImageAnalysis frames without writing any files to storage.
 */
class VehicleDetector(
    context: Context,
    modelAssetPath: String = "efficientdet_lite0.tflite",
    scoreThreshold: Float = 0.35f,
    maxResults: Int = 8
) : Closeable {

    private val detector: ObjectDetector?

    var initErrorMessage: String? = null
        private set

    init {
        detector = try {
            val baseOptions = BaseOptions.builder()
                .setModelAssetPath(modelAssetPath)
                .setDelegate(Delegate.GPU)
                .build()

            val options = ObjectDetector.ObjectDetectorOptions.builder()
                .setBaseOptions(baseOptions)
                .setRunningMode(RunningMode.IMAGE)
                .setScoreThreshold(scoreThreshold)
                .setMaxResults(maxResults)
                .setCategoryAllowlist(listOf("car", "truck", "bus", "motorcycle"))
                .build()

            ObjectDetector.createFromOptions(context, options)
        } catch (_: Throwable) {
            // Fallback to CPU delegate if GPU delegate is unavailable on device
            try {
                val cpuBaseOptions = BaseOptions.builder()
                    .setModelAssetPath(modelAssetPath)
                    .setDelegate(Delegate.CPU)
                    .build()

                val options = ObjectDetector.ObjectDetectorOptions.builder()
                    .setBaseOptions(cpuBaseOptions)
                    .setRunningMode(RunningMode.IMAGE)
                    .setScoreThreshold(scoreThreshold)
                    .setMaxResults(maxResults)
                    .setCategoryAllowlist(listOf("car", "truck", "bus", "motorcycle"))
                    .build()

                ObjectDetector.createFromOptions(context, options)
            } catch (e: Throwable) {
                initErrorMessage = e.localizedMessage ?: "Unable to initialize ObjectDetector"
                null
            }
        }
    }

    data class DetectionFrameResult(
        val detections: List<VehicleDetection>,
        val uprightWidth: Int,
        val uprightHeight: Int
    )

    fun detectInMemory(bitmap: Bitmap, rotationDegrees: Int): DetectionFrameResult {
        val uprightWidth = if (rotationDegrees == 90 || rotationDegrees == 270) bitmap.height else bitmap.width
        val uprightHeight = if (rotationDegrees == 90 || rotationDegrees == 270) bitmap.width else bitmap.height

        val activeDetector = detector ?: return DetectionFrameResult(
            detections = emptyList(),
            uprightWidth = uprightWidth,
            uprightHeight = uprightHeight
        )

        val mpImage = BitmapImageBuilder(bitmap).build()
        val processingOptions = ImageProcessingOptions.builder()
            .setRotationDegrees(rotationDegrees)
            .build()

        val result = activeDetector.detect(mpImage, processingOptions)
        val detections = result.detections().mapNotNull { detection ->
            val topCategory = detection.categories().maxByOrNull { it.score() } ?: return@mapNotNull null
            val box = detection.boundingBox()
            val normalizedRect = NormRect(
                left = (box.left / uprightWidth.toFloat()).coerceIn(0f, 1f),
                top = (box.top / uprightHeight.toFloat()).coerceIn(0f, 1f),
                right = (box.right / uprightWidth.toFloat()).coerceIn(0f, 1f),
                bottom = (box.bottom / uprightHeight.toFloat()).coerceIn(0f, 1f)
            )
            if (normalizedRect.width() <= 0f || normalizedRect.height() <= 0f) {
                return@mapNotNull null
            }
            VehicleDetection(
                boundingBox = normalizedRect,
                confidence = topCategory.score(),
                label = topCategory.categoryName()
            )
        }

        return DetectionFrameResult(
            detections = detections,
            uprightWidth = uprightWidth,
            uprightHeight = uprightHeight
        )
    }

    override fun close() {
        detector?.close()
    }
}
