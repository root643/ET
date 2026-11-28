package com.example.et

/**
 * Utilidades para análisis de señales biológicas.
 */
object AnalysisUtils {

    /**
     * Detector de picos por ventana deslizante simple.
     *
     * Un punto es pico si supera el umbral y es el máximo de su ventana.
     */
    fun encontrarPicos(
        datos: List<SensorData>,
        ventana: Int,
        umbral: Float
    ): List<SensorData> {
        val picos = mutableListOf<SensorData>()
        for (i in ventana until datos.size - ventana) {
            val actual = datos[i]
            if (actual.value < umbral) continue
            var esPico = true
            for (j in i - ventana..i + ventana) {
                if (datos[j].value > actual.value) { esPico = false; break }
            }
            if (esPico) picos.add(actual)
        }
        return picos
    }

    /**
     * Calcula el Pulse Arrival Time (PAT) en milisegundos.
     *
     * Empareja picos del SCG (impacto cardiaco) con picos del PPG (llegada
     * de la sangre al dedo) dentro de la ventana fisiológica de 100–500 ms.
     *
     * @return PAT medio en ms, o -1f si no se detectaron latidos limpios.
     */
    fun calcularPATManual(
        scgData: List<SensorData>,
        ppgData: List<SensorData>
    ): Float {
        if (scgData.isEmpty() || ppgData.isEmpty()) return -1f

        val picosCorazon = encontrarPicosSCGFiltrados(scgData)
        val picosDedo    = encontrarPicosPPGFiltrados(ppgData, ventana = 5)

        if (picosCorazon.isEmpty() || picosDedo.isEmpty()) return -1f

        val patsCalculados = mutableListOf<Long>()
        for (picoCorazon in picosCorazon) {
            val pulso = picosDedo.firstOrNull { picoDedo ->
                val diff = picoDedo.timestampNano - picoCorazon.timestampNano
                diff in 100_000_000L..500_000_000L
            }
            if (pulso != null) {
                patsCalculados.add(pulso.timestampNano - picoCorazon.timestampNano)
            }
        }

        if (patsCalculados.isEmpty()) return -1f
        return (patsCalculados.average() / 1_000_000.0).toFloat()
    }

    /**
     * Calcula la Frecuencia Cardiaca (LPM o BPM) a partir de los picos.
     * Utiliza la distancia media entre picos (intervalos RR).
     *
     * @param picos Lista de picos detectados (PPG o SCG) con timestamp.
     * @return Latidos por minuto, o -1f si faltan datos o están fuera de rango.
     */
    fun calcularBPM(picos: List<SensorData>): Float {
        if (picos.size < 2) return -1f

        val durationNano = picos.last().timestampNano - picos.first().timestampNano
        val durationMin = durationNano / 1_000_000_000.0 / 60.0

        if (durationMin <= 0) return -1f

        val bpm = ((picos.size - 1) / durationMin).toFloat()
        
        // Rango fisiológico aceptable: 30 a 220 latidos por minuto
        return if (bpm in 30f..220f) bpm else -1f
    }

    /**
     * Detector de picos SCG avanzado (Doble filtrado adaptativo).
     *
     * 1. Suavizado alto-componente (Moving Average ~7 frames) para atenuar jitter térmico.
     * 2. Detrend (Moving Average ~25 frames) para eliminar desplazamiento de la respiración profunda.
     * 3. Umbral dinámico adaptativo a la energía rítmica de la traza mediante desviación estándar.
     *
     * @param datos Lista de SensorData cronológica de aceleración lineal
     */
    fun encontrarPicosSCGFiltrados(
        datos: List<SensorData>
    ): List<SensorData> {
        if (datos.size < 20) return emptyList()

        // 1. Suavizado primario
        val wSmooth = 3
        val smoothed = datos.mapIndexed { i, sd ->
            val iStart = maxOf(0, i - wSmooth)
            val iEnd   = minOf(datos.size - 1, i + wSmooth)
            var sum = 0.0
            for (j in iStart..iEnd) sum += datos[j].value.toDouble()
            SensorData((sum / (iEnd - iStart + 1)).toFloat(), sd.timestampNano)
        }

        // 2. Detrend
        val wDetrend = 12
        val detrended = smoothed.mapIndexed { i, sd ->
            val iStart = maxOf(0, i - wDetrend)
            val iEnd   = minOf(datos.size - 1, i + wDetrend)
            var sum = 0.0
            for (j in iStart..iEnd) sum += smoothed[j].value.toDouble()
            val mean = (sum / (iEnd - iStart + 1)).toFloat()
            SensorData(sd.value - mean, sd.timestampNano)
        }

        // 3. Umbral Adaptativo
        val meanDt = detrended.map { it.value }.average().toFloat()
        val variance = detrended.map { (it.value - meanDt) * (it.value - meanDt) }.average()
        val std = kotlin.math.sqrt(variance).toFloat()
        val threshold = std * 0.8f

        // Búsqueda del pico final sobre datos limpiados
        return encontrarPicos(detrended, ventana = 8, umbral = threshold)
    }

