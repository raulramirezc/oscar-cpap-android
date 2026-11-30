package com.oscarcpap.android

import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.documentfile.provider.DocumentFile
import com.oscarcpap.android.data.CpapSession
import com.oscarcpap.android.data.EdfParser
import com.oscarcpap.android.data.LttbDecimator
import com.oscarcpap.android.data.RespEvent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

private val BgDark = Color(0xFF0A0F1E)
private val CardDark = Color(0xFF131B2E)
private val BorderDark = Color(0xFF23304C)
private val CyanFlow = Color(0xFF38BDF8)
private val VioletPress = Color(0xFFA78BFA)
private val EmeraldLeak = Color(0xFF34D399)
private val CoralOA = Color(0xFFFB7185)
private val AmberCA = Color(0xFFFBBF24)
private val TextMuted = Color(0xFF94A3B8)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    background = BgDark,
                    surface = CardDark,
                    primary = CyanFlow
                )
            ) {
                OscarCpapScreen()
            }
        }
    }
}

@Composable
fun OscarCpapScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var session by remember { mutableStateOf(EdfParser.generateDemoSession()) }
    var statusMsg by remember { mutableStateOf(session.sourceInfo) }
    var isLoading by remember { mutableStateOf(false) }

    val viewStartSec = remember { mutableFloatStateOf(0f) }
    val viewSpanSec = remember { mutableFloatStateOf(session.durationSec) }

    fun loadUri(uri: Uri, displayName: String) {
        scope.launch {
            isLoading = true
            statusMsg = "Analizando $displayName..."
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openInputStream(uri)?.use { stream ->
                        EdfParser.parse(stream, displayName)
                    } ?: error("No se pudo abrir el flujo de lectura")
                }
            }
            result.onSuccess { parsed ->
                session = parsed
                viewStartSec.floatValue = 0f
                viewSpanSec.floatValue = parsed.durationSec
                statusMsg = parsed.sourceInfo
            }.onFailure { err ->
                statusMsg = "Error EDF: ${err.message}"
            }
            isLoading = false
        }
    }

    val openEdfLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            val name = DocumentFile.fromSingleUri(context, uri)?.name ?: "archivo.edf"
            loadUri(uri, name)
        }
    }

    val openFolderLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { treeUri ->
        if (treeUri != null) {
            scope.launch {
                isLoading = true
                statusMsg = "Buscando .EDF en carpeta SD..."
                val found = withContext(Dispatchers.IO) {
                    val root = DocumentFile.fromTreeUri(context, treeUri)
                    findLatestEdf(root)
                }
                if (found != null) {
                    loadUri(found.uri, found.name ?: "BRP.edf")
                } else {
                    statusMsg = "No se encontraron archivos .edf en la carpeta seleccionada"
                    isLoading = false
                }
            }
        }
    }

    fun focusEvent(ev: RespEvent) {
        val targetSpan = 90f.coerceAtMost(session.durationSec)
        val start = (ev.timeSec - targetSpan * 0.45f)
            .coerceIn(0f, (session.durationSec - targetSpan).coerceAtLeast(0f))
        viewSpanSec.floatValue = targetSpan
        viewStartSec.floatValue = start
    }

    Surface(
        modifier = Modifier
            .fillMaxSize()
            .background(BgDark)
            .statusBarsPadding()
            .navigationBarsPadding(),
        color = BgDark
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize().padding(12.dp)) {
            val isExpanded = maxWidth >= 600.dp

            if (isExpanded) {
                Row(
                    modifier = Modifier.fillMaxSize(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    // Panel izquierdo (KPIs + 14 días + Eventos)
                    Column(
                        modifier = Modifier.width(310.dp).fillMaxHeight(),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        HeaderControls(
                            title = session.title,
                            status = statusMsg,
                            isLoading = isLoading,
                            onPickEdf = { openEdfLauncher.launch(arrayOf("*/*")) },
                            onPickFolder = { openFolderLauncher.launch(null) }
                        )
                        KpiRow(session)
                        LongitudinalChart(session)
                        EventsListCard(
                            events = session.events,
                            modifier = Modifier.weight(1f),
                            onSelect = { focusEvent(it) }
                        )
                    }

                    // Panel derecho (Gráficas sincronizadas de alta densidad)
                    WaveformWorkspace(
                        session = session,
                        viewStartSec = viewStartSec,
                        viewSpanSec = viewSpanSec,
                        modifier = Modifier.weight(1f).fillMaxHeight()
                    )
                }
            } else {
                // Vista compacta (pantalla externa plegada)
                Column(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    HeaderControls(
                        title = session.title,
                        status = statusMsg,
                        isLoading = isLoading,
                        onPickEdf = { openEdfLauncher.launch(arrayOf("*/*")) },
                        onPickFolder = { openFolderLauncher.launch(null) }
                    )
                    KpiRow(session)
                    WaveformWorkspace(
                        session = session,
                        viewStartSec = viewStartSec,
                        viewSpanSec = viewSpanSec,
                        modifier = Modifier.weight(1.3f).fillMaxWidth()
                    )
                    EventsListCard(
                        events = session.events,
                        modifier = Modifier.weight(0.7f).fillMaxWidth(),
                        onSelect = { focusEvent(it) }
                    )
                }
            }
        }
    }
}

