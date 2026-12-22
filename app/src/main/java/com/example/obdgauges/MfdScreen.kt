package com.example.obdgauges

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.BaselineShift
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.platform.LocalContext
import androidx.compose.runtime.remember
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Accent for bars and highlights, from the active color scheme (name kept from the red version). */
internal val Red: Color get() = Schemes.current.accent
internal val Line: Color get() = Schemes.current.line
internal val Ink: Color get() = Schemes.current.ink
internal val Bg: Color get() = Schemes.current.bg

/** The app font: assets/fonts/app_font.ttf (then supermolot), or the system sans font if both are missing. */
@Composable
internal fun rememberMfdFont(): FontFamily {
    val ctx = LocalContext.current
    return remember {
        for (name in listOf("fonts/app_font.ttf", "fonts/supermolot.ttf", "fonts/supermolot.otf")) {
            try {
                return@remember FontFamily(android.graphics.Typeface.createFromAsset(ctx.assets, name))
            } catch (_: Exception) {}
        }
        FontFamily.SansSerif
    }
}

/** Uses the app font for every Text inside [content] (the radio LCD draws its own dot-matrix font). */
@Composable
fun WithAppFont(content: @Composable () -> Unit) {
    val font = rememberMfdFont()
    androidx.compose.runtime.CompositionLocalProvider(
        androidx.compose.material3.LocalTextStyle provides androidx.compose.material3.LocalTextStyle.current.copy(fontFamily = font),
        content = content,
    )
}

/**
 * True when the screen (or the window, in split screen) is taller than it is wide: phones held upright.
 * Every page lays itself out from this, so the app follows the device when it is rotated.
 */
internal val BoxWithConstraintsScope.isPortrait: Boolean get() = maxHeight > maxWidth

@Composable
fun MfdScreen(
    state: MfdState,
    /** The one connection button: CONNECT / CONNECTING... (cancel) / DISCONNECT, by [MfdState.link]. */
    onLink: () -> Unit,
    /** Long press on CONNECT: pick a different adapter. */
    onChooseAdapter: () -> Unit,
    onCustomize: () -> Unit,
    /** DIGIT. DASH (landscape only). */
    onDigitDash: () -> Unit,
    onDiag: () -> Unit,
    onMode: () -> Unit,
    onScheme: () -> Unit,
    /** NAME in the car box: your own name for this car (empty = the name from the VIN). */
    onRenameCar: (String) -> Unit,
) {
    val font = rememberMfdFont()
    BoxWithConstraints(Modifier.fillMaxSize().background(Bg)) {
        val portrait = isPortrait
        Column(
            Modifier
                .fillMaxSize()
                .padding(horizontal = if (portrait) 10.dp else 14.dp, vertical = 8.dp),
        ) {
            // The car this app is plugged into (or NOT CONNECTED), with NAME, above the gauges.
            CarBox(state.car, font, onRenameCar)
            Spacer(Modifier.height(if (portrait) 8.dp else 6.dp))
            // Rows keep the size they have with MAX_GAUGES gauges; fewer gauges stack at the top, blank space below.
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                val gap = if (portrait) 6.dp else 3.dp
                val rowHeight = (maxHeight - gap * (MAX_GAUGES - 1)) / MAX_GAUGES
                Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(gap)) {
                    val visible = Gauges.all.filter { it.label !in state.hidden }.take(MAX_GAUGES)
                    if (visible.isEmpty()) {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Text("NO GAUGES SELECTED", color = Red, fontSize = 18.sp, fontFamily = font)
                        }
                    }
                    for (g in visible) {
                        if (portrait) GaugeTile(g, state.values[g.label], state.fahrenheit, font, Modifier.height(rowHeight))
                        else GaugeRow(g, state.values[g.label], state.fahrenheit, font, Modifier.height(rowHeight))
                    }
                }
            }
            Spacer(Modifier.height(if (portrait) 8.dp else 6.dp))
            val link = when (state.link) {
                Link.DEMO -> "CONNECT"
                Link.SEARCHING -> "CONNECTING..."
                Link.CONNECTED -> "DISCONNECT"
            }
            val units = if (state.fahrenheit) "°F" else "°C"
            if (portrait) {
                // Upright phone: status on its own line, the connection button across the full width,
                // then the other four buttons in one even row, all big enough for a thumb.
                Text(
                    state.status,
                    color = Red,
                    fontSize = 13.sp,
                    fontFamily = font,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp),
                )
                MfdButton(link, onLink, Modifier.fillMaxWidth(), tall = true, onLongClick = onChooseAdapter)
                Spacer(Modifier.height(6.dp))
                ButtonGrid(
                    listOf(listOf("CUSTOMIZE" to onCustomize, "OBD DIAG" to onDiag, units to onMode, "COLOR" to onScheme)),
                )
            } else {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    // fixed width, so the row doesn't shift when the label changes
                    MfdButton(link, onLink, Modifier.width(128.dp), onLongClick = onChooseAdapter)
                    MfdButton("CUSTOMIZE", onCustomize)
                    MfdButton("OBD DIAG", onDiag)
                    MfdButton("DIGIT. DASH", onDigitDash)
                    MfdButton(units, onMode)
                    MfdButton("COLOR", onScheme)
                    Text(
                        state.status,
                        color = Red,
                        fontSize = 12.sp,
                        fontFamily = font,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                        textAlign = TextAlign.End,
                    )
                }
            }
        }
    }
}

