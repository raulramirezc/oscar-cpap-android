package com.oscarcpap.android.ui

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material.icons.rounded.ZoomOutMap
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.oscarcpap.android.data.RespEvent
import com.oscarcpap.android.data.SessionMetadata
import com.oscarcpap.android.nativebridge.OscarNativeBridge
import java.util.Locale
import kotlin.math.abs

val BgDeep = Color(0xFF070B14)
val CardSurface = Color(0xFF111827)
val CardElevated = Color(0xFF182235)
val DividerLine = Color(0xFF23304A)
val FlowCyan = Color(0xFF38BDF8)
val PressViolet = Color(0xFFA78BFA)
val LeakEmerald = Color(0xFF34D399)
val Spo2Rose = Color(0xFFF472B6)
val EventOA = Color(0xFFFB7185)
val EventCA = Color(0xFFFBBF24)
val EventH = Color(0xFF60A5FA)
val TextSecondary = Color(0xFF94A3B8)

@Composable
fun WaveformWorkspace(
    session: SessionMetadata,
    viewStartSec: MutableFloatState,
    viewSpanSec: MutableFloatState,
    modifier: Modifier = Modifier
) {
    var inspectorMode by remember { mutableStateOf(false) }
    var crosshairSec by remember(session.id) { mutableStateOf<Float?>(null) }

    var showPress by remember { mutableStateOf(true) }
    var showLeak by remember { mutableStateOf(true) }
    var showSpo2 by remember(session.id) { mutableStateOf(session.spo2Count > 0) }

    val start = viewStartSec.floatValue
    val span = viewSpanSec.floatValue
    val end = (start + span).coerceAtMost(session.durationSec)

    Column(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(CardSurface)
            .border(1.dp, DividerLine, RoundedCornerShape(16.dp))
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // Fila superior: Ventana temporal + Controles de Zoom + Modo Inspector / S-Pen
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column {
                Text(
                    text = "${formatClock(start)} – ${formatClock(end)}  (${formatSpan(span)})",
                    color = Color.White,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = FontFamily.Monospace
                )
                Text(
                    text = if (span <= 120f) "Respiracion a respiracion · LTTB C++" else "Pellizca para zoom · S-Pen para cursor",
                    color = TextSecondary,
                    fontSize = 10.sp
                )
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                SmallChip(
                    label = if (inspectorMode) "Inspector ON" else "Inspector",
                    active = inspectorMode,
                    accent = EventCA
                ) {
                    inspectorMode = !inspectorMode
                    if (!inspectorMode) crosshairSec = null
                }
                SmallChip("Todo", active = span >= session.durationSec * 0.98f) {
                    viewStartSec.floatValue = 0f
                    viewSpanSec.floatValue = session.durationSec
                }
                SmallChip("1h", active = abs(span - 3600f) < 60f) {
                    setCenteredSpan(session, viewStartSec, viewSpanSec, 3600f)
                }
                SmallChip("10m", active = abs(span - 600f) < 15f) {
                    setCenteredSpan(session, viewStartSec, viewSpanSec, 600f)
                }
                SmallChip("1m", active = abs(span - 60f) < 5f) {
                    setCenteredSpan(session, viewStartSec, viewSpanSec, 60f)
                }
            }
        }

        // Minimap Overview Scrubber de toda la noche
        NightScrubberBar(
            session = session,
            viewStartSec = viewStartSec,
            viewSpanSec = viewSpanSec
        )

        // HUD flotante del Inspector (cuando hay cursor activo por dedo o S-Pen)
        crosshairSec?.let { cSec ->
            InspectorHudBar(session = session, timeSec = cSec) {
                crosshairSec = null
            }
        }

        // Lienzo multitrazado sincronizado
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .clip(RoundedCornerShape(12.dp))
                .background(BgDeep)
                // Deteccion automatica de Stylus / S-Pen (hover o arrastre directo sin activar boton)
                .pointerInput(session.id, start, span) {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull() ?: continue
                            if (change.type == PointerType.Stylus &&
                                (event.type == PointerEventType.Move || event.type == PointerEventType.Press)
                            ) {
                                val frac = (change.position.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                                crosshairSec = (viewStartSec.floatValue + frac * viewSpanSec.floatValue)
                                    .coerceIn(0f, session.durationSec)
                            }
                        }
                    }
                }
                // Gestos tactiles: Inspector o Pan/Zoom
                .pointerInput(session.id, inspectorMode) {
                    if (inspectorMode) {
                        detectHorizontalDragGestures { change, _ ->
                            val frac = (change.position.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                            crosshairSec = (viewStartSec.floatValue + frac * viewSpanSec.floatValue)
                                .coerceIn(0f, session.durationSec)
                        }
                    } else {
                        detectTransformGestures { _, pan, zoom, _ ->
                            val oldSpan = viewSpanSec.floatValue
                            val newSpan = (oldSpan / zoom).coerceIn(15f, session.durationSec.coerceAtLeast(15f))
                            val center = viewStartSec.floatValue + oldSpan * 0.5f
                            val panSec = -(pan.x / size.width.coerceAtLeast(1)) * newSpan
                            val newStart = (center - newSpan * 0.5f + panSec)
                                .coerceIn(0f, (session.durationSec - newSpan).coerceAtLeast(0f))
                            viewSpanSec.floatValue = newSpan
                            viewStartSec.floatValue = newStart
                        }
                    }
                }
                .pointerInput(session.id, inspectorMode) {
                    detectTapGestures { offset ->
                        if (inspectorMode) {
                            val frac = (offset.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                            crosshairSec = (viewStartSec.floatValue + frac * viewSpanSec.floatValue)
                                .coerceIn(0f, session.durationSec)
                        }
                    }
                }
        ) {
            Column(modifier = Modifier.fillMaxSize().padding(horizontal = 8.dp, vertical = 6.dp)) {
                NativeTrackCanvas(
                    sessionId = session.id,
                    trackId = OscarNativeBridge.TRACK_FLOW,
                    label = "FLUJO RESPIRATORIO (L/min)",
                    lineColor = FlowCyan,
                    durationSec = session.durationSec,
                    viewStartSec = start,
                    viewSpanSec = span,
                    crosshairSec = crosshairSec,
                    events = session.events,
                    showZeroLine = true,
                    thresholdLine = null,
                    modifier = Modifier.weight(1.7f).fillMaxWidth()
                )

                if (showPress && session.pressCount > 0) {
                    HorizontalDivider(color = DividerLine, thickness = 1.dp)
                    NativeTrackCanvas(
                        sessionId = session.id,
                        trackId = OscarNativeBridge.TRACK_PRESSURE,
                        label = "PRESION MASCARA (cmH₂O)",
                        lineColor = PressViolet,
                        durationSec = session.durationSec,
                        viewStartSec = start,
                        viewSpanSec = span,
                        crosshairSec = crosshairSec,
                        events = emptyList(),
                        showZeroLine = false,
                        thresholdLine = null,
                        modifier = Modifier.weight(1f).fillMaxWidth()
                    )
                }

                if (showLeak && session.leakCount > 0) {
                    HorizontalDivider(color = DividerLine, thickness = 1.dp)
                    NativeTrackCanvas(
                        sessionId = session.id,
                        trackId = OscarNativeBridge.TRACK_LEAK,
                        label = "FUGA (L/min) · Umbral 24 L/m",
                        lineColor = LeakEmerald,
                        durationSec = session.durationSec,
                        viewStartSec = start,
                        viewSpanSec = span,
                        crosshairSec = crosshairSec,
                        events = emptyList(),
                        showZeroLine = false,
                        thresholdLine = 24f,
                        modifier = Modifier.weight(0.95f).fillMaxWidth()
                    )
                }

                if (showSpo2 && session.spo2Count > 0) {
                    HorizontalDivider(color = DividerLine, thickness = 1.dp)
                    NativeTrackCanvas(
                        sessionId = session.id,
                        trackId = OscarNativeBridge.TRACK_SPO2,
                        label = "SpO₂ (%) · Umbral 90%",
                        lineColor = Spo2Rose,
                        durationSec = session.durationSec,
                        viewStartSec = start,
                        viewSpanSec = span,
                        crosshairSec = crosshairSec,
                        events = emptyList(),
                        showZeroLine = false,
                        thresholdLine = 90f,
                        modifier = Modifier.weight(0.85f).fillMaxWidth()
                    )
                }
            }
        }

        // Selector rapido de pistas visibles
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Pistas:", color = TextSecondary, fontSize = 11.sp)
            SmallChip("Flujo", active = true, accent = FlowCyan) {}
            if (session.pressCount > 0) {
                SmallChip("Presion", active = showPress, accent = PressViolet) { showPress = !showPress }
            }
            if (session.leakCount > 0) {
                SmallChip("Fuga", active = showLeak, accent = LeakEmerald) { showLeak = !showLeak }
            }
            if (session.spo2Count > 0) {
                SmallChip("SpO2", active = showSpo2, accent = Spo2Rose) { showSpo2 = !showSpo2 }
            }
        }
    }
}