private fun findLatestEdf(dir: DocumentFile?, depth: Int = 0): DocumentFile? {
    if (dir == null || depth > 3) return null
    val children = dir.listFiles()
    val directEdf = children
        .filter { it.isFile && (it.name?.endsWith(".edf", ignoreCase = true) == true) }
        .sortedByDescending { it.length() }
    val brp = directEdf.firstOrNull { it.name?.contains("BRP", ignoreCase = true) == true }
    if (brp != null) return brp
    if (directEdf.isNotEmpty()) return directEdf.first()

    val subdirs = children.filter { it.isDirectory }.sortedByDescending { it.name ?: "" }
    for (sub in subdirs) {
        val match = findLatestEdf(sub, depth + 1)
        if (match != null) return match
    }
    return null
}

@Composable
private fun HeaderControls(
    title: String,
    status: String,
    isLoading: Boolean,
    onPickEdf: () -> Unit,
    onPickFolder: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(CardDark)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "OSCAR × SleepHQ",
                    color = CyanFlow,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.sp
                )
                Text(
                    text = title,
                    color = Color.White,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1
                )
            }
            if (isLoading) {
                CircularProgressIndicator(
                    modifier = Modifier.size(18.dp),
                    strokeWidth = 2.dp,
                    color = CyanFlow
                )
            }
        }
        Text(text = status, color = TextMuted, fontSize = 11.sp, maxLines = 2)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = onPickEdf,
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(vertical = 6.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF0EA5E9))
            ) {
                Text("Abrir .EDF", fontSize = 12.sp, color = Color.Black, fontWeight = FontWeight.Bold)
            }
            OutlinedButton(
                onClick = onPickFolder,
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(vertical = 6.dp)
            ) {
                Text("Carpeta SD", fontSize = 12.sp, color = Color.White)
            }
        }
    }
}

@Composable
private fun KpiRow(session: CpapSession) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        KpiCard("IAH", String.format(Locale.US, "%.1f", session.ahi), CyanFlow, Modifier.weight(1f))
        KpiCard("P95", String.format(Locale.US, "%.1f", session.pressure95), VioletPress, Modifier.weight(1f))
        KpiCard("Fuga 95", String.format(Locale.US, "%.0f L/m", session.leak95), EmeraldLeak, Modifier.weight(1f))
    }
}

@Composable
private fun KpiCard(label: String, value: String, accent: Color, modifier: Modifier) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(CardDark)
            .padding(10.dp)
    ) {
        Text(label, color = TextMuted, fontSize = 11.sp)
        Text(value, color = accent, fontSize = 18.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
    }
}

@Composable
private fun LongitudinalChart(session: CpapSession) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(CardDark)
            .padding(12.dp)
    ) {
        Text("Tendencia Longitudinal (14 noches · IAH)", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(8.dp))
        Canvas(modifier = Modifier.fillMaxWidth().height(72.dp)) {
            val data = session.history14d
            if (data.isEmpty()) return@Canvas
            val maxAhi = (data.maxOf { it.ahi }).coerceAtLeast(5f)
            val gap = 4.dp.toPx()
            val barW = ((size.width - gap * (data.size - 1)) / data.size).coerceAtLeast(4f)
            data.forEachIndexed { i, item ->
                val h = (item.ahi / maxAhi) * size.height
                val color = when {
                    item.ahi < 2f -> EmeraldLeak
                    item.ahi < 5f -> CyanFlow
                    else -> CoralOA
                }
                drawRect(
                    color = color,
                    topLeft = Offset(i * (barW + gap), size.height - h),
                    size = Size(barW, h)
                )
            }
        }
    }
}