/** Rows of equal-width buttons that fill the screen width (used on upright screens). */
@Composable
internal fun ButtonGrid(rows: List<List<Pair<String, () -> Unit>>>) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for (row in rows) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for ((text, onClick) in row) MfdButton(text, onClick, Modifier.weight(1f), tall = true)
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun MfdButton(
    text: String, onClick: () -> Unit, modifier: Modifier = Modifier, tall: Boolean = false,
    onLongClick: (() -> Unit)? = null,
) {
    Box(
        modifier
            .background(Schemes.current.chipBg)
            .border(1.dp, Schemes.current.chipLine, RoundedCornerShape(4.dp))
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .then(if (tall) Modifier.heightIn(min = 44.dp) else Modifier)
            .padding(horizontal = if (tall) 4.dp else 14.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = Schemes.current.chipFg, fontSize = 12.sp, fontWeight = FontWeight.Medium,
            maxLines = 1, softWrap = false)
    }
}

/** Label shown in the gauge row ("ACCELERATION" is too long for the cell). */
internal val GaugeDef.shortLabel: String get() = if (label == "ACCELERATION") "ACCEL" else label

/** Height of a capital letter (and digit) as a share of the font size (Utendo: 701 / 1000). */
private const val CAP_RATIO = 0.70f

/**
 * One piece of text in a gauge cell: its size in sp (null = the shared label size) and how far it is raised.
 * [hRel], when set, sizes it from the cell height instead (1 = capitals as tall as the cell allows).
 */
private class Part(val text: String, val sp: Float?, val raise: Float = 0f, val hRel: Float? = null)

/**
 * Draws [parts] on one baseline with the capitals centred vertically in the cell.
 * Labels (sp = null) all use one size: as large as the cell height allows with the bar's gap
 * (2 dp frame + 3 dp), shrunk together until the longest label fits. [end] = right-aligned.
 */
