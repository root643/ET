package com.example.et

import java.io.File

enum class CalibrationStepStatus {
    PENDING, MEASURED, COMPLETED
}

data class CalibrationStepData(
    val title: String,
    val description: String,
    var sysCuff: String = "",
    var diaCuff: String = "",
    // Señales crudas T-CAMU capturadas (referencias completas a las listas de SessionExporter)
    var ppgData: List<SensorData>? = null,
    var scgData: List<SensorData>? = null,
    var breathData: List<Float>? = null,
    var patMs: Float = -1f,
    var rpm: Float = -1f,
    var ppgBpm: Float = -1f,
    var scgBpm: Float = -1f,
    var status: CalibrationStepStatus = CalibrationStepStatus.PENDING
)

class CalibrationSession {
    val steps = listOf(
        CalibrationStepData(
            title = "1. Reposo Basal",
            description = "Estar sentado y relajado durante al menos 3 minutos, sin hablar. Establece la línea base pura."
        ),
        CalibrationStepData(
            title = "2. Estrés Cardiovascular",
            description = "Haz 15-20 sentadillas o trote ligero por 30s. Inmediatamente después siéntate y haz la medición."
        ),
        CalibrationStepData(
            title = "3. Cambio Postural",
            description = "Haz la medición inmediatamente después de ponerte de pie o con el brazo levantado hacia la cabeza."
        )
    )

    fun isReadyToExport(): Boolean {
        // Listo si todos los pasos tienen sys y dia llenos Y sus mediciones completas
        return steps.all { 
            it.sysCuff.isNotEmpty() && it.diaCuff.isNotEmpty() && it.ppgData != null 
        }
    }
}
