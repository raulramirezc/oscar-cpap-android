package com.oscarcpap.android.data

import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.sin

data class RespEvent(
    val timeSec: Float,
    val durationSec: Float,
    val type: String, // OA, CA, H
    val label: String
)

data class NightSummary(
    val dayLabel: String,
    val ahi: Float,
    val hours: Float,
    val leak95: Float
)

data class CpapSession(
    val title: String,
    val sourceInfo: String,
    val durationSec: Float,
    val sampleRateHz: Float,
    val flow: FloatArray,
    val pressure: FloatArray,
    val leak: FloatArray,
    val ahi: Float,
    val pressure95: Float,
    val leak95: Float,
    val events: List<RespEvent>,
    val history14d: List<NightSummary>
)

object EdfParser {
    private fun ascii(bytes: ByteArray, offset: Int, len: Int): String {
        if (offset + len > bytes.size) return ""
        return String(bytes, offset, len, Charsets.US_ASCII).trim()
    }

    fun parse(inputStream: InputStream, fileName: String): CpapSession {
        val raw = inputStream.readBytes()
        require(raw.size >= 256) { "Archivo EDF inválido (< 256 bytes)" }

        val headerBytes = ascii(raw, 184, 8).toIntOrNull() ?: 256
        var numRecords = ascii(raw, 236, 8).toIntOrNull() ?: -1
        val recordDuration = (ascii(raw, 244, 8).toDoubleOrNull() ?: 1.0).coerceAtLeast(0.01)
        val numSignals = ascii(raw, 252, 4).toIntOrNull() ?: 0
        require(numSignals > 0 && raw.size >= headerBytes) { "Sin canales EDF válidos" }

        val labels = Array(numSignals) { i -> ascii(raw, 256 + i * 16, 16) }
        val basePhysMin = 256 + numSignals * (16 + 80 + 8)
        val basePhysMax = basePhysMin + numSignals * 8
        val baseDigMin = basePhysMax + numSignals * 8
        val baseDigMax = baseDigMin + numSignals * 8
        val baseSamples = baseDigMax + numSignals * 8 + numSignals * 80

        val physMin = DoubleArray(numSignals) { i -> ascii(raw, basePhysMin + i * 8, 8).toDoubleOrNull() ?: -1.0 }
        val physMax = DoubleArray(numSignals) { i -> ascii(raw, basePhysMax + i * 8, 8).toDoubleOrNull() ?: 1.0 }
        val digMin = DoubleArray(numSignals) { i -> ascii(raw, baseDigMin + i * 8, 8).toDoubleOrNull() ?: -32768.0 }
        val digMax = DoubleArray(numSignals) { i -> ascii(raw, baseDigMax + i * 8, 8).toDoubleOrNull() ?: 32767.0 }
        val spr = IntArray(numSignals) { i -> (ascii(raw, baseSamples + i * 8, 8).toIntOrNull() ?: 0).coerceAtLeast(0) }

        val bytesPerRecord = spr.sum() * 2
        require(bytesPerRecord > 0) { "Registros EDF vacíos" }

        val availableBytes = raw.size - headerBytes
        val computedRecords = availableBytes / bytesPerRecord
        if (numRecords <= 0 || numRecords > computedRecords) {
            numRecords = computedRecords
        }
        require(numRecords > 0) { "Sin registros de datos en el EDF" }

        val flowIdx = labels.indexOfFirst {
            it.contains("flow", ignoreCase = true) && !it.contains("lim", ignoreCase = true)
        }.takeIf { it >= 0 } ?: 0

        val pressIdx = labels.indexOfFirst {
            it.contains("press", ignoreCase = true) || it.contains("mask", ignoreCase = true)
        }.takeIf { it >= 0 } ?: (if (numSignals > 1) 1 else flowIdx)

        val leakIdx = labels.indexOfFirst {
            it.contains("leak", ignoreCase = true)
        }.takeIf { it >= 0 } ?: (if (numSignals > 2) 2 else pressIdx)

        fun extractChannel(target: Int): FloatArray {
            val countPerRec = spr[target]
            if (countPerRec == 0) return FloatArray(0)
            val out = FloatArray(numRecords * countPerRec)
            val dRange = (digMax[target] - digMin[target]).takeIf { it != 0.0 } ?: 1.0
            val pRange = physMax[target] - physMin[target]
            val buf = ByteBuffer.wrap(raw, headerBytes, availableBytes).order(ByteOrder.LITTLE_ENDIAN)
            var outPos = 0

            for (r in 0 until numRecords) {
                for (s in 0 until numSignals) {
                    val n = spr[s]
                    if (s == target) {
                        for (k in 0 until n) {
                            if (buf.remaining() < 2) break
                            val dig = buf.short.toDouble()
                            out[outPos++] = (physMin[s] + (dig - digMin[s]) * pRange / dRange).toFloat()
                        }
                    } else {
                        val skip = n * 2
                        if (buf.remaining() >= skip) {
                            buf.position(buf.position() + skip)
                        }
                    }
                }
            }
            return out
        }

        val flowArr = extractChannel(flowIdx)
        val pressRaw = extractChannel(pressIdx)
        val leakRaw = extractChannel(leakIdx)

        val durationSec = (numRecords * recordDuration).toFloat()
        val sampleRateHz = (spr[flowIdx] / recordDuration).toFloat().coerceAtLeast(0.1f)

        // Detectar eventos simples de baja amplitud sobre flujo como referencia preliminar
        val detectedEvents = detectPreliminaryEvents(flowArr, sampleRateHz)
        val hours = (durationSec / 3600f).coerceAtLeast(0.1f)
        val estAhi = detectedEvents.size / hours

        return CpapSession(
            title = fileName,
            sourceInfo = "EDF real · ${numSignals} canales (${labels.joinToString(", ").take(48)})",
            durationSec = durationSec,
            sampleRateHz = sampleRateHz,
            flow = flowArr,
            pressure = if (pressRaw.isNotEmpty()) pressRaw else FloatArray(100) { 9.5f },
            leak = if (leakRaw.isNotEmpty()) leakRaw else FloatArray(100) { 4.0f },
            ahi = estAhi,
            pressure95 = percentile95(pressRaw, 10.0f),
            leak95 = percentile95(leakRaw, 5.0f),
            events = detectedEvents,
            history14d = defaultHistory()
        )
    }