@Composable
private fun BoxScope.CenteredText(parts: List<Part>, font: FontFamily, end: Boolean) {
    val measurer = rememberTextMeasurer()
    val color = Ink
    Canvas(Modifier.matchParentSize()) {
        val side = 8.dp.toPx()
        fun style(px: Float) = TextStyle(fontFamily = font, fontWeight = FontWeight.Bold, fontStyle = FontStyle.Italic,
            fontSize = (px / density / fontScale).sp)
        val labelPx: Float by lazy {
            var px = (size.height - 2 * 5.dp.toPx()) / CAP_RATIO
            val widest = Gauges.all.maxOf { measurer.measure(it.shortLabel, style(px), maxLines = 1, softWrap = false).size.width }
            val room = size.width - 2 * side - px * CAP_RATIO * 0.25f
            if (widest > room) px *= room / widest
            px
        }
        val fullPx = ((size.height - 2 * 5.dp.toPx()) / CAP_RATIO).coerceAtLeast(1f)
        var sizes = parts.map { p -> p.hRel?.let { fullPx * it } ?: p.sp?.let { v -> v.sp.toPx() } ?: labelPx }
        var layouts = parts.mapIndexed { k, p -> measurer.measure(p.text, style(sizes[k]), maxLines = 1, softWrap = false) }
        var total = layouts.sumOf { it.size.width.toDouble() }.toFloat()
        // a reading too wide for its cell (narrow screens, big font setting) shrinks until it fits
        val room = size.width - 2 * side - sizes.last() * CAP_RATIO * 0.25f
        if (total > room && total > 0f && room > 0f) {
            val f = room / total
            sizes = sizes.map { (it * f).coerceAtLeast(1f) }
            layouts = parts.mapIndexed { k, p -> measurer.measure(p.text, style(sizes[k]), maxLines = 1, softWrap = false) }
            total = layouts.sumOf { it.size.width.toDouble() }.toFloat()
        }
        val mainCap = sizes[0] * CAP_RATIO
        val baseline = size.height / 2 + mainCap / 2
        var x = if (end) size.width - side - total - sizes.last() * CAP_RATIO * 0.25f else side   // room for the italic lean
        layouts.forEachIndexed { k, l ->
            drawText(l, color = color, topLeft = Offset(x, baseline - mainCap * parts[k].raise - l.firstBaseline))
            x += l.size.width
        }
    }
}

/** How long a gauge takes to glide to a new reading (about one OBD round trip). */
private const val GAUGE_GLIDE_MS = 120

@Composable
private fun GaugeRow(g: GaugeDef, value: Float?, fahrenheit: Boolean, font: FontFamily, modifier: Modifier) {
    val isTemp = g.unit == "°C"
    val target = value?.let { if (isTemp && fahrenheit) it * 9f / 5f + 32f else it }
    // glide between readings (the car answers every ~0.1 s): bar and number move smoothly instead of jumping
    val glide by animateFloatAsState(target ?: 0f, tween(GAUGE_GLIDE_MS, easing = LinearEasing), label = g.label)
    val shown = target?.let { glide }
    val unit = if (isTemp && fahrenheit) "°F" else g.unit
    val min = if (isTemp && fahrenheit) g.min * 9f / 5f + 32f else g.min
    val max = if (isTemp && fahrenheit) g.max * 9f / 5f + 32f else g.max
    val frac = shown?.let { ((it - min) / (max - min)).coerceIn(0f, 1f) } ?: 0f

    Row(modifier.fillMaxWidth()) {
        // label cell
        Cell(Modifier.weight(0.215f)) {
            CenteredText(listOf(Part(g.shortLabel, null)), font, end = false)
        }
        Spacer(Modifier.width(3.dp))
        // icon cell
        Cell(Modifier.weight(0.085f)) {
            Canvas(Modifier.fillMaxSize().padding(6.dp)) { drawIcon(g.icon) }
        }
        Spacer(Modifier.width(3.dp))
        // bar cell
        Box(
            Modifier
                .weight(0.43f)
                .fillMaxHeight()
                .background(Bg)
                .border(2.dp, Line),
        ) {
            Canvas(Modifier.fillMaxSize().padding(3.dp)) {
                if (shown != null) {
                    drawRect(Red, size = Size(size.width * frac, size.height))
                }
            }
        }
        Spacer(Modifier.width(3.dp))
        // value cell
        Cell(Modifier.weight(0.27f)) {
            val number = if (shown == null) "---" else "%.${g.decimals}f".format(shown)
            val long = unit.length > 2      // km/h, rpm: small and raised, like before
            CenteredText(listOf(Part(number, 26f), Part(if (long) unit else " $unit", if (long) 11f else 22f, if (long) 0.55f else 0f)),
                font, end = true)
        }
    }
}