    /**
     * Calcula la frecuencia respiratoria (RPM) a partir de la señal de
     * respiración extraída del acelerómetro.
     *
     * ## Algoritmo: conteo de cruces por cero
     *
     * La señal de respiración oscila alrededor de 0 (ya hemos eliminado el DC
     * de la gravedad en AccelerometerManager). Cada ciclo respiratorio produce
     * exactamente 2 cruces por cero (subida + bajada). Por tanto:
     *
     *   RPM = (cruces_cero / 2) / duración_s × 60
     *
     * Se ignoran los primeros 2 segundos de señal (el filtro aún no convergió).
     *
     * Rango fisiológico validado: 6–40 resp/min. Fuera de rango → -1.
     *
     * @param breathSignal Lista de valores de respiración a ~17 Hz (submuestra visual)
     * @param fs           Frecuencia de muestreo real de la lista (Hz)
     * @return RPM estimado, o -1f si no se puede calcular
     */
    fun calcularRPM(breathSignal: List<Float>, fs: Float = 17f): Float {
        if (breathSignal.size < fs * 4) return -1f  // Necesitamos al menos 4 segundos

        // Ignorar el primer 20% de la señal (convergencia del filtro)
        val startIdx = (breathSignal.size * 0.20).toInt()
        val signal = breathSignal.subList(startIdx, breathSignal.size)

        val durationSeconds = signal.size / fs

        // Contar cruces por cero (solo transiciones reales, con histéresis mínima)
        var crossings = 0
        val hysteresis = 0.0001f  // Evitar contar ruido alrededor del cero
        var prevPositive: Boolean? = null

        for (value in signal) {
            val isPositive = when {
                value > hysteresis  -> true
                value < -hysteresis -> false
                else                -> null  // Zona muerta — no cambiar estado
            }
            if (isPositive != null) {
                if (prevPositive != null && prevPositive != isPositive) {
                    crossings++
                }
                prevPositive = isPositive
            }
        }

        if (crossings < 2) return -1f

        val cycles = crossings / 2f
        val rpm = (cycles / durationSeconds) * 60f

        // Rango fisiológico: 6–40 resp/min
        return if (rpm in 6f..40f) rpm else -1f
    }

    /**
     * Detector de picos PPG con detrendado adaptativo.
     *
     * El PPG de cámara tiene un DC enorme (luminancia media) y una componente
     * pulsátil AC de solo el 1-5%. Un umbral fijo falla porque la luminancia
     * varía por dispositivo, dedo y condiciones de luz.
     *
     * Solución:
     *  1. Detrend: restar media móvil de ventana larga → señal AC centrada en 0
     *  2. Umbral dinámico: 40% de la media de valores positivos del AC
     *  3. Ventana de picos >= 10 frames (a 30 FPS cubre hasta 180 BPM)
     *
     * @param datos   Lista de SensorData con timestamps reales
     * @param ventana Semiancho de búsqueda de máximo local (15 ≈ 0.5s a 30 FPS)
     */
    fun encontrarPicosPPGFiltrados(
        datos: List<SensorData>,
        ventana: Int = 5
    ): List<SensorData> {
        val maHalf = 45 // ~1.5s a 30 FPS para extraer el DC correctamente
        if (datos.size < maHalf) return emptyList()

        // 1. Restar media móvil de ventana ancha para eliminar DC y deriva lenta
        val detrended = datos.mapIndexed { i, sd ->
            val iStart = maxOf(0, i - maHalf)
            val iEnd   = minOf(datos.size - 1, i + maHalf)
            var sum = 0.0
            for (j in iStart..iEnd) {
                sum += datos[j].value.toDouble()
            }
            val mean = (sum / (iEnd - iStart + 1)).toFloat()
            SensorData(sd.value - mean, sd.timestampNano)
        }

        // 2. Umbral dinámico: media de los valores positivos × 0.4
        val positives = detrended.map { it.value }.filter { it > 0f }
        if (positives.isEmpty()) return emptyList()
        val threshold = positives.average().toFloat() * 0.4f

        return encontrarPicos(detrended, ventana, threshold)
    }
}
