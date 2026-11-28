package com.example.et

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class DailyMeasurement(
    val timestampMs: Long = System.currentTimeMillis(),
    val systolic: Float,
    val diastolic: Float,
    val heartRate: Float,
    val confidence: Float,
    val patMs: Float,
    val qualityStatus: String // "OK", "Rechazado", etc.
) {
    fun getFormattedDate(): String {
        return SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.getDefault()).format(Date(timestampMs))
    }
}

class HistoryRepository(context: Context) {
    private val prefs: SharedPreferences = context.getSharedPreferences("et_history_prefs", Context.MODE_PRIVATE)
    private val HISTORY_KEY = "daily_history"

    fun saveMeasurement(measurement: DailyMeasurement) {
        val currentHistory = loadHistory().toMutableList()
        currentHistory.add(0, measurement) // Añadir al principio
        
        // Mantener solo las últimas 100
        if (currentHistory.size > 100) {
            currentHistory.removeAt(currentHistory.size - 1)
        }
        
        val jsonArray = JSONArray()
        for (item in currentHistory) {
            val obj = JSONObject()
            obj.put("timestampMs", item.timestampMs)
            obj.put("systolic", item.systolic.toDouble())
            obj.put("diastolic", item.diastolic.toDouble())
            obj.put("heartRate", item.heartRate.toDouble())
            obj.put("confidence", item.confidence.toDouble())
            obj.put("patMs", item.patMs.toDouble())
            obj.put("qualityStatus", item.qualityStatus)
            jsonArray.put(obj)
        }
        
        prefs.edit().putString(HISTORY_KEY, jsonArray.toString()).apply()
    }

    fun loadHistory(): List<DailyMeasurement> {
        val jsonString = prefs.getString(HISTORY_KEY, null) ?: return emptyList()
        val result = mutableListOf<DailyMeasurement>()
        try {
            val jsonArray = JSONArray(jsonString)
            for (i in 0 until jsonArray.length()) {
                val obj = jsonArray.getJSONObject(i)
                result.add(
                    DailyMeasurement(
                        timestampMs = obj.optLong("timestampMs", System.currentTimeMillis()),
                        systolic = obj.optDouble("systolic", 0.0).toFloat(),
                        diastolic = obj.optDouble("diastolic", 0.0).toFloat(),
                        heartRate = obj.optDouble("heartRate", 0.0).toFloat(),
                        confidence = obj.optDouble("confidence", 0.0).toFloat(),
                        patMs = obj.optDouble("patMs", 0.0).toFloat(),
                        qualityStatus = obj.optString("qualityStatus", "OK")
                    )
                )
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
        return result
    }
    
    fun clearHistory() {
        prefs.edit().remove(HISTORY_KEY).apply()
    }
}