/** A gauge's reading, ready to draw: the number shown (null = no reading), unit and bar fill. */
private class Reading(val shown: Float?, val unit: String, val frac: Float, val decimals: Int) {
    val number: String get() = if (shown == null) "---" else "%.${decimals}f".format(shown)
}

@Composable
private fun rememberReading(g: GaugeDef, value: Float?, fahrenheit: Boolean): Reading {
    val isTemp = g.unit == "°C"
    val target = value?.let { if (isTemp && fahrenheit) it * 9f / 5f + 32f else it }
    val glide by animateFloatAsState(target ?: 0f, tween(GAUGE_GLIDE_MS, easing = LinearEasing), label = g.label)
    val shown = target?.let { glide }
    val unit = if (isTemp && fahrenheit) "°F" else g.unit
    val min = if (isTemp && fahrenheit) g.min * 9f / 5f + 32f else g.min
    val max = if (isTemp && fahrenheit) g.max * 9f / 5f + 32f else g.max
    val frac = shown?.let { ((it - min) / (max - min)).coerceIn(0f, 1f) } ?: 0f
    return Reading(shown, unit, frac, g.decimals)
}

/**
 * The upright (9:16) version of a gauge row. A phone held upright is too narrow for the four cells side by
 * side, so each gauge becomes a tile: icon, name and reading on top, and the bar across the full width
 * underneath. Same cells, outlines and colors as the landscape row. The reading is sized from the tile height.
 */
@Composable
private fun GaugeTile(g: GaugeDef, value: Float?, fahrenheit: Boolean, font: FontFamily, modifier: Modifier) {
    val r = rememberReading(g, value, fahrenheit)
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Row(Modifier.weight(0.58f).fillMaxWidth()) {
            Cell(Modifier.aspectRatio(1f, matchHeightConstraintsFirst = true)) {
                Canvas(Modifier.fillMaxSize().padding(6.dp)) { drawIcon(g.icon) }
            }
            Spacer(Modifier.width(3.dp))
            Cell(Modifier.weight(0.46f)) {
                CenteredText(listOf(Part(g.shortLabel, null)), font, end = false)
            }
            Spacer(Modifier.width(3.dp))
            Cell(Modifier.weight(0.54f)) {
                val long = r.unit.length > 2      // km/h, rpm: small and raised
                CenteredText(
                    listOf(
                        Part(r.number, null, hRel = 0.92f),
                        // a space before km/h and rpm too, so the raised unit clears the slanted last digit
                        Part(" ${r.unit}", null, if (long) 0.55f else 0f, hRel = if (long) 0.4f else 0.78f),
                    ),
                    font, end = true,
                )
            }
        }
        Box(
            Modifier
                .weight(0.42f)
                .fillMaxWidth()
                .background(Bg)
                .border(2.dp, Line),
        ) {
            Canvas(Modifier.fillMaxSize().padding(3.dp)) {
                if (r.shown != null) drawRect(Red, size = Size(size.width * r.frac, size.height))
            }
        }
    }
}

@Composable
private fun Cell(modifier: Modifier, content: @Composable BoxScope.() -> Unit) {
    Box(
        modifier
            .fillMaxHeight()
            .background(Bg)
            .border(2.dp, Line),
        contentAlignment = Alignment.CenterStart,
        content = content,
    )
}

/**
 * White dashboard-style pictograms, one per gauge, drawn from SVG path data on a 100 x 100 grid
 * (same paths as the HTML preview). Battery, speedometer, rotation arrow (rpm), oil can, coolant
 * thermometer over water, accelerator pedal, thermometer with air flow (intake).
 */
private class IconPart(val fill: Boolean, val d: String)

