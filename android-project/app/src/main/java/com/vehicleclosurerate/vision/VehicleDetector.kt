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
 *
 * Initializes lazily on the background analysis thread with the CPU/XNNPACK delegate
 * to avoid OpenGL/OpenCL thread-affinity crashes and vendor GPU driver issues.
 */
class VehicleDetector(
    private val context: Context,
    private val modelAssetPath: String = "efficientdet_lite0.tflite",
    private val scoreThreshold: Float = 0.35f,
    private val maxResults: Int = 8
) : Closeable {

    private var detector: ObjectDetector? = null
    @Volatile
    private var initialized = false

    @Volatile
    var initErrorMessage: String? = null
        private set

    private fun ensureInitialized(): ObjectDetector? {
        if (initialized) return detector
        initialized = true
        detector = try {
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

            ObjectDetector.createFromOptions(context.applicationContext, options)
        } catch (e: Throwable) {
            initErrorMessage = e.localizedMessage ?: e.javaClass.simpleName
            null
        }
        return detector
    }

    data class DetectionFrameResult(
        val detections: List<VehicleDetection>,
        val uprightWidth: Int,
        val uprightHeight: Int,
        val errorMessage: String? = null
    )

    fun detectInMemory(bitmap: Bitmap, rotationDegrees: Int): DetectionFrameResult {
        val uprightWidth = (if (rotationDegrees == 90 || rotationDegrees == 270) bitmap.height else bitmap.width).coerceAtLeast(1)
        val uprightHeight = (if (rotationDegrees == 90 || rotationDegrees == 270) bitmap.width else bitmap.height).coerceAtLeast(1)

        val activeDetector = ensureInitialized() ?: return DetectionFrameResult(
            detections = emptyList(),
            uprightWidth = uprightWidth,
            uprightHeight = uprightHeight,
            errorMessage = initErrorMessage
        )

        return try {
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

            DetectionFrameResult(
                detections = detections,
                uprightWidth = uprightWidth,
                uprightHeight = uprightHeight
            )
        } catch (e: Throwable) {
            val msg = e.localizedMessage ?: e.javaClass.simpleName
            initErrorMessage = msg
            DetectionFrameResult(
                detections = emptyList(),
                uprightWidth = uprightWidth,
                uprightHeight = uprightHeight,
                errorMessage = msg
            )
        }
    }

    override fun close() {
        try {
            detector?.close()
        } catch (_: Throwable) {
        }
        detector = null
    }
}
