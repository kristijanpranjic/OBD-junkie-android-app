package com.example.obdgauges

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog

/** "Customize Gauges": one row per gauge with a checkbox. Ticked = shown on the main screen. */
@Composable
fun CustomizeScreen(
    hidden: Set<String>,
    onToggle: (label: String, visible: Boolean) -> Unit,
    onBack: () -> Unit,
    onAddMore: () -> Unit = {},
    addMoreMessage: String? = null,
    onDismissAddMore: () -> Unit = {},
) {
    val font = rememberMfdFont()
    var message by remember { mutableStateOf<String?>(null) }
    val tickedCount = Gauges.all.count { it.label !in hidden }

    message?.let { text ->
        // same look as the adapter picker that opens from CONNECT
        Dialog(onDismissRequest = { message = null }) {
            Column(Modifier.background(Bg).padding(16.dp)) {
                Text(text, color = Ink, fontSize = 16.sp)
                Text(
                    "OK",
                    color = Red,
                    fontSize = 14.sp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { message = null }
                        .padding(top = 16.dp, bottom = 4.dp),
                )
            }
        }
    }

    addMoreMessage?.let { text ->
        Dialog(onDismissRequest = onDismissAddMore) {
            Column(Modifier.background(Bg).padding(16.dp)) {
                Text(text, color = Ink, fontSize = 16.sp)
                Text("OK", color = Red, fontSize = 14.sp,
                    modifier = Modifier.fillMaxWidth().clickable { onDismissAddMore() }.padding(top = 16.dp, bottom = 4.dp))
            }
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize().background(Bg)) {
        val portrait = isPortrait
        Column(
            Modifier
                .fillMaxSize()
                .padding(horizontal = if (portrait) 10.dp else 14.dp, vertical = 8.dp),
        ) {
            val title: @Composable (Modifier) -> Unit = { m ->
                Text(
                    "CUSTOMIZE GAUGES",
                    color = Ink,
                    fontSize = 20.sp,
                    fontStyle = FontStyle.Italic,
                    fontWeight = FontWeight.Bold,
                    fontFamily = font,
                    maxLines = 1,
                    modifier = m,
                )
            }
            if (portrait) {
                title(Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                ButtonGrid(listOf(listOf("ADD MORE" to onAddMore, "BACK" to onBack)))
            } else {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    title(Modifier.weight(1f))
                    MfdButton("ADD MORE", onAddMore)
                    Spacer(Modifier.width(8.dp))
                    MfdButton("BACK", onBack)
                }
            }
            Spacer(Modifier.height(8.dp))
            // Landscape: grid of 2 columns, 7 rows visible (up to MAX_GAUGES of them ticked).
            // Portrait: one gauge per row, with its icon and range; as many rows as fit at a comfortable thumb height.
            // With more gauges than fit, the list scrolls, with a scrollbar on the right outside the boxes.
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                val gap = 3.dp
                val rows = Gauges.all.chunked(if (portrait) 1 else 2)
                val visibleRows = if (portrait) {
                    ((maxHeight + gap) / (PORTRAIT_ROW_MIN + gap)).toInt().coerceIn(1, maxOf(1, rows.size))
                } else VISIBLE_ROWS
                val rowH = (maxHeight - gap * (visibleRows - 1)) / visibleRows
                val scroll = rememberScrollState()
                val scrolls = rows.size > visibleRows
                Column(
                    Modifier.fillMaxHeight().fillMaxWidth().padding(end = if (scrolls) SCROLLBAR_ROOM else 0.dp).verticalScroll(scroll),
                    verticalArrangement = Arrangement.spacedBy(gap),
                ) {
                    for (pair in rows) {
                        Row(Modifier.fillMaxWidth().height(rowH), horizontalArrangement = Arrangement.spacedBy(gap)) {
                            for (g in pair) GaugeOption(g, Modifier.weight(1f).fillMaxHeight(), font, hidden, tickedCount, onToggle) { message = it }
                            if (pair.size == 1) Spacer(Modifier.weight(1f))
                        }
                    }
                }
                // scrollbar: track along the right edge, thumb sized and placed by the scroll position
                if (scrolls) {
                    val total = rowH * rows.size + gap * (rows.size - 1)
                    val thumbH = maxHeight * (maxHeight / total)
                    val travel = maxHeight - thumbH
                    val pos = if (scroll.maxValue > 0) scroll.value.toFloat() / scroll.maxValue else 0f
                    Box(Modifier.align(Alignment.TopEnd).width(SCROLLBAR_W).fillMaxHeight().background(Line.copy(alpha = 0.25f)))
                    Box(Modifier.align(Alignment.TopEnd).offset(y = travel * pos).width(SCROLLBAR_W).height(thumbH).background(Red))
                }
            }
        }
    }
}