private val iconParts: Map<GaugeIcon, List<IconPart>> = mapOf(
    GaugeIcon.VOLTAGE to listOf(
        IconPart(fill = false, d = "M12 32 H88 V82 H12 Z"),
        IconPart(fill = true, d = "M22 20 H38 V32 H22 Z"),
        IconPart(fill = true, d = "M62 20 H78 V32 H62 Z"),
        IconPart(fill = false, d = "M23 57 H41 M32 48 V66"),
        IconPart(fill = false, d = "M59 57 H77"),
    ),
    GaugeIcon.SPEED to listOf(
        IconPart(fill = false, d = "M16 78 A38 38 0 1 1 84 78"),
        IconPart(fill = false, d = "M50 22 V31 M22 52 L30 55 M78 52 L70 55 M30 34 L36 40 M70 34 L64 40"),
        IconPart(fill = false, d = "M50 60 L70 40"),
        IconPart(fill = true, d = "M43 60 a7 7 0 1 0 14 0 a7 7 0 1 0 -14 0"),
    ),
    GaugeIcon.RPM to listOf(
        IconPart(fill = false, d = "M82 54 A32 32 0 1 1 70 26"),
        IconPart(fill = true, d = "M60 12 L80 24 L62 36 Z"),
        IconPart(fill = true, d = "M40 54 a10 10 0 1 0 20 0 a10 10 0 1 0 -20 0"),
        IconPart(fill = false, d = "M50 54 L50 30"),
    ),
    GaugeIcon.OIL_TEMP to listOf(
        IconPart(fill = false, d = "M22 44 H60 L84 32 L88 37 L68 60 H22 Z"),
        IconPart(fill = false, d = "M34 44 V36 H48 V44"),
        IconPart(fill = false, d = "M22 48 L10 42 V56 L22 60"),
        IconPart(fill = true, d = "M90 46 Q95 54 90 58 Q85 54 90 46 Z"),
        IconPart(fill = false, d = "M16 78 Q24 71 32 78 T48 78 T64 78 T80 78"),
    ),
    GaugeIcon.WATER_TEMP to listOf(
        IconPart(fill = false, d = "M50 12 V56"),
        IconPart(fill = true, d = "M40 63 a10 10 0 1 0 20 0 a10 10 0 1 0 -20 0"),
        IconPart(fill = false, d = "M50 22 H62 M50 32 H58 M50 42 H62"),
        IconPart(fill = false, d = "M12 82 Q21 75 30 82 T48 82 T66 82 T84 82"),
        IconPart(fill = false, d = "M12 94 Q21 87 30 94 T48 94 T66 94 T84 94"),
    ),
    GaugeIcon.ACCEL to listOf(
        IconPart(fill = false, d = "M36 14 L68 19 L60 76 L28 71 Z"),
        IconPart(fill = false, d = "M38 30 L63 34 M36 43 L61 47 M34 56 L59 60"),
        IconPart(fill = false, d = "M44 74 L40 88 M20 90 H74"),
    ),
    GaugeIcon.INTAKE_TEMP to listOf(
        IconPart(fill = false, d = "M24 14 V58"),
        IconPart(fill = true, d = "M14 66 a10 10 0 1 0 20 0 a10 10 0 1 0 -20 0"),
        IconPart(fill = false, d = "M24 24 H32 M24 36 H30 M24 48 H32"),
        IconPart(fill = false, d = "M44 32 H76 A8 8 0 1 0 68 24"),
        IconPart(fill = false, d = "M44 50 H88"),
        IconPart(fill = false, d = "M44 68 H74 A8 8 0 1 1 66 76"),
    ),
    // fuel pump
    GaugeIcon.FUEL to listOf(
        IconPart(fill = false, d = "M16 88 V18 H56 V88 Z M10 88 H62"),
        IconPart(fill = true, d = "M24 26 H48 V44 H24 Z"),
        IconPart(fill = false, d = "M56 40 H68 V74 Q68 82 76 82 Q84 82 84 74 V36 L74 24"),
    ),
    // general dial with needle, for the extra readings
    GaugeIcon.GENERIC to listOf(
        IconPart(fill = false, d = "M14 72 A38 38 0 1 1 86 72"),
        IconPart(fill = false, d = "M50 64 L68 38"),
        IconPart(fill = true, d = "M43 64 a7 7 0 1 0 14 0 a7 7 0 1 0 -14 0"),
        IconPart(fill = false, d = "M30 88 H70"),
    ),
    // charcoal canister with fuel vapour going out to the engine (evaporative purge)
    GaugeIcon.PURGE to listOf(
        IconPart(fill = false, d = "M14 34 H58 V86 H14 Z"),
        IconPart(fill = false, d = "M24 24 Q30 16 24 8 M36 24 Q42 16 36 8 M48 24 Q54 16 48 8"),
        IconPart(fill = false, d = "M58 56 H88 M78 46 L88 56 L78 66"),
    ),
    // oxygen sensor: hex body, thread and slotted tip
    GaugeIcon.OXYGEN to listOf(
        IconPart(fill = false, d = "M38 8 H62 V30 H38 Z"),
        IconPart(fill = false, d = "M30 30 H70 V44 H30 Z"),
        IconPart(fill = false, d = "M40 44 V54 M60 44 V54 M36 54 H64"),
        IconPart(fill = false, d = "M42 54 V80 Q50 94 58 80 V54"),
        IconPart(fill = false, d = "M50 62 V78"),
    ),
    // manifold with pressure pushing in from both sides
    GaugeIcon.PRESSURE to listOf(
        IconPart(fill = false, d = "M10 36 H90 V64 H10 Z"),
        IconPart(fill = false, d = "M50 4 V24 M42 16 L50 24 L58 16"),
        IconPart(fill = false, d = "M50 96 V76 M42 84 L50 76 L58 84"),
    ),
    // air flowing through the sensor tube, with the hot wire across it
    // gearbox fluid: the shift pattern of a gear lever, with a drop of fluid
    GaugeIcon.GEARBOX to listOf(
        IconPart(fill = false, d = "M20 22 V78 M50 22 V78 M80 22 V50 M20 50 H80"),
        IconPart(fill = true, d = "M13 22 a7 7 0 1 0 14 0 a7 7 0 1 0 -14 0"),
        IconPart(fill = true, d = "M43 22 a7 7 0 1 0 14 0 a7 7 0 1 0 -14 0"),
        IconPart(fill = true, d = "M73 22 a7 7 0 1 0 14 0 a7 7 0 1 0 -14 0"),
        IconPart(fill = true, d = "M13 78 a7 7 0 1 0 14 0 a7 7 0 1 0 -14 0"),
        IconPart(fill = true, d = "M43 78 a7 7 0 1 0 14 0 a7 7 0 1 0 -14 0"),
        IconPart(fill = true, d = "M82 62 Q91 74 82 82 Q73 74 82 62 Z"),
    ),
    // tyre: tread ring around the rim
    GaugeIcon.TYRE to listOf(
        IconPart(fill = false, d = "M50 12 a38 38 0 1 0 0.01 0 Z"),
        IconPart(fill = false, d = "M50 32 a18 18 0 1 0 0.01 0 Z"),
        IconPart(fill = true, d = "M44 50 a6 6 0 1 0 12 0 a6 6 0 1 0 -12 0"),
        IconPart(fill = false, d = "M50 12 V22 M50 78 V88 M12 50 H22 M78 50 H88 M23 23 L30 30 M77 23 L70 30 M23 77 L30 70 M77 77 L70 70"),
    ),
    GaugeIcon.MAF to listOf(
        IconPart(fill = false, d = "M8 28 H92 M8 72 H92"),
        IconPart(fill = false, d = "M18 44 H54 M18 58 H54"),
        IconPart(fill = false, d = "M64 40 L82 50 L64 60"),
        IconPart(fill = false, d = "M50 28 V72"),
    ),
)

private val iconPaths: Map<GaugeIcon, List<Pair<Boolean, Path>>> by lazy {
    iconParts.mapValues { (_, parts) -> parts.map { it.fill to PathParser().parsePathString(it.d).toPath() } }
}

internal fun DrawScope.drawIcon(icon: GaugeIcon) {
    val m = minOf(size.width, size.height)
    val left = (size.width - m) / 2f
    val top = (size.height - m) / 2f
    withTransform({
        translate(left, top)
        scale(m / 100f, m / 100f, pivot = Offset.Zero)
    }) {
        for ((fill, path) in iconPaths[icon].orEmpty()) {
            if (fill) drawPath(path, Ink)
            else drawPath(path, Ink, style = Stroke(width = 7f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}
