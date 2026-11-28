package com.example.et

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.util.Log
import java.io.File
import java.nio.FloatBuffer

/**
 * Clase helper para ejecutar el modelo T-CAMU v4 mediante ONNX Runtime.
 *
 * El modelo fue exportado con datos externos (.onnx.data separado).
 * Por ello, los dos ficheros se extraen primero al almacenamiento interno
 * del dispositivo y luego se cargan por ruta de fichero.
 */
class TcamuInference(private val context: Context) {

    private var ortEnvironment: OrtEnvironment? = null
    private var ortSession: OrtSession? = null
    var initError: String? = null
    var diagnosticInfo: String = "No init run yet"

    companion object {
        private const val MODEL_FILE = "tcamu_samsung_npu.onnx"
        private const val MODEL_DATA_FILE = "tcamu_samsung_npu.onnx.data"
    }

    init {
        initializeOnnxRuntime()
    }

    /**
     * Copia un asset al directorio de ficheros internos de la app.
     * Los datos externos del ONNX deben estar en el mismo directorio que el .onnx.
     */
    private fun copyAssetToInternalStorage(assetName: String): File {
        val destFile = File(context.filesDir, assetName)
        try {
            // Always overwrite to ensure updated models are loaded
            context.assets.open(assetName).use { input ->
                destFile.outputStream().use { output ->
                    input.copyTo(output)
                }
            }
            Log.d("TcamuInference", "Copiado actualizado $assetName a ${destFile.absolutePath}")
        } catch (e: Exception) {
            Log.e("TcamuInference", "Error copiando $assetName", e)
        }
        return destFile
    }

    private fun initializeOnnxRuntime() {
        try {
            ortEnvironment = OrtEnvironment.getEnvironment()

            // Extraer ambos ficheros al mismo directorio (filesDir)
            // ONNX Runtime buscará el .data automáticamente junto al .onnx
            val modelFile = copyAssetToInternalStorage(MODEL_FILE)
            copyAssetToInternalStorage(MODEL_DATA_FILE)

            val opts = OrtSession.SessionOptions()
            ortSession = ortEnvironment?.createSession(modelFile.absolutePath, opts)

            if (ortSession != null) {
                val inputs = ortSession!!.inputNames.joinToString()
                val outputs = ortSession!!.outputNames.joinToString()
                diagnosticInfo = "OK - inputs:[$inputs] outputs:[$outputs]"
                Log.d("TcamuInference", diagnosticInfo)
            } else {
                diagnosticInfo = "Session null después de createSession"
                initError = diagnosticInfo
            }
        } catch (e: Exception) {
            initError = e.message ?: e.toString()
            diagnosticInfo = "EXCEPTION: ${e.javaClass.simpleName}: ${e.message}"
            Log.e("TcamuInference", "Error cargando ONNX", e)
        }
    }

    /**
     * Ejecuta inferencia T-CAMU.
     * @param ppgData FloatArray de 1000 puntos PPG normalizado [0,1]
     * @param clinicalContext FloatArray de 15 variables clínicas escaladas
     * @return FloatArray [Sistólica, Diastólica] en mmHg, o lanza excepción si falla
     */
    fun predictPressure(ppgData: FloatArray, clinicalContext: FloatArray): FloatArray? {
        val env = ortEnvironment ?: return null
        val session = ortSession ?: return null

        val tensor1 = OnnxTensor.createTensor(
            env,
            FloatBuffer.wrap(ppgData),
            longArrayOf(1, 1, ppgData.size.toLong())
        )
        val tensor2 = OnnxTensor.createTensor(
            env,
            FloatBuffer.wrap(clinicalContext),
            longArrayOf(1, clinicalContext.size.toLong())
        )

        val inputs = mapOf(
            "onda_ppg" to tensor1,
            "datos_clinicos" to tensor2
        )

        val result = session.run(inputs)

        val outputValue = result.get(0).value
        val outputArray = when (outputValue) {
            is Array<*> -> (outputValue[0] as? FloatArray)
            is FloatArray -> outputValue
            else -> null
        }

        tensor1.close()
        tensor2.close()
        result.close()

        return outputArray
    }

    fun close() {
        ortSession?.close()
        ortEnvironment?.close()
    }

    private fun rollBuffer(array: FloatArray, shift: Int): FloatArray {
        val n = array.size
        val result = FloatArray(n)
        val s = ((shift % n) + n) % n
        System.arraycopy(array, 0, result, s, n - s)
        System.arraycopy(array, n - s, result, 0, s)
        return result
    }

    /**
     * Calcula la certidumbre de la inferencia tal como lo hace el backend.
     * @return Pair<FloatArray, Float> -> [Sis, Dia], Confianza(0..100)
     */
    fun predictPressureWithConfidence(ppgData: FloatArray, clinicalContext: FloatArray): Pair<FloatArray, Float>? {
        val ppgD = rollBuffer(ppgData, 5)
        val ppgI = rollBuffer(ppgData, -5)

        val p0 = predictPressure(ppgData, clinicalContext) ?: return null
        val pD = predictPressure(ppgD, clinicalContext) ?: return null
        val pI = predictPressure(ppgI, clinicalContext) ?: return null

        val sysMean = (p0[0] + pD[0] + pI[0]) / 3f
        val diaMean = (p0[1] + pD[1] + pI[1]) / 3f

        val sysVariance = ((p0[0] - sysMean) * (p0[0] - sysMean) +
                           (pD[0] - sysMean) * (pD[0] - sysMean) +
                           (pI[0] - sysMean) * (pI[0] - sysMean)) / 3f
        val diaVariance = ((p0[1] - diaMean) * (p0[1] - diaMean) +
                           (pD[1] - diaMean) * (pD[1] - diaMean) +
                           (pI[1] - diaMean) * (pI[1] - diaMean)) / 3f

        val stdSis = kotlin.math.sqrt(sysVariance.toDouble()).toFloat()
        val stdDia = kotlin.math.sqrt(diaVariance.toDouble()).toFloat()

        val castigoVol = (stdSis + stdDia) * 15.0f
        val pp = sysMean - diaMean

        var castigoFisio = 0f
        if (pp < 20f) castigoFisio += (20f - pp) * 4.0f
        if (pp > 90f) castigoFisio += (pp - 90f) * 2.0f
        if (sysMean < 60f || sysMean > 240f) castigoFisio += 30f
        if (diaMean < 35f || diaMean > 130f) castigoFisio += 30f

        val conf = 100f - (castigoVol + castigoFisio)
        val finalConf = conf.coerceIn(0f, 100f)

        return Pair(floatArrayOf(sysMean, diaMean), finalConf)
    }
}
