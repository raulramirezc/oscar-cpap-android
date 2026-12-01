package com.oscarcpap.android.data

import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

data class RespEvent(
    val timeSec: Float,
    val durationSec: Float,
    val type: String,
    val label: String
)

data class NightSummary(
    val id: String,
    val dateLabel: String,
    val folderPath: String, // vacio si es demo
    val isSingleFile: Boolean,
    val isRealData: Boolean,
    val demoOffset: Int,
    val ahi: Float,
    val oai: Float,
    val cai: Float,
    val hi: Float,
    val hours: Float,
    val press95: Float,
    val leak95: Float,
    val score: Int
)

data class SessionMetadata(
    val id: String,
    val title: String,
    val sourceInfo: String,
    val startDate: String,
    val startTime: String,
    val isRealData: Boolean,
    val durationSec: Float,
    val flowCount: Int,
    val pressCount: Int,
    val leakCount: Int,
    val spo2Count: Int,
    val flowHz: Float,
    val ahi: Float,
    val oai: Float,
    val cai: Float,
    val hi: Float,
    val pressMed: Float,
    val press95: Float,
    val pressMax: Float,
    val leakMed: Float,
    val leak95: Float,
    val leakLargePct: Float,
    val spo2Min: Float,
    val spo2Med: Float,
    val score: Int,
    val events: List<RespEvent>
) {
    val hours: Float get() = durationSec / 3600f

    fun toClinicalReport(): String = buildString {
        appendLine("OSCAR CPAP Pro · Reporte de Sesion")
        appendLine("Fecha: $startDate ($startTime) | Duracion: ${String.format(Locale.US, "%.2f", hours)} h")
        appendLine("Score de Terapia: $score/100")
        appendLine("IAH Total: ${String.format(Locale.US, "%.2f", ahi)} /h (OA: ${String.format(Locale.US, "%.2f", oai)}, CA: ${String.format(Locale.US, "%.2f", cai)}, H: ${String.format(Locale.US, "%.2f", hi)})")
        appendLine("Presion (cmH2O): Med ${String.format(Locale.US, "%.1f", pressMed)} | P95 ${String.format(Locale.US, "%.1f", press95)} | Max ${String.format(Locale.US, "%.1f", pressMax)}")
        appendLine("Fuga (L/min): Med ${String.format(Locale.US, "%.1f", leakMed)} | P95 ${String.format(Locale.US, "%.1f", leak95)} | >24 L/m: ${String.format(Locale.US, "%.1f", leakLargePct)}%")
        if (spo2Med > 50f) {
            appendLine("SpO2 (%): Med ${String.format(Locale.US, "%.1f", spo2Med)} | Min ${String.format(Locale.US, "%.1f", spo2Min)}")
        }
        appendLine("Eventos registrados: ${events.size}")
        appendLine("Origen: $sourceInfo")
    }

    companion object {
        fun fromJson(raw: String): SessionMetadata {
            val o = JSONObject(raw)
            val evArr = o.optJSONArray("events") ?: JSONArray()
            val list = ArrayList<RespEvent>(evArr.length())
            for (i in 0 until evArr.length()) {
                val item = evArr.getJSONObject(i)
                list.add(
                    RespEvent(
                        timeSec = item.optDouble("t", 0.0).toFloat(),
                        durationSec = item.optDouble("d", 10.0).toFloat(),
                        type = item.optString("type", "OA"),
                        label = item.optString("label", "Evento")
                    )
                )
            }
            return SessionMetadata(
                id = o.optString("id", "session"),
                title = o.optString("title", "Sesion CPAP"),
                sourceInfo = o.optString("sourceInfo", ""),
                startDate = o.optString("startDate", ""),
                startTime = o.optString("startTime", "00:00:00"),
                isRealData = o.optBoolean("isRealData", false),
                durationSec = o.optDouble("durationSec", 3600.0).toFloat(),
                flowCount = o.optInt("flowCount", 0),
                pressCount = o.optInt("pressCount", 0),
                leakCount = o.optInt("leakCount", 0),
                spo2Count = o.optInt("spo2Count", 0),
                flowHz = o.optDouble("flowHz", 25.0).toFloat(),
                ahi = o.optDouble("ahi", 0.0).toFloat(),
                oai = o.optDouble("oai", 0.0).toFloat(),
                cai = o.optDouble("cai", 0.0).toFloat(),
                hi = o.optDouble("hi", 0.0).toFloat(),
                pressMed = o.optDouble("pressMed", 0.0).toFloat(),
                press95 = o.optDouble("press95", 0.0).toFloat(),
                pressMax = o.optDouble("pressMax", 0.0).toFloat(),
                leakMed = o.optDouble("leakMed", 0.0).toFloat(),
                leak95 = o.optDouble("leak95", 0.0).toFloat(),
                leakLargePct = o.optDouble("leakLargePct", 0.0).toFloat(),
                spo2Min = o.optDouble("spo2Min", 0.0).toFloat(),
                spo2Med = o.optDouble("spo2Med", 0.0).toFloat(),
                score = o.optInt("score", 85),
                events = list
            )
        }
    }
}