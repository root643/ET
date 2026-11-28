package com.example.et

import android.content.Context
import android.os.Environment
import android.util.Log
import java.io.File
import java.io.FileWriter
import java.io.PrintWriter
import java.text.SimpleDateFormat
import java.util.*

/**
 * Logger de depuración que escribe las mediciones a archivos CSV
 * en la carpeta de descargas del dispositivo.
 *
 * ## Uso desde el PC
 *
 * ### Listar grabaciones:
 * ```
 * adb shell ls /sdcard/Download/ET_debug/
 * ```
 *
 * ### Descargar todas las grabaciones:
 * ```
 * adb pull /sdcard/Download/ET_debug/ .
 * ```
 *
 * ### Descargar la última sesión:
 * ```
 * adb shell ls -t /sdcard/Download/ET_debug/ | head -1
 * adb pull /sdcard/Download/ET_debug/ET_ULTIMO.csv .
 * ```
 *
 * ### Ver en tiempo real (mientras graba):
 * ```
 * adb shell "tail -f /sdcard/Download/ET_debug/ET_*.csv"
 * ```
 *
 * ## Formato del CSV
 *
 * Cada fila contiene:
 * - timestamp_ms: milisegundos desde el inicio de la grabación
 * - timestamp_nano: nanosegundos absolutos del sensor
 * - source: PPG | SCG_HEART | SCG_BREATH
 * - value: valor del sensor
 * - phase: STABILIZING | RECORDING
 *
 * Al final del archivo se añade un bloque de resumen con los resultados.
 */
class DebugLogger(private val context: Context) {

    private var writer: PrintWriter? = null
    private var startTimeNano: Long = 0L
    private var currentFile: File? = null
    private var sampleCount = 0

    /**
     * Inicia una nueva sesión de logging.
     * Crea un nuevo archivo CSV con timestamp en el nombre.
     */
    fun startSession(userProfile: UserProfile) {
        try {
            val dir = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                "ET_debug"
            )
            dir.mkdirs()

            val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(Date())
            val file = File(dir, "ET_${timestamp}.csv")
            currentFile = file

            writer = PrintWriter(FileWriter(file, false))
            startTimeNano = 0L
            sampleCount = 0

            // Cabecera del perfil como comentarios
            writer?.println("# ET Debug Log — $timestamp")
            writer?.println("# Perfil: edad=${userProfile.edad}, sexo=${userProfile.sexo}, peso=${userProfile.peso}, altura=${userProfile.altura}, fuma=${userProfile.fuma}")
            writer?.println("# Fitzpatrick=${userProfile.fitzpatrick}, postura=${userProfile.postura}, rpm_default=${userProfile.rpm}")
            writer?.println("#")

            // Cabecera CSV
            writer?.println("timestamp_ms,timestamp_nano,source,value,phase")
            writer?.flush()

            Log.d("ET-DEBUG", "📝 Log iniciado: ${file.absolutePath}")

        } catch (e: Exception) {
            Log.e("ET-DEBUG", "Error al crear log", e)
        }
    }

    /**
     * Registra una muestra de sensor.
     *
     * @param source Identificador: "PPG", "SCG_HEART", "SCG_BREATH"
     * @param value Valor del sensor
     * @param timestampNano Timestamp en nanosegundos (del sensor)
     * @param phase Fase de captura actual
     */
    fun logSample(
        source: String,
        value: Float,
        timestampNano: Long,
        phase: String
    ) {
        if (writer == null) return

        try {
            if (startTimeNano == 0L) startTimeNano = timestampNano
            val relativeMs = (timestampNano - startTimeNano) / 1_000_000L

            writer?.println("$relativeMs,$timestampNano,$source,${"%.6f".format(value)},$phase")
            sampleCount++

            // Flush cada 50 muestras para poder leer en "casi" tiempo real
            if (sampleCount % 50 == 0) {
                writer?.flush()
            }
        } catch (e: Exception) {
            // No crashear la app por un fallo de logging
            Log.e("ET-DEBUG", "Error escribiendo muestra", e)
        }
    }

    /**
     * Escribe los resultados finales y cierra el archivo.
     */
    fun endSession(
        patMs: Float,
        rpmResult: Float,
        ppgSamples: Int,
        scgSamples: Int,
        breathSamples: Int
    ) {
        if (writer == null) return

        try {
            writer?.println()
            writer?.println("# ═══════════════════════════════════════")
            writer?.println("# RESULTADOS")
            writer?.println("# ═══════════════════════════════════════")
            writer?.println("# PAT (ms): ${"%.2f".format(patMs)}")
            writer?.println("# RPM (resp/min): ${"%.1f".format(rpmResult)}")
            writer?.println("# PPG muestras (grabación): $ppgSamples")
            writer?.println("# SCG muestras (grabación): $scgSamples")
            writer?.println("# Breath muestras: $breathSamples")
            writer?.println("# Total muestras logueadas: $sampleCount")
            writer?.println("# ═══════════════════════════════════════")

            writer?.flush()
            writer?.close()
            writer = null

            Log.d("ET-DEBUG", "📝 Log cerrado: ${currentFile?.absolutePath} ($sampleCount muestras)")

        } catch (e: Exception) {
            Log.e("ET-DEBUG", "Error cerrando log", e)
        }
    }

    /** Cierra sin escribir resultados (por si se cancela). */
    fun cancel() {
        try {
            writer?.flush()
            writer?.close()
            writer = null
        } catch (_: Exception) {}
    }
}
