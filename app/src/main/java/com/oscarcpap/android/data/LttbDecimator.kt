package com.oscarcpap.android.data

import kotlin.math.abs
import kotlin.math.floor

data class WavePoint(val index: Int, val value: Float)

object LttbDecimator {
    fun decimate(
        samples: FloatArray,
        startIdx: Int,
        endIdx: Int,
        targetPoints: Int
    ): List<WavePoint> {
        if (samples.isEmpty()) return emptyList()
        val safeStart = startIdx.coerceIn(0, samples.lastIndex)
        val safeEnd = endIdx.coerceIn(safeStart, samples.lastIndex)
        val count = safeEnd - safeStart + 1

        if (count <= targetPoints || targetPoints < 3) {
            return List(count) { i ->
                val idx = safeStart + i
                WavePoint(idx, samples[idx])
            }
        }

        val out = ArrayList<WavePoint>(targetPoints)
        out.add(WavePoint(safeStart, samples[safeStart]))

        val bucketSize = (count - 2).toDouble() / (targetPoints - 2).toDouble()
        var aIdx = safeStart

        for (i in 0 until targetPoints - 2) {
            val avgRangeStart = (safeStart + floor((i + 1) * bucketSize).toInt() + 1).coerceAtMost(safeEnd)
            val avgRangeEnd = (safeStart + floor((i + 2) * bucketSize).toInt() + 1).coerceAtMost(safeEnd + 1)
            val avgLen = (avgRangeEnd - avgRangeStart).coerceAtLeast(1)

            var avgX = 0.0
            var avgY = 0.0
            for (j in avgRangeStart until avgRangeEnd) {
                avgX += j
                avgY += samples[j]
            }
            avgX /= avgLen
            avgY /= avgLen

            val rangeOffs = (safeStart + floor(i * bucketSize).toInt() + 1).coerceAtMost(safeEnd)
            val rangeTo = (safeStart + floor((i + 1) * bucketSize).toInt() + 1).coerceAtMost(safeEnd)

            val pointAX = aIdx.toDouble()
            val pointAY = samples[aIdx].toDouble()

            var maxArea = -1.0
            var maxIdx = rangeOffs

            for (j in rangeOffs until rangeTo) {
                val area = abs(
                    (pointAX - avgX) * (samples[j] - pointAY) -
                        (pointAX - j) * (avgY - pointAY)
                ) * 0.5
                if (area > maxArea) {
                    maxArea = area
                    maxIdx = j
                }
            }

            out.add(WavePoint(maxIdx, samples[maxIdx]))
            aIdx = maxIdx
        }

        out.add(WavePoint(safeEnd, samples[safeEnd]))
        return out
    }
}