private const val VISIBLE_ROWS = 7
/** Shortest row in the one-column portrait list (all 17 standard gauges fit on a 20:9 phone). */
private val PORTRAIT_ROW_MIN = 42.dp
private val SCROLLBAR_W = 6.dp
private val SCROLLBAR_ROOM = 14.dp     // scrollbar width + gap, so tick boxes never sit under it

/** One gauge in the list: icon, name, range and tick box. */
@Composable
private fun GaugeOption(
    g: GaugeDef, modifier: Modifier, font: androidx.compose.ui.text.font.FontFamily, hidden: Set<String>, tickedCount: Int,
    onToggle: (String, Boolean) -> Unit, onMessage: (String) -> Unit,
) {
    val checked = g.label !in hidden
    Row(
        modifier
            .border(2.dp, Line)
            .clickable {
                if (checked && tickedCount <= 1) {
                    onMessage("You need to have at least one gauge ticked on")
                } else if (!checked && tickedCount >= MAX_GAUGES) {
                    onMessage("You cannot pick more than $MAX_GAUGES gauges. If you wish to tick on this particular gauge, you need to tick off other gauge")
                } else {
                    onToggle(g.label, !checked)
                }
            }
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // icon, name, and the range the bar covers, then the tick box (same in landscape and portrait)
        Canvas(Modifier.fillMaxHeight().padding(vertical = 8.dp).aspectRatio(1f, matchHeightConstraintsFirst = true)) {
            drawIcon(g.icon)
        }
        Spacer(Modifier.width(14.dp))
        Text(
            g.shortLabel,
            color = Ink,
            fontSize = 18.sp,
            fontStyle = FontStyle.Italic,
            fontWeight = FontWeight.Bold,
            fontFamily = font,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Text(g.rangeText, color = Schemes.current.muted, fontSize = 12.sp, fontFamily = font, maxLines = 1,
            modifier = Modifier.padding(start = 8.dp))
        Spacer(Modifier.width(14.dp))
        Box(
            Modifier
                .size(26.dp)
                .background(if (checked) Red else Bg)
                .border(2.dp, Line),
        ) {
            if (checked) {
                Canvas(Modifier.fillMaxSize().padding(4.dp)) {
                    val w = size.width
                    val h = size.height
                    drawLine(Ink, Offset(w * 0.1f, h * 0.55f), Offset(w * 0.4f, h * 0.85f), 4f, StrokeCap.Round)
                    drawLine(Ink, Offset(w * 0.4f, h * 0.85f), Offset(w * 0.92f, h * 0.15f), 4f, StrokeCap.Round)
                }
            }
        }
    }
}

/** The span the gauge's bar covers, e.g. "0 to 8000 rpm" or "9 to 16 V". */
private val GaugeDef.rangeText: String
    get() {
        fun n(v: Float) = if (v == v.toInt().toFloat()) v.toInt().toString() else "%.1f".format(v)
        // make-specific readings say which make they're for: "Mazda: 20 to 130 °C"
        return (make?.let { "$it: " } ?: "") + "${n(min)} to ${n(max)} $unit".trim()
    }
