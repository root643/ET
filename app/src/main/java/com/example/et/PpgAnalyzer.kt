package com.example.et

import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy

/**
 * Analizador PPG: extrae luminancia del plano Y (YUV_420_888) de cada frame.
 *
 * Con el dedo cubriendo la cámara y el flash encendido, la escena es
 * prácticamente monocromática roja → el plano Y (luminancia) ≈ canal Rojo.
 *
 * Devuelve SensorData con timestamp en nanosegundos (mismo reloj que el
 * acelerómetro) para poder calcular el PAT (Pulse Arrival Time).
 */
class PpgAnalyzer(private val onSampleExtracted: (SensorData) -> Unit) : ImageAnalysis.Analyzer {

    override fun analyze(image: ImageProxy) {
        try {
            val luminance = extractLuminance(image)
            onSampleExtracted(
                SensorData(
                    value = luminance,
                    timestampNano = image.imageInfo.timestamp
                )
            )
        } finally {
            image.close()
        }
    }

    /**
     * Media del plano Y muestreando cada 8 píxeles para equilibrar
     * precisión y rendimiento a 30 FPS.
     */
    private fun extractLuminance(image: ImageProxy): Float {
        val yPlane = image.planes[0]
        val buffer = yPlane.buffer
        val rowStride = yPlane.rowStride
        val width = image.width
        val height = image.height

        if (width == 0 || height == 0) return 0f

        var totalLuminance = 0L
        var count = 0

        for (row in 0 until height step 8) {
            val rowOffset = row * rowStride
            for (col in 0 until width step 8) {
                val index = rowOffset + col
                if (index < buffer.capacity()) {
                    val y = buffer.get(index).toInt() and 0xFF
                    totalLuminance += y
                    count++
                }
            }
        }

        return if (count > 0) totalLuminance.toFloat() / count else 0f
    }
}
