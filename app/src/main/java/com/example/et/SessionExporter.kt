package com.example.et

import android.content.Context
import android.os.Environment
import android.util.Log
import java.io.File
import java.io.FileWriter
import java.text.SimpleDateFormat
import java.util.*

/**
 * Exporta una sesión completa de captura a JSON para análisis externo.
 *
 * El JSON incluye:
 *  - Señales crudas: PPG (luminancia), SCG (latido), breath (respiración)
 *  - Timestamps nanosegundos de cada muestra
 *  - Diagnóstico paso a paso de los algoritmos de BPM y PAT
 *
 * ## Cómo descargar el archivo desde PC:
 * ```
 * adb pull /sdcard/Download/ET_debug/ .
 * ```
 */
object SessionExporter {

    /** Devuelve el File exportado, o null si hubo error. */
    fun export(
        context: Context,
        userProfile: UserProfile,
        ppgData: List<SensorData>,
        scgData: List<SensorData>,
        breathData: List<Float>,
        ppgBpm: Float,
        scgBpm: Float,
        patMs: Float,
        rpm: Float
    ): File? {
        try {
            val dir = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                "ET_debug"
            )
            dir.mkdirs()

            val ts = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(Date())
            val file = File(dir, "ET_SESION_${ts}.json")

            FileWriter(file).use { fw ->
                fw.write("{\n")

                // ── Perfil ────────────────────────────────────────────────────
                fw.write("  \"perfil\": {\n")
                fw.write("    \"edad\": ${userProfile.edad},\n")
                fw.write("    \"sexo\": ${userProfile.sexo},\n")
                fw.write("    \"peso\": ${userProfile.peso},\n")
                fw.write("    \"altura\": ${userProfile.altura}\n")
                fw.write("  },\n")

                // ── Resumen global ────────────────────────────────────────────
                fw.write("  \"resumen_global\": {\n")
                fw.write("    \"ppg_bpm\": ${fmtF(ppgBpm)},\n")
                fw.write("    \"scg_bpm\": ${fmtF(scgBpm)},\n")
                fw.write("    \"pat_ms\": ${fmtF(patMs)},\n")
                fw.write("    \"rpm\": ${fmtF(rpm)},\n")
                fw.write("    \"ppg_muestras\": ${ppgData.size},\n")
                fw.write("    \"scg_muestras\": ${scgData.size},\n")
                fw.write("    \"breath_muestras\": ${breathData.size}\n")
                fw.write("  },\n")

                // ── Diagnóstico PPG BPM ───────────────────────────────────────
                fw.write("  \"diagnostico_ppg_bpm\": {\n")
                val ppgDiag = diagPPGBpm(ppgData)
                fw.write("    \"valores_min\": ${fmtF(ppgDiag.min)},\n")
                fw.write("    \"valores_max\": ${fmtF(ppgDiag.max)},\n")
                fw.write("    \"valores_mean\": ${fmtF(ppgDiag.mean)},\n")
                fw.write("    \"valores_std\": ${fmtF(ppgDiag.std)},\n")
                fw.write("    \"ac_amplitud_media\": ${fmtF(ppgDiag.acAmplitud)},\n")
                fw.write("    \"umbral_dinamico_usado\": ${fmtF(ppgDiag.umbralDinamico)},\n")
                fw.write("    \"picos_detectados\": ${ppgDiag.picos},\n")
                fw.write("    \"bpm_calculado\": ${fmtF(ppgDiag.bpm)},\n")
                fw.write("    \"fps_estimado\": ${fmtF(ppgDiag.fps)}\n")
                fw.write("  },\n")

                // ── Diagnóstico PAT ───────────────────────────────────────────
                fw.write("  \"diagnostico_pat\": {\n")
                val patDiag = diagPAT(scgData, ppgData)
                fw.write("    \"picos_scg\": ${patDiag.picosSCG},\n")
                fw.write("    \"picos_ppg\": ${patDiag.picosPPG},\n")
                fw.write("    \"pares_validos\": ${patDiag.paresValidos},\n")
                fw.write("    \"pat_ms_calculado\": ${fmtF(patDiag.patMs)},\n")
                fw.write("    \"pat_values_ms\": [${patDiag.patValues.joinToString(",") { fmtF(it) }}],\n")
                fw.write("    \"umbral_scg\": ${fmtF(patDiag.umbralSCG)},\n")
                fw.write("    \"umbral_ppg\": ${fmtF(patDiag.umbralPPG)},\n")
                fw.write("    \"ventana_scg\": ${patDiag.ventanaSCG},\n")
                fw.write("    \"ventana_ppg\": ${patDiag.ventanaPPG},\n")
                fw.write("    \"scg_bpm\": ${fmtF(patDiag.scgBpm)},\n")
                fw.write("    \"reloj_scg_nanosegundos\": \"${patDiag.relojesSCG}\",\n")
                fw.write("    \"reloj_ppg_nanosegundos\": \"${patDiag.relojesPPG}\"\n")
                fw.write("  },\n")

                // ── Señal PPG cruda (RECORDING) ───────────────────────────────
                fw.write("  \"ppg_raw\": {\n")
                fw.write("    \"nota\": \"timestamp_nano absoluto del sensor de imagen\",\n")
                fw.write("    \"n\": ${ppgData.size},\n")
                fw.write("    \"timestamps_nano\": [${ppgData.joinToString(",") { it.timestampNano.toString() }}],\n")
                fw.write("    \"values\": [${ppgData.joinToString(",") { fmtF(it.value) }}]\n")
                fw.write("  },\n")

                // ── Señal SCG (latido) ────────────────────────────────────────
                fw.write("  \"scg_raw\": {\n")
                fw.write("    \"nota\": \"acelerometro filtrado banda de latido, timestamp_nano del sensor\",\n")
                fw.write("    \"n\": ${scgData.size},\n")
                fw.write("    \"timestamps_nano\": [${scgData.joinToString(",") { it.timestampNano.toString() }}],\n")
                fw.write("    \"values\": [${scgData.joinToString(",") { fmtF(it.value) }}]\n")
                fw.write("  },\n")

                // ── Señal Breath ──────────────────────────────────────────────
                fw.write("  \"breath_raw\": {\n")
                fw.write("    \"nota\": \"acelerometro filtrado LPF, ~17 Hz, sin timestamps\",\n")
                fw.write("    \"n\": ${breathData.size},\n")
                fw.write("    \"values\": [${breathData.joinToString(",") { fmtF(it) }}]\n")
                fw.write("  }\n")

                fw.write("}\n")
            }

            Log.d("ET-EXPORT", "✅ Sesión exportada a ${file.absolutePath}")
            return file

        } catch (e: Exception) {
            Log.e("ET-EXPORT", "Error exportando sesión", e)
        }
        return null
    }

    /** Exporta la sesión de calibración combinada. */
    fun exportCalibration(
        context: Context,
        userProfile: UserProfile,
        calibrationSession: CalibrationSession
    ): File? {
        try {
            val dir = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                "ET_debug"
            )
            dir.mkdirs()

            val ts = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(Date())
            val file = File(dir, "ET_CALIBRACION_${ts}.json")

            FileWriter(file).use { fw ->
                fw.write("{\n")
                // Perfil
                fw.write("  \"perfil\": {\n")
                fw.write("    \"edad\": ${userProfile.edad},\n")
                fw.write("    \"sexo\": ${userProfile.sexo},\n")
                fw.write("    \"peso\": ${userProfile.peso},\n")
                fw.write("    \"altura\": ${userProfile.altura}\n")
                fw.write("  },\n")
                
                fw.write("  \"pasos\": [\n")
                
                calibrationSession.steps.forEachIndexed { index, step ->
                    fw.write("    {\n")
                    fw.write("      \"titulo\": \"${step.title}\",\n")
                    fw.write("      \"sistolica_real\": \"${step.sysCuff}\",\n")
                    fw.write("      \"diastolica_real\": \"${step.diaCuff}\",\n")
                    fw.write("      \"pat_ms\": ${fmtF(step.patMs)},\n")
                    fw.write("      \"rpm\": ${fmtF(step.rpm)},\n")
                    fw.write("      \"ppg_bpm\": ${fmtF(step.ppgBpm)},\n")
                    fw.write("      \"scg_bpm\": ${fmtF(step.scgBpm)},\n")
                    
                    // Waveforms
                    val ppgStr = step.ppgData?.joinToString(",") { fmtF(it.value) } ?: ""
                    fw.write("      \"ppg_raw\": [$ppgStr],\n")
                    
                    val ppgTsStr = step.ppgData?.joinToString(",") { it.timestampNano.toString() } ?: ""
                    fw.write("      \"ppg_timestamps_nano\": [$ppgTsStr],\n")
                    
                    val scgStr = step.scgData?.joinToString(",") { fmtF(it.value) } ?: ""
                    fw.write("      \"scg_raw\": [$scgStr],\n")
                    
                    val scgTsStr = step.scgData?.joinToString(",") { it.timestampNano.toString() } ?: ""
                    fw.write("      \"scg_timestamps_nano\": [$scgTsStr],\n")
                    
                    val breathStr = step.breathData?.joinToString(",") { fmtF(it) } ?: ""
                    fw.write("      \"breath_raw\": [$breathStr]\n")
                    
                    if (index < calibrationSession.steps.size - 1) {
                        fw.write("    },\n")
                    } else {
                        fw.write("    }\n")
                    }
                }
                
                fw.write("  ]\n")
                fw.write("}\n")
            }

            Log.d("ET-EXPORT", "✅ Sesión de calibración exportada a ${file.absolutePath}")
            return file

        } catch (e: Exception) {
            Log.e("ET-EXPORT", "Error exportando calibración", e)
        }
        return null
    }

    // ── Diagnóstico detallado PPG BPM ─────────────────────────────────────────

    data class PpgBpmDiag(
        val min: Float, val max: Float, val mean: Float, val std: Float,
        val acAmplitud: Float, val umbralDinamico: Float,
        val picos: Int, val bpm: Float, val fps: Float
    )

    private fun diagPPGBpm(ppgData: List<SensorData>): PpgBpmDiag {
        if (ppgData.isEmpty()) return PpgBpmDiag(0f,0f,0f,0f,0f,0f,0,0f,0f)

        val values = ppgData.map { it.value }
        val min    = values.minOrNull() ?: 0f
        val max    = values.maxOrNull() ?: 0f
        val mean   = values.average().toFloat()
        val std    = kotlin.math.sqrt(values.map { (it - mean) * (it - mean) }.average()).toFloat()

        // FPS estimado
        val fps = if (ppgData.size >= 2) {
            val durSec = (ppgData.last().timestampNano - ppgData.first().timestampNano) / 1e9f
            if (durSec > 0) ppgData.size / durSec else 0f
        } else 0f

        // Replicar el algoritmo actual de detrendado
        val maHalf  = 45
        val detrended = ppgData.mapIndexed { i, sd ->
            val iStart = maxOf(0, i - maHalf)
            val iEnd   = minOf(ppgData.size - 1, i + maHalf)
            var sum = 0.0
            for (j in iStart..iEnd) sum += ppgData[j].value.toDouble()
            val m = (sum / (iEnd - iStart + 1)).toFloat()
            SensorData(sd.value - m, sd.timestampNano)
        }
        val positives = detrended.map { it.value }.filter { it > 0f }
        val umbral    = if (positives.isNotEmpty()) positives.average().toFloat() * 0.4f else 0f
        val acAmplitud = if (positives.isNotEmpty()) positives.average().toFloat() * 2f else 0f

        val picos = AnalysisUtils.encontrarPicosPPGFiltrados(ppgData)
        val bpm   = AnalysisUtils.calcularBPM(picos)

        return PpgBpmDiag(min, max, mean, std, acAmplitud, umbral, picos.size, bpm, fps)
    }

    // ── Diagnóstico PAT ────────────────────────────────────────────────────────

    data class PatDiag(
        val picosSCG: Int, val picosPPG: Int, val paresValidos: Int,
        val patMs: Float, val patValues: List<Float>,
        val umbralSCG: Float, val umbralPPG: Float,
        val ventanaSCG: Int, val ventanaPPG: Int,
        val scgBpm: Float,
        val relojesSCG: String, val relojesPPG: String
    )

    private fun diagPAT(scgData: List<SensorData>, ppgData: List<SensorData>): PatDiag {
        val ventanaSCG = 8; val umbralSCG = 0.005f
        val ventanaPPG = 5; val umbralPPG = 0f // filtrado dinámico

        val picosSCG = AnalysisUtils.encontrarPicosSCGFiltrados(scgData)
        val picosPPG = AnalysisUtils.encontrarPicosPPGFiltrados(ppgData, ventanaPPG)

        val scgBpm = AnalysisUtils.calcularBPM(picosSCG)

        // Replicar calcularPATManual pero guardando cada par
        val patValues = mutableListOf<Float>()
        for (picoCorazon in picosSCG) {
            val pulso = picosPPG.firstOrNull { picoDedo ->
                val diff = picoDedo.timestampNano - picoCorazon.timestampNano
                diff in 50_000_000L..600_000_000L   // ventana ampliada para diagnóstico
            }
            if (pulso != null) {
                patValues.add((pulso.timestampNano - picoCorazon.timestampNano) / 1_000_000f)
            }
        }
        val patMs = if (patValues.isNotEmpty()) patValues.average().toFloat() else -1f

        // Info de relojes: ¿son comparables? SCG y PPG deben usar el mismo SystemClock monotónico
        val scgClockInfo = if (scgData.isNotEmpty())
            "first=${scgData.first().timestampNano} last=${scgData.last().timestampNano}" else "empty"
        val ppgClockInfo = if (ppgData.isNotEmpty())
            "first=${ppgData.first().timestampNano} last=${ppgData.last().timestampNano}" else "empty"

        return PatDiag(
            picosSCG = picosSCG.size,
            picosPPG = picosPPG.size,
            paresValidos = patValues.size,
            patMs = patMs,
            patValues = patValues,
            umbralSCG = umbralSCG,
            umbralPPG = 0f,
            ventanaSCG = ventanaSCG,
            ventanaPPG = ventanaPPG,
            scgBpm = scgBpm,
            relojesSCG = scgClockInfo,
            relojesPPG = ppgClockInfo
        )
    }

    private fun fmtF(v: Float) = String.format(Locale.US, "%.6f", v)
}
