package com.example.et

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.util.Log

/**
 * Monitorea el sensor de proximidad (el sensor de la oreja / llamada).
 *
 * Cuando el dispositivo se apoya sobre el pecho, el sensor queda tapado
 * y reporta distancia = 0 (o < maxRange). Usamos esto para detectar
 * automáticamente que el teléfono está colocado correctamente.
 *
 * @param onProximityChanged Callback: (isCovered: Boolean) -> Unit
 *   - true  = sensor tapado → teléfono apoyado en el pecho
 *   - false = sensor libre  → teléfono en el aire
 */
class ProximityManager(private val context: Context) {

    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val proxSensor    = sensorManager.getDefaultSensor(Sensor.TYPE_PROXIMITY)

    val isAvailable: Boolean = proxSensor != null
    var isCovered: Boolean = false
        private set

    private var listener: SensorEventListener? = null

    fun start(onProximityChanged: (isCovered: Boolean) -> Unit) {
        if (proxSensor == null) {
            Log.w("ET-PROX", "Sensor de proximidad no disponible en este dispositivo")
            return
        }

        listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                val maxRange = proxSensor.maximumRange
                // Si la distancia es <= 1cm ó menor que la mitad del rango → cubierto
                val covered = event.values[0] < maxRange
                if (covered != isCovered) {
                    isCovered = covered
                    onProximityChanged(covered)
                    Log.d("ET-PROX", "Proximidad: ${if (covered) "CUBIERTO (pecho)" else "LIBRE (aire)"} | dist=${event.values[0]}cm / max=${maxRange}cm")
                }
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) { /* noop */ }
        }

        sensorManager.registerListener(
            listener,
            proxSensor,
            SensorManager.SENSOR_DELAY_NORMAL
        )

        Log.d("ET-PROX", "Sensor de proximidad iniciado (maxRange=${proxSensor.maximumRange}cm)")
    }

    fun stop() {
        listener?.let {
            sensorManager.unregisterListener(it)
            listener = null
            isCovered = false
            Log.d("ET-PROX", "Sensor de proximidad detenido")
        }
    }
}