@Composable
private fun EventsListCard(
    events: List<RespEvent>,
    modifier: Modifier,
    onSelect: (RespEvent) -> Unit
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(CardDark)
            .padding(12.dp)
    ) {
        Text(
            "Eventos (${events.size}) · toca para zoom ±45s",
            color = Color.White,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold
        )
        Spacer(Modifier.height(6.dp))
        LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(events) { ev ->
                val badgeColor = if (ev.type == "OA") CoralOA else AmberCA
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(BgDark)
                        .clickable { onSelect(ev) }
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        ev.type,
                        color = badgeColor,
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp,
                        modifier = Modifier.width(32.dp)
                    )
                    Text(
                        ev.label,
                        color = Color.White,
                        fontSize = 12.sp,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        formatClock(ev.timeSec),
                        color = TextMuted,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace
                    )
                }
            }
        }
    }
}

@Composable
private fun WaveformWorkspace(
    session: CpapSession,
    viewStartSec: MutableFloatState,
    viewSpanSec: MutableFloatState,
    modifier: Modifier
) {
    val start = viewStartSec.floatValue
    val span = viewSpanSec.floatValue
    val end = (start + span).coerceAtMost(session.durationSec)

    Column(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(CardDark)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // Barra de tiempo y presets de zoom
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "${formatClock(start)} – ${formatClock(end)}  (Ventana: ${formatSpan(span)})",
                color = Color.White,
                fontSize = 12.sp,
                fontFamily = FontFamily.Monospace
            )
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                ZoomChip("Todo") {
                    viewStartSec.floatValue = 0f
                    viewSpanSec.floatValue = session.durationSec
                }
                ZoomChip("1h") { setCenteredSpan(session, viewStartSec, viewSpanSec, 3600f) }
                ZoomChip("10m") { setCenteredSpan(session, viewStartSec, viewSpanSec, 600f) }
                ZoomChip("2m") { setCenteredSpan(session, viewStartSec, viewSpanSec, 120f) }
            }
        }

        // Lienzo multitrazado interactivo con pinch-to-zoom y pan
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .clip(RoundedCornerShape(12.dp))
                .background(BgDark)
                .pointerInput(session.title, session.durationSec) {
                    detectTransformGestures { _, pan, zoom, _ ->
                        val oldSpan = viewSpanSec.floatValue
                        val newSpan = (oldSpan / zoom).coerceIn(20f, session.durationSec)
                        val center = viewStartSec.floatValue + oldSpan * 0.5f
                        val panSec = -(pan.x / size.width.coerceAtLeast(1)) * newSpan
                        val newStart = (center - newSpan * 0.5f + panSec)
                            .coerceIn(0f, (session.durationSec - newSpan).coerceAtLeast(0f))
                        viewSpanSec.floatValue = newSpan
                        viewStartSec.floatValue = newStart
                    }
                }
        ) {
            Column(modifier = Modifier.fillMaxSize().padding(8.dp)) {
                TrackCanvas(
                    label = "FLUJO RESPIRATORIO (L/min) · LTTB",
                    samples = session.flow,
                    durationSec = session.durationSec,
                    viewStartSec = start,
                    viewSpanSec = span,
                    lineColor = CyanFlow,
                    events = session.events,
                    showZeroLine = true,
                    modifier = Modifier.weight(1.6f).fillMaxWidth()
                )
                HorizontalDivider(color = BorderDark, thickness = 1.dp)
                TrackCanvas(
                    label = "PRESIÓN MÁSCARA (cmH₂O)",
                    samples = session.pressure,
                    durationSec = session.durationSec,
                    viewStartSec = start,
                    viewSpanSec = span,
                    lineColor = VioletPress,
                    events = emptyList(),
                    showZeroLine = false,
                    modifier = Modifier.weight(1f).fillMaxWidth()
                )
                HorizontalDivider(color = BorderDark, thickness = 1.dp)
                TrackCanvas(
                    label = "FUGA (L/min)",
                    samples = session.leak,
                    durationSec = session.durationSec,
                    viewStartSec = start,
                    viewSpanSec = span,
                    lineColor = EmeraldLeak,
                    events = emptyList(),
                    showZeroLine = false,
                    modifier = Modifier.weight(0.9f).fillMaxWidth()
                )
            }
        }
    }
}