@Composable
private fun NightScrubberBar(
    session: SessionMetadata,
    viewStartSec: MutableFloatState,
    viewSpanSec: MutableFloatState
) {
    val overview = remember(session.id) {
        OscarNativeBridge.nativeDecimateTrack(
            OscarNativeBridge.TRACK_FLOW,
            0f,
            session.durationSec,
            240
        )
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(26.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(BgDeep)
            .border(1.dp, DividerLine, RoundedCornerShape(8.dp))
            .pointerInput(session.id) {
                detectTapGestures { offset ->
                    val frac = (offset.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                    val span = viewSpanSec.floatValue
                    val targetCenter = frac * session.durationSec
                    viewStartSec.floatValue = (targetCenter - span * 0.5f)
                        .coerceIn(0f, (session.durationSec - span).coerceAtLeast(0f))
                }
            }
    ) {
        Canvas(modifier = Modifier.fillMaxSize().padding(horizontal = 4.dp, vertical = 3.dp)) {
            if (overview.size >= 4) {
                var maxAbs = 1f
                var i = 1
                while (i < overview.size) {
                    maxAbs = maxOf(maxAbs, abs(overview[i]))
                    i += 2
                }
                val midY = size.height * 0.5f
                i = 0
                while (i + 1 < overview.size) {
                    val x = overview[i] * size.width
                    val h = (abs(overview[i + 1]) / maxAbs) * (size.height * 0.45f)
                    drawLine(FlowCyan.copy(alpha = 0.45f), Offset(x, midY - h), Offset(x, midY + h), 1.5f)
                    i += 2
                }
            }

            // Marcas de eventos en el minimap
            for (ev in session.events) {
                val ex = (ev.timeSec / session.durationSec.coerceAtLeast(1f)) * size.width
                val c = eventColor(ev.type)
                drawLine(c.copy(alpha = 0.85f), Offset(ex, 0f), Offset(ex, 5f), 2f)
            }

            // Ventana visible actual
            val leftFrac = (viewStartSec.floatValue / session.durationSec.coerceAtLeast(1f)).coerceIn(0f, 1f)
            val widthFrac = (viewSpanSec.floatValue / session.durationSec.coerceAtLeast(1f)).coerceIn(0.02f, 1f)
            val rectX = leftFrac * size.width
            val rectW = (widthFrac * size.width).coerceAtLeast(10f)
            drawRect(
                color = Color.White.copy(alpha = 0.14f),
                topLeft = Offset(rectX, 0f),
                size = Size(rectW, size.height)
            )
            drawRect(
                color = FlowCyan,
                topLeft = Offset(rectX, 0f),
                size = Size(rectW, size.height),
                style = Stroke(width = 1.5f)
            )
        }
    }
}

@Composable
private fun InspectorHudBar(
    session: SessionMetadata,
    timeSec: Float,
    onDismiss: () -> Unit
) {
    val flowVal = remember(session.id, timeSec) {
        OscarNativeBridge.nativeSampleAt(OscarNativeBridge.TRACK_FLOW, timeSec)
    }
    val pressVal = remember(session.id, timeSec) {
        OscarNativeBridge.nativeSampleAt(OscarNativeBridge.TRACK_PRESSURE, timeSec)
    }
    val leakVal = remember(session.id, timeSec) {
        OscarNativeBridge.nativeSampleAt(OscarNativeBridge.TRACK_LEAK, timeSec)
    }
    val spo2Val = remember(session.id, timeSec) {
        OscarNativeBridge.nativeSampleAt(OscarNativeBridge.TRACK_SPO2, timeSec)
    }
    val activeEv = remember(session.id, timeSec) {
        session.events.firstOrNull { timeSec >= it.timeSec && timeSec <= it.timeSec + it.durationSec }
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(CardElevated)
            .border(1.dp, EventCA.copy(alpha = 0.6f), RoundedCornerShape(10.dp))
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                formatClock(timeSec),
                color = EventCA,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
                fontSize = 12.sp
            )
            if (!flowVal.isNaN()) {
                Text("Flujo: ${String.format(Locale.US, "%.1f", flowVal)}", color = FlowCyan, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
            }
            if (!pressVal.isNaN()) {
                Text("P: ${String.format(Locale.US, "%.1f", pressVal)}", color = PressViolet, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
            }
            if (!leakVal.isNaN()) {
                Text("Fuga: ${String.format(Locale.US, "%.1f", leakVal)}", color = LeakEmerald, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
            }
            if (!spo2Val.isNaN() && spo2Val > 50f) {
                Text("SpO2: ${String.format(Locale.US, "%.0f%%", spo2Val)}", color = Spo2Rose, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
            }
            if (activeEv != null) {
                Text(
                    "${activeEv.type} (${activeEv.durationSec.toInt()}s)",
                    color = eventColor(activeEv.type),
                    fontWeight = FontWeight.Bold,
                    fontSize = 11.sp
                )
            }
        }
        Text(
            "✕",
            color = TextSecondary,
            fontSize = 13.sp,
            modifier = Modifier.clickable(onClick = onDismiss).padding(horizontal = 4.dp)
        )
    }
}

@Composable
private fun NativeTrackCanvas(
    sessionId: String,
    trackId: Int,
    label: String,
    lineColor: Color,
    durationSec: Float,
    viewStartSec: Float,
    viewSpanSec: Float,
    crosshairSec: Float?,
    events: List<RespEvent>,
    showZeroLine: Boolean,
    thresholdLine: Float?,
    modifier: Modifier
) {
    val axisPaint = remember {
        Paint().apply {
            color = android.graphics.Color.argb(185, 148, 163, 184)
            textSize = 24f
            typeface = Typeface.MONOSPACE
            isAntiAlias = true
        }
    }
    val flagPaint = remember {
        Paint().apply {
            color = android.graphics.Color.WHITE
            textSize = 22f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            isAntiAlias = true
        }
    }

    Box(modifier = modifier.padding(vertical = 3.dp)) {
        Text(
            text = label,
            color = TextSecondary,
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.align(Alignment.TopStart)
        )
        Canvas(modifier = Modifier.fillMaxSize().padding(top = 14.dp)) {
            if (durationSec <= 0f || size.width < 10f || size.height < 10f) return@Canvas
            val targetPts = (size.width / 2.2f).toInt().coerceIn(140, 1400)
            val xy = OscarNativeBridge.nativeDecimateTrack(
                trackId,
                viewStartSec,
                (viewStartSec + viewSpanSec).coerceAtMost(durationSec),
                targetPts
            )
            if (xy.size < 4) return@Canvas

            var minVal = Float.MAX_VALUE
            var maxVal = -Float.MAX_VALUE
            var k = 1
            while (k < xy.size) {
                val v = xy[k]
                if (v < minVal) minVal = v
                if (v > maxVal) maxVal = v
                k += 2
            }
            if (thresholdLine != null) {
                minVal = minOf(minVal, thresholdLine - 2f)
                maxVal = maxOf(maxVal, thresholdLine + 2f)
            }
            if (maxVal - minVal < 0.01f) {
                maxVal += 1f
                minVal -= 1f
            }
            val pad = (maxVal - minVal) * 0.08f
            minVal -= pad
            maxVal += pad

            // Bandas y banderas de eventos OSCAR-style
            for (ev in events) {
                if (ev.timeSec + ev.durationSec < viewStartSec || ev.timeSec > viewStartSec + viewSpanSec) continue
                val x1 = ((ev.timeSec - viewStartSec) / viewSpanSec) * size.width
                val w = ((ev.durationSec / viewSpanSec) * size.width).coerceAtLeast(3f)
                val c = eventColor(ev.type)
                drawRect(
                    color = c.copy(alpha = 0.22f),
                    topLeft = Offset(x1.coerceAtLeast(0f), 0f),
                    size = Size(w, size.height)
                )
                drawLine(c, Offset(x1.coerceAtLeast(0f), 0f), Offset(x1.coerceAtLeast(0f), size.height), 1.5f)
                if (viewSpanSec <= 1800f && x1 >= 0f && x1 < size.width - 40f) {
                    drawContext.canvas.nativeCanvas.drawText(
                        "${ev.type} ${ev.durationSec.toInt()}s",
                        x1 + 4f,
                        22f,
                        flagPaint
                    )
                }
            }

            // Linea de cero para flujo
            if (showZeroLine && minVal < 0f && maxVal > 0f) {
                val zeroY = size.height * (1f - (0f - minVal) / (maxVal - minVal))
                drawLine(DividerLine, Offset(0f, zeroY), Offset(size.width, zeroY), 1.2f)
            }

            // Linea de umbral clinico (24 L/m fuga o 90% SpO2)
            if (thresholdLine != null && thresholdLine in minVal..maxVal) {
                val ty = size.height * (1f - (thresholdLine - minVal) / (maxVal - minVal))
                drawLine(
                    color = EventOA.copy(alpha = 0.65f),
                    start = Offset(0f, ty),
                    end = Offset(size.width, ty),
                    strokeWidth = 1.2f,
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f), 0f)
                )
            }

            // Trazo principal
            val path = Path()
            var i = 0
            while (i + 1 < xy.size) {
                val px = xy[i] * size.width
                val py = size.height * (1f - (xy[i + 1] - minVal) / (maxVal - minVal))
                if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
                i += 2
            }
            drawPath(path, color = lineColor, style = Stroke(width = 2.1f))

            // Etiquetas de escala min/max discretas a la derecha
            drawContext.canvas.nativeCanvas.drawText(
                String.format(Locale.US, "%.1f", maxVal),
                size.width - 74f,
                22f,
                axisPaint
            )
            drawContext.canvas.nativeCanvas.drawText(
                String.format(Locale.US, "%.1f", minVal),
                size.width - 74f,
                size.height - 6f,
                axisPaint
            )

            // Crosshair sincronizado
            if (crosshairSec != null && crosshairSec in viewStartSec..(viewStartSec + viewSpanSec)) {
                val cx = ((crosshairSec - viewStartSec) / viewSpanSec) * size.width
                drawLine(EventCA, Offset(cx, 0f), Offset(cx, size.height), 2f)
            }
        }
    }
}

@Composable
fun SmallChip(
    label: String,
    active: Boolean,
    accent: Color = FlowCyan,
    onClick: () -> Unit
) {
    val bg = if (active) accent.copy(alpha = 0.22f) else BgDeep
    val border = if (active) accent else DividerLine
    val fg = if (active) accent else TextSecondary
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(7.dp))
            .background(bg)
            .border(1.dp, border, RoundedCornerShape(7.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 4.dp)
    ) {
        Text(label, color = fg, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
    }
}

fun eventColor(type: String): Color = when (type) {
    "OA", "UA" -> EventOA
    "CA" -> EventCA
    else -> EventH
}

fun setCenteredSpan(
    session: SessionMetadata,
    viewStartSec: MutableFloatState,
    viewSpanSec: MutableFloatState,
    targetSpan: Float
) {
    val clamped = targetSpan.coerceAtMost(session.durationSec.coerceAtLeast(15f))
    val center = viewStartSec.floatValue + viewSpanSec.floatValue * 0.5f
    viewSpanSec.floatValue = clamped
    viewStartSec.floatValue = (center - clamped * 0.5f)
        .coerceIn(0f, (session.durationSec - clamped).coerceAtLeast(0f))
}

fun formatClock(sec: Float): String {
    val total = sec.toInt().coerceAtLeast(0)
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return String.format(Locale.US, "%02d:%02d:%02d", h, m, s)
}

fun formatSpan(sec: Float): String = when {
    sec >= 3600f -> String.format(Locale.US, "%.1fh", sec / 3600f)
    sec >= 60f -> String.format(Locale.US, "%.0fm", sec / 60f)
    else -> String.format(Locale.US, "%.0fs", sec)
}