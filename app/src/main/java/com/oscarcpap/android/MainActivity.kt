package com.oscarcpap.android

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.oscarcpap.android.data.NightSummary
import com.oscarcpap.android.data.RespEvent
import com.oscarcpap.android.data.SessionMetadata
import com.oscarcpap.android.data.VaultManager
import com.oscarcpap.android.nativebridge.OscarNativeBridge
import com.oscarcpap.android.ui.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    background = BgDeep,
                    surface = CardSurface,
                    primary = FlowCyan
                )
            ) {
                OscarAppShell()
            }
        }
    }
}

@Composable
fun OscarAppShell() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val vault = remember { VaultManager(context) }

    var history by remember { mutableStateOf<List<NightSummary>>(emptyList()) }
    var session by remember { mutableStateOf<SessionMetadata?>(null) }
    var statusText by remember { mutableStateOf("Inicializando motor C++17 NDK...") }
    var isBusy by remember { mutableStateOf(true) }
    var compactTab by remember { mutableIntStateOf(0) } // 0=Graficas, 1=Resumen, 2=Eventos

    val viewStartSec = remember { mutableFloatStateOf(0f) }
    val viewSpanSec = remember { mutableFloatStateOf(28800f) }

    fun applySession(meta: SessionMetadata) {
        session = meta
        viewStartSec.floatValue = 0f
        viewSpanSec.floatValue = meta.durationSec.coerceAtLeast(60f)
        statusText = meta.sourceInfo
    }

    // Arranque inicial: cargar boveda real si existe; si no, generar 14 noches demo en C++
    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            val saved = vault.loadSavedIndex()
            if (saved.isNotEmpty()) {
                val latest = vault.openNight(saved.last())
                withContext(Dispatchers.Main) {
                    history = saved
                    if (latest != null) applySession(latest)
                    isBusy = false
                }
            } else {
                val demoList = vault.buildDemoHistory()
                OscarNativeBridge.nativeGenerateDemoNight(0)
                val latest = SessionMetadata.fromJson(OscarNativeBridge.nativeGetSessionJson())
                withContext(Dispatchers.Main) {
                    history = demoList
                    applySession(latest)
                    isBusy = false
                }
            }
        }
    }

    fun selectNight(summary: NightSummary) {
        scope.launch {
            isBusy = true
            statusText = "Cargando ${summary.dateLabel}..."
            val loaded = withContext(Dispatchers.IO) { vault.openNight(summary) }
            if (loaded != null) {
                applySession(loaded)
            } else {
                statusText = "No se pudo cargar ${summary.dateLabel}"
            }
            isBusy = false
        }
    }

    fun focusEvent(ev: RespEvent) {
        val current = session ?: return
        val targetSpan = 90f.coerceAtMost(current.durationSec.coerceAtLeast(15f))
        val newStart = (ev.timeSec - targetSpan * 0.45f)
            .coerceIn(0f, (current.durationSec - targetSpan).coerceAtLeast(0f))
        viewSpanSec.floatValue = targetSpan
        viewStartSec.floatValue = newStart
        compactTab = 0 // En modo plegado salta directo a las graficas
    }

    fun shareClinicalReport() {
        val current = session ?: return
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "Reporte CPAP · ${current.startDate}")
            putExtra(Intent.EXTRA_TEXT, current.toClinicalReport())
        }
        context.startActivity(Intent.createChooser(intent, "Exportar reporte clinico"))
    }

    val pickFileLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                isBusy = true
                statusText = "Importando archivo .EDF a boveda local..."
                val res = withContext(Dispatchers.IO) { runCatching { vault.importSingleEdf(uri) } }
                res.onSuccess { (meta, list) ->
                    history = list
                    applySession(meta)
                }.onFailure { err ->
                    statusText = "Error EDF: ${err.message}"
                }
                isBusy = false
            }
        }
    }

    val pickFolderLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { treeUri ->
        if (treeUri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    treeUri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
            scope.launch {
                isBusy = true
                statusText = "Escaneando carpeta SD / DATALOG..."
                val res = withContext(Dispatchers.IO) {
                    runCatching {
                        vault.syncSdFolder(treeUri) { msg ->
                            scope.launch(Dispatchers.Main) { statusText = msg }
                        }
                    }
                }
                res.onSuccess { (meta, list) ->
                    history = list
                    applySession(meta)
                }.onFailure { err ->
                    statusText = "Error SD: ${err.message}"
                }
                isBusy = false
            }
        }
    }

    val activeSession = session

    Surface(
        modifier = Modifier
            .fillMaxSize()
            .background(BgDeep)
            .statusBarsPadding()
            .navigationBarsPadding(),
        color = BgDeep
    ) {
        if (activeSession == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator(color = FlowCyan)
                    Spacer(Modifier.height(12.dp))
                    Text(statusText, color = TextSecondary, fontSize = 13.sp)
                }
            }
            return@Surface
        }

        val currentIdx = history.indexOfFirst { it.id == activeSession.id }

        BoxWithConstraints(modifier = Modifier.fillMaxSize().padding(10.dp)) {
            val isExpanded = maxWidth >= 600.dp

            if (isExpanded) {
                // ============================================
                // VISTA PLEGABLE DESPLEGADO / TABLET (2 PANELES)
                // ============================================
                Row(
                    modifier = Modifier.fillMaxSize(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Column(
                        modifier = Modifier.width(330.dp).fillMaxHeight(),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        TopCommandBar(
                            session = activeSession,
                            status = statusText,
                            isBusy = isBusy,
                            canPrev = currentIdx > 0,
                            canNext = currentIdx in 0 until history.lastIndex,
                            onPrev = { if (currentIdx > 0) selectNight(history[currentIdx - 1]) },
                            onNext = { if (currentIdx in 0 until history.lastIndex) selectNight(history[currentIdx + 1]) },
                            onPickFolder = { pickFolderLauncher.launch(null) },
                            onPickFile = { pickFileLauncher.launch(arrayOf("*/*")) },
                            onShare = { shareClinicalReport() }
                        )
                        TherapyScoreCard(activeSession)
                        LongitudinalPanel(
                            history = history,
                            selectedId = activeSession.id,
                            onSelectNight = { selectNight(it) }
                        )
                        EventsFilterCard(
                            events = activeSession.events,
                            modifier = Modifier.weight(1f),
                            onSelect = { focusEvent(it) }
                        )
                    }

                    WaveformWorkspace(
                        session = activeSession,
                        viewStartSec = viewStartSec,
                        viewSpanSec = viewSpanSec,
                        modifier = Modifier.weight(1f).fillMaxHeight()
                    )
                }
            } else {
                // ============================================
                // VISTA PLEGADA / TELEFONO COMPACTO (PESTANAS)
                // ============================================
                Column(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    TopCommandBar(
                        session = activeSession,
                        status = statusText,
                        isBusy = isBusy,
                        canPrev = currentIdx > 0,
                        canNext = currentIdx in 0 until history.lastIndex,
                        onPrev = { if (currentIdx > 0) selectNight(history[currentIdx - 1]) },
                        onNext = { if (currentIdx in 0 until history.lastIndex) selectNight(history[currentIdx + 1]) },
                        onPickFolder = { pickFolderLauncher.launch(null) },
                        onPickFile = { pickFileLauncher.launch(arrayOf("*/*")) },
                        onShare = { shareClinicalReport() }
                    )

                    Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                        when (compactTab) {
                            0 -> WaveformWorkspace(
                                session = activeSession,
                                viewStartSec = viewStartSec,
                                viewSpanSec = viewSpanSec,
                                modifier = Modifier.fillMaxSize()
                            )
                            1 -> Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                TherapyScoreCard(activeSession)
                                LongitudinalPanel(
                                    history = history,
                                    selectedId = activeSession.id,
                                    onSelectNight = { selectNight(it) }
                                )
                            }
                            else -> EventsFilterCard(
                                events = activeSession.events,
                                modifier = Modifier.fillMaxSize(),
                                onSelect = { focusEvent(it) }
                            )
                        }
                    }

                    NavigationBar(
                        containerColor = CardSurface,
                        modifier = Modifier.clip(RoundedCornerShape(14.dp)).height(62.dp)
                    ) {
                        NavigationBarItem(
                            selected = compactTab == 0,
                            onClick = { compactTab = 0 },
                            icon = { Icon(Icons.Rounded.ShowChart, contentDescription = "Graficas") },
                            label = { Text("Graficas", fontSize = 10.sp) }
                        )
                        NavigationBarItem(
                            selected = compactTab == 1,
                            onClick = { compactTab = 1 },
                            icon = { Icon(Icons.Rounded.Timeline, contentDescription = "Tendencias") },
                            label = { Text("Resumen", fontSize = 10.sp) }
                        )
                        NavigationBarItem(
                            selected = compactTab == 2,
                            onClick = { compactTab = 2 },
                            icon = { Icon(Icons.Rounded.List, contentDescription = "Eventos") },
                            label = { Text("Eventos (${activeSession.events.size})", fontSize = 10.sp) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TopCommandBar(
    session: SessionMetadata,
    status: String,
    isBusy: Boolean,
    canPrev: Boolean,
    canNext: Boolean,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onPickFolder: () -> Unit,
    onPickFile: () -> Unit,
    onShare: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(CardSurface)
            .border(1.dp, DividerLine, RoundedCornerShape(14.dp))
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    "OSCAR CPAP PRO · NDK v1.0",
                    color = FlowCyan,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.sp
                )
                Text(
                    session.title,
                    color = Color.White,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1
                )
            }

            if (isBusy) {
                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = FlowCyan)
                Spacer(Modifier.width(6.dp))
            }

            IconButton(onClick = onPrev, enabled = canPrev, modifier = Modifier.size(30.dp)) {
                Icon(Icons.Rounded.ChevronLeft, contentDescription = "Anterior", tint = if (canPrev) Color.White else DividerLine)
            }
            IconButton(onClick = onNext, enabled = canNext, modifier = Modifier.size(30.dp)) {
                Icon(Icons.Rounded.ChevronRight, contentDescription = "Siguiente", tint = if (canNext) Color.White else DividerLine)
            }
            IconButton(onClick = onShare, modifier = Modifier.size(30.dp)) {
                Icon(Icons.Rounded.Share, contentDescription = "Exportar", tint = FlowCyan)
            }
        }

        Text(status, color = TextSecondary, fontSize = 10.sp, maxLines = 1)

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = onPickFolder,
                modifier = Modifier.weight(1f).height(36.dp),
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                colors = ButtonDefaults.buttonColors(containerColor = FlowCyan)
            ) {
                Icon(Icons.Rounded.FolderOpen, contentDescription = null, tint = Color.Black, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(5.dp))
                Text("Sincronizar SD", color = Color.Black, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            }
            OutlinedButton(
                onClick = onPickFile,
                modifier = Modifier.weight(1f).height(36.dp),
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
            ) {
                Icon(Icons.Rounded.InsertDriveFile, contentDescription = null, tint = Color.White, modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(5.dp))
                Text("Abrir .EDF", color = Color.White, fontSize = 11.sp)
            }
        }
    }
}