package com.oscarcpap.android.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.oscarcpap.android.data.NightSummary
import com.oscarcpap.android.data.RespEvent
import com.oscarcpap.android.data.SessionMetadata
import java.util.Locale

@Composable
fun TherapyScoreCard(session: SessionMetadata) {
    val scoreColor = when {
        session.score >= 85 -> LeakEmerald
        session.score >= 65 -> EventCA
        else -> EventOA
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(CardSurface)
            .border(1.dp, DividerLine, RoundedCornerShape(14.dp))
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box(modifier = Modifier.size(64.dp), contentAlignment = Alignment.Center) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val stroke = Stroke(width = 7.dp.toPx(), cap = StrokeCap.Round)
                drawArc(DividerLine, 0f, 360f, false, style = stroke)
                drawArc(scoreColor, -90f, (session.score / 100f) * 360f, false, style = stroke)
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("${session.score}", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                Text("SCORE", color = TextSecondary, fontSize = 8.sp)
            }
        }

        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                MetricMini("IAH", String.format(Locale.US, "%.2f", session.ahi), if (session.ahi < 5f) FlowCyan else EventOA)
                MetricMini("USO", String.format(Locale.US, "%.1fh", session.hours), LeakEmerald)
                MetricMini("P95", String.format(Locale.US, "%.1f", session.press95), PressViolet)
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(
                    "OA ${String.format(Locale.US, "%.1f", session.oai)} · CA ${String.format(Locale.US, "%.1f", session.cai)} · H ${String.format(Locale.US, "%.1f", session.hi)}",
                    color = TextSecondary,
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace
                )
                Text(
                    "Fuga95 ${String.format(Locale.US, "%.0f", session.leak95)} L/m",
                    color = if (session.leak95 > 24f) EventOA else LeakEmerald,
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace
                )
            }
        }
    }
}

@Composable
private fun MetricMini(label: String, value: String, color: Color) {
    Column {
        Text(label, color = TextSecondary, fontSize = 9.sp)
        Text(value, color = color, fontSize = 15.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
    }
}

@Composable
fun LongitudinalPanel(
    history: List<NightSummary>,
    selectedId: String,
    onSelectNight: (NightSummary) -> Unit
) {
    var metric by remember { mutableIntStateOf(0) } // 0=IAH, 1=Uso, 2=Fuga95, 3=P95
    val recent = remember(history) { history.takeLast(14) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(CardSurface)
            .border(1.dp, DividerLine, RoundedCornerShape(14.dp))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                "Longitudinal (${recent.size} noches)",
                color = Color.White,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold
            )
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                SmallChip("IAH", metric == 0, FlowCyan) { metric = 0 }
                SmallChip("Uso", metric == 1, LeakEmerald) { metric = 1 }
                SmallChip("Fuga", metric == 2, EventCA) { metric = 2 }
                SmallChip("P95", metric == 3, PressViolet) { metric = 3 }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth().height(92.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.Bottom
        ) {
            val maxVal = when (metric) {
                0 -> (recent.maxOfOrNull { it.ahi } ?: 5f).coerceAtLeast(5f)
                1 -> (recent.maxOfOrNull { it.hours } ?: 8f).coerceAtLeast(8f)
                2 -> (recent.maxOfOrNull { it.leak95 } ?: 24f).coerceAtLeast(24f)
                else -> (recent.maxOfOrNull { it.press95 } ?: 14f).coerceAtLeast(14f)
            }

            for (item in recent) {
                val isSelected = item.id == selectedId
                val v = when (metric) {
                    0 -> item.ahi
                    1 -> item.hours
                    2 -> item.leak95
                    else -> item.press95
                }
                val frac = (v / maxVal).coerceIn(0.08f, 1f)
                val barColor = when (metric) {
                    0 -> if (item.ahi < 2f) LeakEmerald else if (item.ahi < 5f) FlowCyan else EventOA
                    1 -> if (item.hours >= 7f) LeakEmerald else EventCA
                    2 -> if (item.leak95 <= 24f) FlowCyan else EventOA
                    else -> PressViolet
                }

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(4.dp))
                        .background(if (isSelected) Color.White.copy(alpha = 0.08f) else Color.Transparent)
                        .clickable { onSelectNight(item) }
                        .padding(top = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Bottom
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.76f)
                            .fillMaxHeight(frac * 0.78f)
                            .clip(RoundedCornerShape(topStart = 3.dp, topEnd = 3.dp))
                            .background(barColor)
                            .border(
                                width = if (isSelected) 1.5.dp else 0.dp,
                                color = if (isSelected) Color.White else Color.Transparent,
                                shape = RoundedCornerShape(topStart = 3.dp, topEnd = 3.dp)
                            )
                    )
                    Spacer(Modifier.height(3.dp))
                    Text(
                        item.dateLabel.takeLast(2),
                        color = if (isSelected) Color.White else TextSecondary,
                        fontSize = 8.sp,
                        maxLines = 1
                    )
                }
            }
        }
    }
}

@Composable
fun EventsFilterCard(
    events: List<RespEvent>,
    modifier: Modifier = Modifier,
    onSelect: (RespEvent) -> Unit
) {
    var filter by remember { mutableStateOf("ALL") }
    val filtered = remember(events, filter) {
        if (filter == "ALL") events else events.filter { it.type == filter }
    }

    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(CardSurface)
            .border(1.dp, DividerLine, RoundedCornerShape(14.dp))
            .padding(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                "Eventos (${filtered.size})",
                color = Color.White,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold
            )
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                SmallChip("Todos", filter == "ALL") { filter = "ALL" }
                SmallChip("OA", filter == "OA", EventOA) { filter = "OA" }
                SmallChip("CA", filter == "CA", EventCA) { filter = "CA" }
                SmallChip("H", filter == "H", EventH) { filter = "H" }
            }
        }
        Spacer(Modifier.height(6.dp))
        if (filtered.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("Sin eventos en esta categoria", color = TextSecondary, fontSize = 12.sp)
            }
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                items(filtered) { ev ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(BgDeep)
                            .clickable { onSelect(ev) }
                            .padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            ev.type,
                            color = eventColor(ev.type),
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp,
                            modifier = Modifier.width(30.dp)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(ev.label, color = Color.White, fontSize = 12.sp, maxLines = 1)
                            Text("Duracion: ${ev.durationSec.toInt()}s", color = TextSecondary, fontSize = 10.sp)
                        }
                        Text(
                            formatClock(ev.timeSec),
                            color = TextSecondary,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                }
            }
        }
    }
}