@Composable
private fun TrackCanvas(
    label: String,
    samples: FloatArray,
    durationSec: Float,
    viewStartSec: Float,
    viewSpanSec: Float,
    lineColor: Color,
    events: List<RespEvent>,
    showZeroLine: Boolean,
    modifier: Modifier
) {
    Box(modifier = modifier.padding(vertical = 4.dp)) {
        Text(
            text = label,
            color = TextMuted,
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.align(Alignment.TopStart)
        )
        Canvas(modifier = Modifier.fillMaxSize().padding(top = 14.dp)) {
            if (samples.isEmpty() || durationSec <= 0f) return@Canvas
            val totalIdx = samples.lastIndex
            val startIdx = ((viewStartSec / durationSec) * totalIdx).toInt().coerceIn(0, totalIdx)
            val endIdx = (((viewStartSec + viewSpanSec) / durationSec) * totalIdx).toInt().coerceIn(startIdx, totalIdx)

            val targetPts = (size.width / 2f).toInt().coerceIn(120, 1400)
            val pts = LttbDecimator.decimate(samples, startIdx, endIdx, targetPts)
            if (pts.size < 2) return@Canvas

            var minVal = Float.MAX_VALUE
            var maxVal = -Float.MAX_VALUE
            for (p in pts) {
                if (p.value < minVal) minVal = p.value
                if (p.value > maxVal) maxVal = p.value
            }
            if (maxVal - minVal < 0.001f) {
                maxVal += 1f
                minVal -= 1f
            }

            // Sombreado de eventos visibles
            for (ev in events) {
                if (ev.timeSec + ev.durationSec < viewStartSec || ev.timeSec > viewStartSec + viewSpanSec) continue
                val x1 = ((ev.timeSec - viewStartSec) / viewSpanSec) * size.width
                val w = ((ev.durationSec / viewSpanSec) * size.width).coerceAtLeast(3f)
                drawRect(
                    color = (if (ev.type == "OA") CoralOA else AmberCA).copy(alpha = 0.22f),
                    topLeft = Offset(x1.coerceAtLeast(0f), 0f),
                    size = Size(w, size.height)
                )
            }

            if (showZeroLine && minVal < 0f && maxVal > 0f) {
                val zeroY = size.height * (1f - (0f - minVal) / (maxVal - minVal))
                drawLine(BorderDark, Offset(0f, zeroY), Offset(size.width, zeroY), strokeWidth = 1f)
            }

            val idxSpan = (endIdx - startIdx).coerceAtLeast(1).toFloat()
            val path = Path()
            pts.forEachIndexed { i, p ->
                val x = ((p.index - startIdx) / idxSpan) * size.width
                val y = size.height * (1f - (p.value - minVal) / (maxVal - minVal))
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            drawPath(path, color = lineColor, style = Stroke(width = 2f))
        }
    }
}

@Composable
private fun ZoomChip(text: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(BgDark)
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 4.dp)
    ) {
        Text(text, color = CyanFlow, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
    }
}

private fun setCenteredSpan(
    session: CpapSession,
    viewStartSec: MutableFloatState,
    viewSpanSec: MutableFloatState,
    targetSpan: Float
) {
    val clampedSpan = targetSpan.coerceAtMost(session.durationSec)
    val center = viewStartSec.floatValue + viewSpanSec.floatValue * 0.5f
    viewSpanSec.floatValue = clampedSpan
    viewStartSec.floatValue = (center - clampedSpan * 0.5f)
        .coerceIn(0f, (session.durationSec - clampedSpan).coerceAtLeast(0f))
}

private fun formatClock(sec: Float): String {
    val total = sec.toInt().coerceAtLeast(0)
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return String.format(Locale.US, "%02d:%02d:%02d", h, m, s)
}

private fun formatSpan(sec: Float): String = when {
    sec >= 3600f -> String.format(Locale.US, "%.1fh", sec / 3600f)
    sec >= 60f -> String.format(Locale.US, "%.0fm", sec / 60f)
    else -> String.format(Locale.US, "%.0fs", sec)
}