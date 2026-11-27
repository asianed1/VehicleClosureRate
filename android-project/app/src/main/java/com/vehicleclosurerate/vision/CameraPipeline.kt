package com.vehicleclosurerate.vision

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.util.Size
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import com.vehicleclosurerate.tracking.CorridorClosureTracker
import com.vehicleclosurerate.tracking.TrackerSnapshot
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Zero-storage CameraX pipeline binding Preview + ImageAnalysis (STRATEGY_KEEP_ONLY_LATEST).
 * All frames stay strictly in RAM using reusable RGBA_8888 buffers; no video or image files
 * are ever written to storage.
 */
class CameraPipeline(
    private val context: Context,
    private val tracker: CorridorClosureTracker,
    private val onFrameTracked: (
        snapshot: TrackerSnapshot,
        uprightWidth: Int,
        uprightHeight: Int,
        isNightActive: Boolean
    ) -> Unit,
    private val onDetectorError: (String?) -> Unit
) {
    private val analysisExecutor: ExecutorService = Executors.newSingleThreadExecutor()
    private val detector = VehicleDetector(context)
    private val nightDetector = NightTaillightDetector()
    private val isPaused = AtomicBoolean(false)
    private val nightMode = AtomicReference(NightTaillightDetector.NightMode.AUTO)

    private var cameraProvider: ProcessCameraProvider? = null
    private var reusableBitmap: Bitmap? = null
    private var reusableUprightBitmap: Bitmap? = null
    private val rotateMatrix = Matrix()

    private val mainExecutor = ContextCompat.getMainExecutor(context)

    init {
        onDetectorError(detector.initErrorMessage)
    }

    fun setPaused(paused: Boolean) {
        isPaused.set(paused)
    }

    fun setNightMode(mode: NightTaillightDetector.NightMode) {
        nightMode.set(mode)
    }

    fun bind(lifecycleOwner: LifecycleOwner, previewView: PreviewView) {
        val providerFuture = ProcessCameraProvider.getInstance(context)
        providerFuture.addListener({
            try {
                val provider = providerFuture.get()
                cameraProvider = provider

                val preview = Preview.Builder()
                    .build()
                    .also { it.surfaceProvider = previewView.surfaceProvider }

                val resolutionSelector = ResolutionSelector.Builder()
                    .setResolutionStrategy(
                        ResolutionStrategy(
                            Size(1280, 720),
                            ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER
                        )
                    )
                    .build()

                val imageAnalysis = ImageAnalysis.Builder()
                    .setResolutionSelector(resolutionSelector)
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                    .build()

                imageAnalysis.setAnalyzer(analysisExecutor) { imageProxy ->
                    analyzeFrameInMemory(imageProxy)
                }

                provider.unbindAll()
                provider.bindToLifecycle(
                    lifecycleOwner,
                    CameraSelector.DEFAULT_BACK_CAMERA,
                    preview,
                    imageAnalysis
                )
            } catch (e: Throwable) {
                onDetectorError(e.localizedMessage ?: "Camera initialization failed")
            }
        }, mainExecutor)
    }

    private fun analyzeFrameInMemory(imageProxy: ImageProxy) {
        try {
            if (isPaused.get()) {
                return
            }

            val width = imageProxy.width
            val height = imageProxy.height
            val bitmap = copyRgbaProxyToReusableBitmap(imageProxy, width, height)

            val rotationDegrees = imageProxy.imageInfo.rotationDegrees
            val timestampNs = imageProxy.imageInfo.timestamp

            val detectionResult = detector.detectInMemory(bitmap, rotationDegrees)
            val uprightBitmap = ensureUprightBitmap(
                source = bitmap,
                rotationDegrees = rotationDegrees,
                uprightW = detectionResult.uprightWidth,
                uprightH = detectionResult.uprightHeight
            )
            val nightAnalysis = nightDetector.fuseWithDetections(
                uprightBitmap = uprightBitmap,
                mediaPipeDetections = detectionResult.detections,
                mode = nightMode.get()
            )
            val snapshot = tracker.processFrame(
                detections = nightAnalysis.fusedDetections,
                timestampNs = timestampNs
            )

            mainExecutor.execute {
                onFrameTracked(
                    snapshot,
                    detectionResult.uprightWidth,
                    detectionResult.uprightHeight,
                    nightAnalysis.isNightActive
                )
            }
        } finally {
            imageProxy.close()
        }
    }

    private fun copyRgbaProxyToReusableBitmap(
        imageProxy: ImageProxy,
        width: Int,
        height: Int
    ): Bitmap {
        val bitmap = ensureReusableBitmap(width, height)
        val plane = imageProxy.planes[0]
        val buffer = plane.buffer
        buffer.rewind()

        val pixelStride = plane.pixelStride
        val rowStride = plane.rowStride
        val expectedRowBytes = width * pixelStride

        if (rowStride == expectedRowBytes) {
            bitmap.copyPixelsFromBuffer(buffer)
        } else {
            val rowBitmap = ensureRowBuffer(expectedRowBytes)
            val packed = ensurePackedBuffer(expectedRowBytes * height)
            for (row in 0 until height) {
                buffer.position(row * rowStride)
                buffer.get(rowBitmap, 0, expectedRowBytes)
                System.arraycopy(rowBitmap, 0, packed, row * expectedRowBytes, expectedRowBytes)
            }
            bitmap.copyPixelsFromBuffer(java.nio.ByteBuffer.wrap(packed))
        }
        return bitmap
    }

    private var rowBuffer: ByteArray? = null
    private var packedBuffer: ByteArray? = null

    private fun ensureRowBuffer(size: Int): ByteArray {
        val existing = rowBuffer
        if (existing != null && existing.size == size) return existing
        return ByteArray(size).also { rowBuffer = it }
    }

    private fun ensurePackedBuffer(size: Int): ByteArray {
        val existing = packedBuffer
        if (existing != null && existing.size == size) return existing
        return ByteArray(size).also { packedBuffer = it }
    }

    private fun ensureReusableBitmap(width: Int, height: Int): Bitmap {
        val existing = reusableBitmap
        if (existing != null && existing.width == width && existing.height == height) {
            return existing
        }
        existing?.recycle()
        return Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also {
            reusableBitmap = it
        }
    }

    private fun ensureUprightBitmap(
        source: Bitmap,
        rotationDegrees: Int,
        uprightW: Int,
        uprightH: Int
    ): Bitmap {
        if (rotationDegrees == 0) return source
        val existing = reusableUprightBitmap
        val target = if (existing != null && existing.width == uprightW && existing.height == uprightH) {
            existing
        } else {
            existing?.recycle()
            Bitmap.createBitmap(uprightW, uprightH, Bitmap.Config.ARGB_8888).also {
                reusableUprightBitmap = it
            }
        }
        val canvas = Canvas(target)
        rotateMatrix.reset()
        rotateMatrix.postTranslate(-source.width * 0.5f, -source.height * 0.5f)
        rotateMatrix.postRotate(rotationDegrees.toFloat())
        rotateMatrix.postTranslate(uprightW * 0.5f, uprightH * 0.5f)
        canvas.drawBitmap(source, rotateMatrix, null)
        return target
    }

    fun release() {
        try {
            cameraProvider?.unbindAll()
        } catch (_: Throwable) {
        }
        analysisExecutor.shutdownNow()
        try {
            analysisExecutor.awaitTermination(350, TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
        }
        detector.close()
        reusableBitmap = null
        reusableUprightBitmap = null
    }
}
