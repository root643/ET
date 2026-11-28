package com.example.et

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.util.Log

/**
 * Gestor del acelerómetro con separación de señales por frecuencia.
 *
 * ## Arquitectura de filtrado (fs = 50 Hz)
 *
 * ```
 * raw_Z ──► [DC removal] ──► signal_centered
 *                                  │
 *                    ┌─────────────┴──────────────┐
 *                    │                            │
 *              [LPF α=0.04]                 [LPF α=0.15]
 *              fc ≈ 0.32 Hz                fc ≈ 1.2 Hz
 *              (respiración)              (resp + latido)
 *                    │                            │
 *              breathSignal              cardio_lpf
 *                                               │
 *                                    cardio_lpf - breathSignal
 *                                               │
 *                                         heartSignal
 *                                       (fc: 0.32–1.2 Hz)
 * ```
 *
 * - **breathSignal** (0–0.32 Hz): movimiento del torax al respirar
 * - **heartSignal** (0.32–1.2 Hz): vibración del latido cardiaco
 *
 * El RPM se calcula por conteo de cruces por cero en breathSignal.
 *
 * @param onSample Callback: (heartbeat: Float, breathing: Float, timestampNano: Long)
 */
class AccelerometerManager(private val context: Context) {

    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val accelerometer  = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)

    private var listener: SensorEventListener? = null
    val isAvailable: Boolean = accelerometer != null

    // ── Filtros ───────────────────────────────────────────────────────────────
    // LPF lento → respiración (fc ≈ 0.32 Hz)
    private val ALPHA_BREATH  = 0.04f
    // LPF medio → respiración + latido (fc ≈ 1.2 Hz)
    private val ALPHA_CARDIAC = 0.15f
    // Ventana de DC (gravedad): 5 segundos × 50 Hz = 250 muestras
    private val DC_WINDOW = 250

    private var breathLpf  = 0f
    private var cardiacLpf = 0f
    private val dcBuffer   = ArrayDeque<Float>(DC_WINDOW)

    /**
     * Inicia la escucha del acelerómetro.
     *
     * @param onSample Triple (heartbeat, breathing, timestampNano):
     *   - heartbeat: señal cardiaca limpia (banda 0.32–1.2 Hz)
     *   - breathing: señal respiratoria limpia (banda 0–0.32 Hz)
     *   - timestampNano: timestamp del evento en nanosegundos
     */
    fun start(onSample: (heartbeat: Float, breathing: Float, timestampNano: Long) -> Unit) {
        if (accelerometer == null) {
            Log.w("ET-SCG", "Acelerómetro no disponible")
            return
        }

        // Reset de todos los filtros en cada medición nueva
        breathLpf  = 0f
        cardiacLpf = 0f
        dcBuffer.clear()

        listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                val rawZ = event.values[2]

                // 1. Eliminar el offset DC de la gravedad (media móvil de 5 s)
                dcBuffer.addLast(rawZ)
                if (dcBuffer.size > DC_WINDOW) dcBuffer.removeFirst()
                val dc = dcBuffer.average().toFloat()
                val centered = rawZ - dc

                // 2. LPF lento → respiración (fc ≈ 0.32 Hz)
                breathLpf = ALPHA_BREATH * centered + (1f - ALPHA_BREATH) * breathLpf

                // 3. LPF medio → respiración + latido (fc ≈ 1.2 Hz)
                cardiacLpf = ALPHA_CARDIAC * centered + (1f - ALPHA_CARDIAC) * cardiacLpf

                // 4. Separación: sustraer la respiración del canal medio
                //    → queda solo la banda de frecuencias del latido
                val heartSignal = cardiacLpf - breathLpf

                onSample(heartSignal, breathLpf, event.timestamp)
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) { /* noop */ }
        }

        sensorManager.registerListener(
            listener,
            accelerometer,
            SensorManager.SENSOR_DELAY_GAME   // ~50 Hz
        )

        Log.d("ET-SCG", "Acelerómetro iniciado: LPF_breath(α=0.04) + LPF_cardiac(α=0.15)")
    }

    /** Detiene la escucha y libera recursos. */
    fun stop() {
        listener?.let {
            sensorManager.unregisterListener(it)
            listener = null
            Log.d("ET-SCG", "Acelerómetro detenido")
        }
    }
}
