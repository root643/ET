package com.example.et

/**
 * Utilidades de procesamiento de señal para la captura PPG.
 */
object SignalUtils {

    /**
     * Interpola linealmente una lista de datos a un tamaño deseado.
     *
     * La cámara del móvil captura a ~30 FPS, produciendo ~300 puntos en 10 segundos.
     * El modelo T-CAMU está entrenado con señales de 1000 puntos (VitalDB a 100 Hz).
     * Esta función "estira" los 300 puntos a 1000 mediante interpolación lineal.
     *
     * @param datosOriginales Lista de valores float capturados del canal rojo
     * @param tamanoDeseado Número de puntos de salida (por defecto 1000 para T-CAMU)
     * @return FloatArray interpolado al tamaño deseado
     */
    fun interpolarOnda(datosOriginales: List<Float>, tamanoDeseado: Int = 1000): FloatArray {
        if (datosOriginales.isEmpty()) return FloatArray(tamanoDeseado)
        if (datosOriginales.size == 1) return FloatArray(tamanoDeseado) { datosOriginales[0] }

        val resultado = FloatArray(tamanoDeseado)
        val ratio = (datosOriginales.size - 1).toFloat() / (tamanoDeseado - 1)

        for (i in 0 until tamanoDeseado) {
            val posicionVirtual = i * ratio
            val indiceInferior = posicionVirtual.toInt()
            val indiceSuperior = minOf(indiceInferior + 1, datosOriginales.size - 1)
            val peso = posicionVirtual - indiceInferior

            // Interpolación lineal entre dos puntos vecinos
            val valor = datosOriginales[indiceInferior] * (1 - peso) + datosOriginales[indiceSuperior] * peso
            resultado[i] = valor
        }
        return resultado
    }
}