    private fun percentile95(arr: FloatArray, fallback: Float): Float {
        if (arr.isEmpty()) return fallback
        val step = (arr.size / 2000).coerceAtLeast(1)
        val sample = ArrayList<Float>(arr.size / step + 1)
        var i = 0
        while (i < arr.size) {
            sample.add(arr[i])
            i += step
        }
        sample.sort()
        return sample[(sample.size * 0.95f).toInt().coerceIn(0, sample.lastIndex)]
    }

    private fun detectPreliminaryEvents(flow: FloatArray, hz: Float): List<RespEvent> {
        if (flow.size < (hz * 20).toInt()) return emptyList()
        val window = (hz * 2).toInt().coerceAtLeast(1)
        var globalAmp = 0f
        val stride = (flow.size / 4000).coerceAtLeast(1)
        var n = 0
        var i = 0
        while (i < flow.size) {
            globalAmp += kotlin.math.abs(flow[i])
            n++
            i += stride
        }
        val threshold = (globalAmp / n.coerceAtLeast(1)) * 0.25f
        if (threshold <= 0.0001f) return emptyList()

        val events = mutableListOf<RespEvent>()
        var lowStart = -1
        var idx = 0
        while (idx < flow.size - window && events.size < 60) {
            var avg = 0f
            for (k in 0 until window) avg += kotlin.math.abs(flow[idx + k])
            avg /= window
            if (avg < threshold) {
                if (lowStart < 0) lowStart = idx
            } else if (lowStart >= 0) {
                val dur = (idx - lowStart) / hz
                if (dur in 10f..45f) {
                    val t = lowStart / hz
                    events.add(RespEvent(t, dur, "OA", "Baja amplitud (${dur.toInt()}s)"))
                }
                lowStart = -1
            }
            idx += window
        }
        return events
    }

    fun generateDemoSession(): CpapSession {
        val durationSec = 8f * 3600f
        val hz = 10f
        val total = (durationSec * hz).toInt() // 288,000 muestras
        val flow = FloatArray(total)
        val pressure = FloatArray(total / 10) // 1 Hz
        val leak = FloatArray(total / 10)

        val events = listOf(
            RespEvent(2940f, 16f, "OA", "Apnea Obstructiva"),
            RespEvent(6480f, 14f, "H", "Hipopnea"),
            RespEvent(9820f, 19f, "OA", "Apnea Obstructiva"),
            RespEvent(14110f, 13f, "CA", "Apnea Central"),
            RespEvent(18900f, 21f, "OA", "Apnea Obstructiva"),
            RespEvent(22340f, 15f, "H", "Hipopnea"),
            RespEvent(25400f, 17f, "CA", "Apnea Central")
        )

        for (i in 0 until total) {
            val t = i / hz
            val respRate = 0.23 + 0.03 * sin(t / 900.0)
            var amp = 26f + 4f * sin(t / 420.0).toFloat()
            for (ev in events) {
                if (t >= ev.timeSec && t <= ev.timeSec + ev.durationSec) {
                    amp = if (ev.type == "H") 9f else 1.8f
                    break
                }
            }
            flow[i] = amp * sin(2.0 * PI * respRate * t).toFloat()
        }

        for (s in pressure.indices) {
            val t = s.toFloat()
            var p = 8.4f + 1.4f * sin(t / 2400.0).toFloat()
            for (ev in events) {
                if (t >= ev.timeSec && t <= ev.timeSec + 180f && ev.type == "OA") {
                    p += 2.1f
                }
            }
            pressure[s] = p.coerceIn(6f, 15f)
            leak[s] = (3.5f + 2.2f * sin(t / 1500.0).toFloat() + if (s in 18000..19800) 9.5f else 0f)
                .coerceAtLeast(0f)
        }

        return CpapSession(
            title = "Sesión Demo (8h · 10 Hz)",
            sourceInfo = "288,000 muestras · Listo para cargar tu .EDF real",
            durationSec = durationSec,
            sampleRateHz = hz,
            flow = flow,
            pressure = pressure,
            leak = leak,
            ahi = events.size / 8f,
            pressure95 = 11.2f,
            leak95 = 11.8f,
            events = events,
            history14d = defaultHistory()
        )
    }

    private fun defaultHistory(): List<NightSummary> = listOf(
        NightSummary("17", 1.8f, 7.1f, 8f),
        NightSummary("18", 2.4f, 6.8f, 12f),
        NightSummary("19", 1.2f, 7.6f, 6f),
        NightSummary("20", 1.5f, 7.9f, 7f),
        NightSummary("21", 3.1f, 6.2f, 16f),
        NightSummary("22", 1.9f, 7.4f, 9f),
        NightSummary("23", 1.1f, 8.1f, 5f),
        NightSummary("24", 0.9f, 7.8f, 6f),
        NightSummary("25", 1.6f, 7.3f, 8f),
        NightSummary("26", 2.2f, 6.9f, 11f),
        NightSummary("27", 1.3f, 7.5f, 7f),
        NightSummary("28", 1.0f, 8.0f, 5f),
        NightSummary("29", 1.4f, 7.7f, 8f),
        NightSummary("30", 0.9f, 8.0f, 11f)
    )
}