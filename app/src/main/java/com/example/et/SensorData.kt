package com.example.et

/**
 * Muestra de sensor con valor y marca de tiempo en nanosegundos.
 *
 * Usada tanto para la señal PPG (cámara) como para la señal SCG (acelerómetro).
 * El timestamp nanosegundos es esencial para calcular el PAT (Pulse Arrival Time)
 * restando los tiempos entre picos del acelerómetro y picos de la cámara.
 */
data class SensorData(
    val value: Float,
    val timestampNano: Long
)
