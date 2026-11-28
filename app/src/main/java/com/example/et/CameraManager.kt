package com.example.et

import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.util.Log
import androidx.camera.camera2.interop.Camera2Interop
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner

/**
 * Estados de la captura PPG.
 */
enum class CapturePhase {
    STABILIZING,
    RECORDING,
    COMPLETE
}

/** Token para cancelar una sesión de captura en curso. */
class CaptureToken {
    @Volatile var cancelled: Boolean = false
}

/**
 * Gestiona el ciclo de vida de CameraX para captura PPG.
 *
 * Usa Preview + ImageAnalysis juntos:
 * - Preview: muestra la imagen de la cámara en el círculo (el usuario ve su dedo)
 * - ImageAnalysis: extrae la luminancia frame a frame para la señal PPG
 *
 * @param previewView Vista donde se renderiza la preview (dentro del círculo de la UI)
 */
fun iniciarCamara(
    context: Context,
    lifecycleOwner: LifecycleOwner,
    previewView: PreviewView,
    stabilizationSeconds: Int = 5,
    targetSeconds: Int = 10,
    cancelToken: CaptureToken = CaptureToken(),
    onStabilizationSample: (SensorData) -> Unit,
    onStabilizationProgress: (remainingSeconds: Int) -> Unit,
    onPhaseChanged: (CapturePhase) -> Unit,
    onRecordingSample: (SensorData, remainingSeconds: Int) -> Unit,
    onRecordingComplete: (List<SensorData>) -> Unit
) {
    val cameraProviderFuture = ProcessCameraProvider.getInstance(context)

    cameraProviderFuture.addListener({
        val cameraProvider: ProcessCameraProvider
        try {
            cameraProvider = cameraProviderFuture.get()
        } catch (e: Exception) {
            Log.e("ET-PPG", "Error obteniendo CameraProvider", e)
            return@addListener
        }

        // 1. Preview — muestra la imagen en el círculo de la UI
        val preview = Preview.Builder().build().also {
            it.surfaceProvider = previewView.surfaceProvider
        }

        // 2. ImageAnalysis — extrae señal PPG frame a frame
        // Resolución mínima: a mayor resolución menor FPS garantizado.
        // 320×240 garantiza 60 FPS en todos los Samsung modernos en modo ImageAnalysis.
        val imageAnalysisBuilder = ImageAnalysis.Builder()
            .setTargetResolution(android.util.Size(320, 240))
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)

        val extender = Camera2Interop.Extender(imageAnalysisBuilder)

        // ── Verificar si el sensor soporta control manual (FULL o LEVEL_3) ────────
        val cameraManager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val backCameraId = cameraManager.cameraIdList.firstOrNull { id ->
            cameraManager.getCameraCharacteristics(id)
                .get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
        }
        val hwLevel = backCameraId?.let {
            cameraManager.getCameraCharacteristics(it)
                .get(CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL)
        } ?: CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_LEGACY

        val supportsManualSensor = hwLevel != CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_LEGACY
                && hwLevel != CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_LIMITED

        if (supportsManualSensor) {
            // ── Modo 60 FPS total: AE OFF + exposición fija ─────────────────────
            // Con dedo+flash la escena es muy brillante (roja, estable).
            // Exposición 8 ms → deja margen para frame duration de 16.67 ms (60 FPS).
            // ISO 600 → suficiente señal sin saturar con flash encendido.
            extender.setCaptureRequestOption(
                CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE,
                android.util.Range(60, 60)
            )
            extender.setCaptureRequestOption(
                CaptureRequest.CONTROL_AE_MODE,
                CaptureRequest.CONTROL_AE_MODE_OFF
            )
            extender.setCaptureRequestOption(
                CaptureRequest.SENSOR_EXPOSURE_TIME,
                8_000_000L          // 8 ms  (max para 60 FPS: 16.67 ms)
            )
            extender.setCaptureRequestOption(
                CaptureRequest.SENSOR_SENSITIVITY,
                600                 // ISO 600
            )
            Log.d("ET-PPG", "Modo 60 FPS: AE OFF, exp=8ms, ISO=600 (hwLevel=$hwLevel)")
        } else {
            // ── Fallback para sensores LEGACY/LIMITED: AE libre, FPS [60,60] ────
            // El AE puede no alcanzar 60 FPS si necesita más luz, pero lo intentamos.
            extender.setCaptureRequestOption(
                CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE,
                android.util.Range(60, 60)
            )
            Log.d("ET-PPG", "Fallback 60 FPS: AE ON, FPS=[60,60] (hwLevel=$hwLevel)")
        }

        
        val imageAnalysis = imageAnalysisBuilder.build()

        var phaseStartTimeMs = 0L
        val bufferOndas = mutableListOf<SensorData>()
        var currentPhase = CapturePhase.STABILIZING
        var finished = false

        onPhaseChanged(CapturePhase.STABILIZING)

        imageAnalysis.setAnalyzer(ContextCompat.getMainExecutor(context), PpgAnalyzer { sample ->
            if (finished || cancelToken.cancelled) {
                if (cancelToken.cancelled && !finished) {
                    finished = true
                    cameraProvider.unbindAll()
                }
                return@PpgAnalyzer
            }
            val now = System.currentTimeMillis()

            when (currentPhase) {
                CapturePhase.STABILIZING -> {
                    if (phaseStartTimeMs == 0L) phaseStartTimeMs = now
                    onStabilizationSample(sample)
                    
                    val elapsed = now - phaseStartTimeMs
                    val remainingMs = (stabilizationSeconds * 1000L) - elapsed
                    onStabilizationProgress(kotlin.math.max(1, (remainingMs / 1000).toInt() + 1))
                    
                    if (remainingMs <= 0) {
                        currentPhase = CapturePhase.RECORDING
                        phaseStartTimeMs = 0L
                        onPhaseChanged(CapturePhase.RECORDING)
                        Log.d("ET-PPG", "Estabilización completa. Iniciando grabación.")
                    }
                }
                CapturePhase.RECORDING -> {
                    if (phaseStartTimeMs == 0L) phaseStartTimeMs = now
                    bufferOndas.add(sample)
                    
                    val elapsed = now - phaseStartTimeMs
                    val remainingMs = (targetSeconds * 1000L) - elapsed
                    val remainingSecs = kotlin.math.max(0, (remainingMs / 1000).toInt() + 1)
                    
                    onRecordingSample(sample, remainingSecs)
                    
                    if (remainingMs <= 0) {
                        finished = true
                        currentPhase = CapturePhase.COMPLETE
                        onPhaseChanged(CapturePhase.COMPLETE)
                        cameraProvider.unbindAll()
                        onRecordingComplete(bufferOndas.toList())
                    }
                }
                CapturePhase.COMPLETE -> { /* noop */ }
            }
        })

        try {
            cameraProvider.unbindAll()

            // Enlazar Preview + ImageAnalysis juntos
            val camera = cameraProvider.bindToLifecycle(
                lifecycleOwner,
                CameraSelector.DEFAULT_BACK_CAMERA,
                preview,
                imageAnalysis
            )

            // Encender el flash
            if (camera.cameraInfo.hasFlashUnit()) {
                camera.cameraControl.enableTorch(true)
            }

            Log.d("ET-PPG", "Cámara + flash iniciados con preview.")

        } catch (exc: Exception) {
            Log.e("ET-PPG", "Error al iniciar la cámara", exc)
        }

    }, ContextCompat.getMainExecutor(context))
}
