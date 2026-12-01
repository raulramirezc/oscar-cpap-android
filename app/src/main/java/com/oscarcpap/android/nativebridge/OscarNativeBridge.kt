package com.oscarcpap.android.nativebridge

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer

object OscarNativeBridge {
    init {
        System.loadLibrary("oscar_core")
    }

    const val TRACK_FLOW = 0
    const val TRACK_PRESSURE = 1
    const val TRACK_LEAK = 2
    const val TRACK_SPO2 = 3

    external fun nativeGenerateDemoNight(dayOffset: Int): Boolean
    external fun nativeLoadSingleEdf(filePath: String, nightLabel: String): Boolean
    external fun nativeLoadNightDirectory(dirPath: String, nightLabel: String): Boolean
    external fun nativeGetSessionJson(): String
    external fun nativeDecimateTrack(trackId: Int, startSec: Float, endSec: Float, targetPoints: Int): FloatArray
    external fun nativeSampleAt(trackId: Int, timeSec: Float): Float
    external fun nativeGetTrackDirectBuffer(trackId: Int): ByteBuffer?

    fun getZeroCopyFloatBuffer(trackId: Int): FloatBuffer? {
        val bb = nativeGetTrackDirectBuffer(trackId) ?: return null
        return bb.order(ByteOrder.nativeOrder()).asFloatBuffer()
    }
}