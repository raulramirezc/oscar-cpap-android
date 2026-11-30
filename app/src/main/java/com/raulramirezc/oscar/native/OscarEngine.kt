package com.raulramirezc.oscar.native

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer

class OscarEngine {
    companion object {
        init {
            System.loadLibrary("oscar_core")
        }
    }

    external fun nativeLoadProfile(internalStoragePath: String): Boolean
    private external fun nativeGetFlowDirectBuffer(): ByteBuffer?

    fun getFlowSamples(): FloatBuffer? {
        val directBuffer = nativeGetFlowDirectBuffer() ?: return null
        return directBuffer
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
    }
}