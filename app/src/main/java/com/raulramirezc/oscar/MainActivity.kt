package com.raulramirezc.oscar

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.raulramirezc.oscar.native.OscarEngine

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val engine = OscarEngine()
        val loaded = engine.nativeLoadProfile(filesDir.absolutePath)
        val sampleCount = engine.getFlowSamples()?.capacity() ?: 0

        setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    Column(
                        modifier = Modifier.fillMaxSize().padding(24.dp),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text("OSCAR CPAP Android Core", style = MaterialTheme.typography.headlineMedium)
                        Spacer(modifier = Modifier.height(16.dp))
                        Text("Motor C++ NDK activo: $loaded")
                        Text("Muestras en DirectByteBuffer: $sampleCount")
                    }
                }
            }
        }
    }
}