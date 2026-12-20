package com.example.obdgauges

import android.app.Activity
import android.content.Context
import android.content.pm.ActivityInfo
import androidx.annotation.DrawableRes
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * DIGIT. DASH: full-screen replicas of real instrument clusters with live needles. Landscape only.
 *
 * Each dash is a picture of the cluster with its needles removed, plus the position, size and calibration of
 * every needle (and the odometer window) in that picture's pixels. Needles are drawn on top and glide to each
 * new reading. To add a dash: put its picture and a preview in res/drawable-nodpi, add an entry to
 * [DigitalDash], its needles to [needlesOf] and its odometer to [odometerOf]. It then shows up in CHOOSE.
 */
enum class DigitalDash(
    val title: String,
    @DrawableRes val image: Int,
    /** Preview for CHOOSE: the dash with its needles at rest. */
    @DrawableRes val preview: Int,
    /** Size of the background picture in its own pixel units (the needle positions use these units). */
    val width: Float,
    val height: Float,
) {
    ALTEZZA_RS200("TRD Toyota Altezza RS200", R.drawable.dash_altezza, R.drawable.dash_altezza_preview, 1280f, 480f),
    NISMO_R34("NISMO Skyline R34 GTR", R.drawable.dash_nismo, R.drawable.dash_nismo_preview, 1280f, 481f),
    /** Bar-graph cluster, no needles: see S2000Dash.kt. */
    HONDA_S2000("HONDA S2000", R.drawable.dash_s2000, R.drawable.dash_s2000_preview, S2000Data.WIDTH, S2000Data.HEIGHT),
}

/**
 * The readings the dashes use. While a dash is on screen, only these are read from the car (faster updates),
 * plus the odometer every few seconds.
 */
val DASH_READINGS = setOf("SPEED", "RPM", "OIL-TEMP", "W-TEMP", "VOLTAGE", "FUEL-LVL")

object Dashes {
    private const val PREFS = "obd_gauges"
    private const val KEY = "digital_dash"

    var current by mutableStateOf(DigitalDash.ALTEZZA_RS200)
        private set

    fun load(ctx: Context) {
        val name = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null)
        current = DigitalDash.entries.firstOrNull { it.name == name } ?: DigitalDash.ALTEZZA_RS200
    }

    fun select(ctx: Context, dash: DigitalDash) {
        current = dash
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, dash.name).apply()
    }
}

private enum class NeedleStyle {
    /** Altezza: red needle under a black knob with a silver insert. */
    RED,
    /** Altezza small dials: black needle with a grey stripe, over a dark hub. */
    SMALL_BLACK,
    /** NISMO: flat crimson needle with a tail, lying on top of the hub printed in the picture. */
    CRIMSON,
}

/**
 * One needle: pivot, size and look in the background picture's pixels, and [angle], which turns the reading
 * (null = no reading) into degrees clockwise from 12 o'clock.
 */
private class Needle(
    val label: String,
    val pivot: Offset,
    val style: NeedleStyle,
    /** Needle runs from [from] to [to] pixels out from the pivot (negative [from] = a tail behind the pivot). */
    val from: Float,
    val to: Float,
    val baseWidth: Float,
    val tipWidth: Float,
    /** Knob over the pivot (red needles) or hub under it (small needles); 0 = none (the picture has it). */
    val knob: Float = 0f,
    /** Length and width of the silver insert on the knob (red needles). */
    val insert: Size = Size.Zero,
    /** Area the needle shows in (the rest of it is behind the dial face); null = everywhere. */
    val window: (Path.() -> Unit)? = null,
    val angle: (Float?) -> Float,
)

/** Straight line between calibration marks: [marks] are (reading, angle) pairs in increasing reading order. */
private fun marks(v: Float, vararg marks: Pair<Float, Float>): Float {
    if (v <= marks.first().first) return marks.first().second
    for (i in 1 until marks.size) {
        val (v1, a1) = marks[i]
        if (v <= v1) {
            val (v0, a0) = marks[i - 1]
            return a0 + (a1 - a0) * (v - v0) / (v1 - v0)
        }
    }
    return marks.last().second
}

/**
 * Calibrations, measured from the tick marks in each picture (angles in degrees clockwise from 12 o'clock).
 *
 * Altezza: speedometer 0 mph at -177.3, 1.051 per mph, to 180 mph. Rev counter 0 rpm at -135.5, 27.1 per
 * 1000 rpm, to 10 000. Fuel E at 88.7, F at 0.5. The small dials run from -150 (bottom of the scale)
 * through -90 (middle) to -30 (top).
 *
 * NISMO R34: rev counter 0 at -130.1, 23.65 per 1000 rpm, to 11 000. Speedometer 0 km/h at -130.4, 0.813 per
 * km/h, to 320. Water C at 127.8, normal mark 94.5, short mark 63.4, H 52.9. Fuel E -126.3, 1/4 -112.6,
 * 1/2 -90.3, 3/4 -70.8, F -52.2. Oil pressure (pivot hidden behind the rev counter) 0 at 229.3,
 * 12.83 per kg/cm2, 8 at 126.7.
 */
private fun needlesOf(dash: DigitalDash): List<Needle> = when (dash) {
    DigitalDash.ALTEZZA_RS200 -> listOf(
        // drawing order: the small dials first, then the big needles, so the rev counter needle passes over
        // the small dials' needles (they sit on its face)
        // top small dial (oil can, L to H). Standard OBD-II has no oil pressure reading, so this shows the
        // engine oil temperature (PID 5C): L = 50 C, middle = 100 C, H = 150 C
        Needle("OIL-TEMP", Offset(640f, 149f), NeedleStyle.SMALL_BLACK, -27f, 55f, 5f, 5f, knob = 10f) { c ->
            marks(c ?: 50f, 50f to -150f, 150f to -30f)
        },
        // voltmeter: 0 V at the bottom, 9 V at 9 o'clock, 18 V at the top
        Needle("VOLTAGE", Offset(750f, 257f), NeedleStyle.SMALL_BLACK, -27f, 55f, 5f, 5f, knob = 10f) { v ->
            marks((v ?: 0f).coerceAtMost(18.3f), 0f to -152.4f, 9f to -92.1f, 18f to -30f, 18.3f to -28f)
        },
        // water (coolant) temperature: C = 50 C, middle = 90 C (normal running), H = 130 C (red zone above 120 C)
        Needle("W-TEMP", Offset(640f, 366f), NeedleStyle.SMALL_BLACK, -27f, 55f, 5f, 5f, knob = 10f) { c ->
            marks(c ?: 50f, 50f to -150f, 130f to -30f)
        },
        // speedometer, mph: the car reports km/h
        Needle("SPEED", Offset(325f, 255f), NeedleStyle.RED, 19f, 187f, 12f, 6f, knob = 21f, insert = Size(25f, 9f)) { kmh ->
            val mph = (kmh ?: 0f) * 0.621371f
            -177.3f + 1.051f * mph.coerceIn(0f, 183f)
        },
        // fuel level %: E (empty) to F (full)
        Needle("FUEL-LVL", Offset(957f, 208f), NeedleStyle.RED, 19f, 122f, 10f, 5f, knob = 21f, insert = Size(23f, 8f)) { pct ->
            88.7f - 0.882f * (pct ?: 0f).coerceIn(0f, 100f)
        },
        // rev counter, 0 to 10 000 rpm
        Needle("RPM", Offset(640f, 260f), NeedleStyle.RED, 24f, 241f, 13f, 6f, knob = 26f, insert = Size(33f, 10f)) { rpm ->
            -135.5f + 0.0271f * (rpm ?: 0f).coerceIn(0f, 10_150f)
        },
    )
    DigitalDash.HONDA_S2000 -> emptyList()      // segment bars and digits instead (S2000Dash.kt)
    DigitalDash.NISMO_R34 -> listOf(
        // water temperature, C (bottom) to H (top): cold below 50 C, normal mark 90 C, short mark 110 C, H 120 C
        Needle("W-TEMP", Offset(90f, 360f), NeedleStyle.CRIMSON, -40f, 105f, 7f, 2.6f) { c ->
            marks(c ?: 40f, 50f to 127.8f, 90f to 94.5f, 110f to 63.4f, 120f to 52.9f, 125f to 50f)
        },
        // rev counter, 0 to 11 000 rpm
        Needle("RPM", Offset(415f, 219f), NeedleStyle.CRIMSON, -51f, 170f, 9f, 3f) { rpm ->
            -130.1f + 0.02365f * (rpm ?: 0f).coerceIn(0f, 11_250f)
        },
        // oil pressure, 0 to 8 kg/cm2, in its window under the rev counter. Standard OBD-II has no oil pressure
        // reading, so this rests at 0 unless a reading called OIL-PRESS (kg/cm2) is ever provided
        Needle("OIL-PRESS", Offset(414f, 313f), NeedleStyle.CRIMSON, 0f, 76f, 4f, 3f, window = {
            // the window's flat top edge is at y 332: above it the needle is behind the rev counter's face.
            // (Across its whole sweep the needle stays inside the window's sides and rounded bottom.)
            addRect(Rect(310f, 331.5f, 520f, 400f))
        }) { p ->
            229.3f - 12.83f * (p ?: 0f).coerceIn(0f, 8.2f)
        },
        // speedometer, 0 to 320 km/h
        Needle("SPEED", Offset(864.75f, 220f), NeedleStyle.CRIMSON, -49f, 172f, 9f, 3f) { kmh ->
            -130.4f + 0.8131f * (kmh ?: 0f).coerceIn(0f, 325f)
        },
        // fuel, E (bottom) to F (top), by the marks on the dial
        Needle("FUEL-LVL", Offset(1187f, 360f), NeedleStyle.CRIMSON, -38f, 106f, 7f, 2.6f) { pct ->
            marks(pct ?: 0f, 0f to -126.3f, 25f to -112.6f, 50f to -90.3f, 75f to -70.8f, 100f to -52.2f)
        },
    )
}

/**
 * The odometer window: six 7-segment digits ([x] = left edge of the first digit, [pitch] between digits),
 * drawn in [color]. [unit] writes "km" after the digits.
 */
private class Odometer(
    val x: Float, val y: Float, val w: Float, val h: Float, val pitch: Float,
    val thick: Float, val slant: Float, val color: Color, val unit: Boolean,
)

private fun odometerOf(dash: DigitalDash): Odometer? = when (dash) {
    // lit segments over the six "8" cells printed in the LCD
    DigitalDash.ALTEZZA_RS200 -> Odometer(970.5f, 275f, 16.5f, 24.5f, 19.55f, 3f, 0.07f, Color(0xE6181A12), unit = false)
    // the R34's LCD is blank apart from "ODO": digits to its right, in the same dark green, then "km"
    DigitalDash.NISMO_R34 -> Odometer(834f, 344f, 10.5f, 17f, 13.5f, 2.2f, 0.06f, Color(0xFF1E4A22), unit = true)
    DigitalDash.HONDA_S2000 -> null              // drawn with its other digits (S2000Dash.kt)
}

@Composable
fun DigitDashScreen(state: MfdState, onBack: () -> Unit) {
    val ctx = LocalContext.current
    // the dash only works in landscape: hold the screen sideways while it's open
    DisposableEffect(Unit) {
        val activity = ctx as? Activity
        val before = activity?.requestedOrientation
        activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        onDispose { activity?.requestedOrientation = before ?: ActivityInfo.SCREEN_ORIENTATION_FULL_USER }
    }
    var choosing by remember { mutableStateOf(false) }
    val dash = Dashes.current
    val font = rememberMfdFont()
    val measurer = rememberTextMeasurer()

    key(dash) {
        val bitmap = ImageBitmap.imageResource(dash.image)
        val needles = remember { needlesOf(dash) }
        val odo = remember { odometerOf(dash) }
        // every needle glides to its new angle like a real gauge (slightly damped spring)
        val angles = needles.map { n ->
            animateFloatAsState(
                n.angle(state.values[n.label]),
                spring(dampingRatio = 0.8f, stiffness = Spring.StiffnessMediumLow),
                label = n.label,
            )
        }
        val km = state.values["ODOMETER"]
        // S2000: lit bar pictures and digit cut-outs, a clock that ticks, and a rev bar that sweeps smoothly
        val s2k = if (dash == DigitalDash.HONDA_S2000) rememberS2000Art() else null
        var clock by remember { mutableStateOf(s2000Clock(ctx)) }
        if (s2k != null) {
            LaunchedEffect(Unit) {
                while (true) { clock = s2000Clock(ctx); kotlinx.coroutines.delay(1000) }
            }
        }
        val rpmSweep by animateFloatAsState(
            state.values["RPM"] ?: 0f,
            spring(dampingRatio = 1f, stiffness = Spring.StiffnessMedium),
            label = "rpm bar",
        )

        Box(Modifier.fillMaxSize().background(Color.Black)) {
            Canvas(Modifier.fillMaxSize()) {
                // the whole cluster fits the screen, centred (16:9 screens show black above and below)
                val s = minOf(size.width / dash.width, size.height / dash.height)
                val ox = (size.width - dash.width * s) / 2f
                val oy = (size.height - dash.height * s) / 2f
                withTransform({
                    translate(ox, oy)
                    scale(s, s, pivot = Offset.Zero)
                }) {
                    drawImage(
                        bitmap,
                        srcOffset = IntOffset.Zero,
                        srcSize = IntSize(bitmap.width, bitmap.height),
                        dstOffset = IntOffset.Zero,
                        dstSize = IntSize(dash.width.toInt(), dash.height.toInt()),
                        filterQuality = FilterQuality.High,
                    )
                    odo?.let { drawOdometer(it, km, measurer, font, s) }
                    if (s2k != null) {
                        drawS2000(s2k, rpmSweep, state.values["W-TEMP"], state.values["FUEL-LVL"], state.values["SPEED"],
                            km, state.values["TRIP"], clock)
                    }
                    needles.forEachIndexed { i, n -> drawNeedle(n, angles[i].value) }
                }
            }
            RoundButton("CHOOSE", Modifier.align(Alignment.TopStart).padding(10.dp)) { choosing = true }
            RoundButton("BACK", Modifier.align(Alignment.TopEnd).padding(10.dp), onClick = onBack)
        }
    }

    if (choosing) {
        DashChooser(
            initial = Dashes.current,
            onSelect = { Dashes.select(ctx, it); choosing = false },
            onClose = { choosing = false },
        )
    }
}

/**
 * CHOOSE: every dash on its own full-screen page; swipe left for the next one. SELECT (top right) switches to
 * the dash on screen, X closes without changing anything.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DashChooser(initial: DigitalDash, onSelect: (DigitalDash) -> Unit, onClose: () -> Unit) {
    val dashes = DigitalDash.entries
    val pager = rememberPagerState(initialPage = dashes.indexOf(initial).coerceAtLeast(0)) { dashes.size }
    androidx.activity.compose.BackHandler(onBack = onClose)
    // the chooser takes every tap itself, so nothing reaches the dash underneath
    Box(Modifier.fillMaxSize().background(Color(0xFF0B0B0B))
        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}) {
        HorizontalPager(pager, Modifier.fillMaxSize()) { page ->
            val d = dashes[page]
            Column(
                // room above for SELECT and X, and below for the page dots
                Modifier.fillMaxSize().padding(start = 24.dp, end = 24.dp, top = 62.dp, bottom = 30.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Image(
                    painterResource(d.preview), contentDescription = d.title,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.weight(1f, fill = false).aspectRatio(d.width / d.height),
                )
                Spacer(Modifier.height(12.dp))
                Text(d.title, color = Color(0xFFE8E8E8), fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Text(
                    if (d == Dashes.current) "IN USE" else " ",
                    color = Color(0xFFE24236), fontSize = 11.sp, fontWeight = FontWeight.Bold,
                )
            }
        }
        // page dots, and a hint while there's another dash to the right
        Row(
            Modifier.align(Alignment.BottomCenter).padding(bottom = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            repeat(dashes.size) { i ->
                Box(Modifier.size(if (i == pager.currentPage) 9.dp else 7.dp).clip(CircleShape)
                    .background(if (i == pager.currentPage) Color(0xFFE8E8E8) else Color(0xFF5A5A5A)))
            }
        }
        if (pager.currentPage < dashes.size - 1) {
            Text("SWIPE FOR MORE  ›", color = Color(0xFF8A8A8A), fontSize = 10.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.align(Alignment.BottomEnd).padding(end = 16.dp, bottom = 10.dp))
        }
        Text("DIGITAL DASHES", color = Color(0xFFB0B0B0), fontSize = 13.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.align(Alignment.TopStart).padding(start = 16.dp, top = 16.dp))
        Row(
            Modifier.align(Alignment.TopEnd).padding(10.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .height(44.dp)
                    .clip(RoundedCornerShape(22.dp))
                    .background(Color(0xFFE24236))
                    .clickable { onSelect(dashes[pager.currentPage]) }
                    .padding(horizontal = 20.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text("SELECT", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }
            RoundButton("X", Modifier, size = 44.dp, fontSize = 16, onClick = onClose)
        }
    }
}

/** Round button in the dash's own colors (the dash keeps its look whatever the color scheme). */
@Composable
// onClick last, so it can be passed as a trailing lambda
private fun RoundButton(text: String, modifier: Modifier, size: Dp = 58.dp, fontSize: Int = 10, onClick: () -> Unit) {
    Box(
        modifier
            .size(size)
            .clip(CircleShape)
            .background(Brush.radialGradient(listOf(Color(0xFF3A3A3A), Color(0xFF141414))))
            .border(1.5.dp, Color(0xFF8C8C8C), CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = Color(0xFFD8D8D8), fontSize = fontSize.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
    }
}

/** Odometer: whole kilometres, right-aligned like a real one; "------" when the car doesn't report it. */
private fun DrawScope.drawOdometer(o: Odometer, km: Float?, measurer: TextMeasurer,
                                   font: androidx.compose.ui.text.font.FontFamily, scale: Float) {
    val text = km?.let { it.toLong().coerceIn(0, 999_999).toString().padStart(6, ' ') } ?: "------"
    text.forEachIndexed { i, ch -> drawSegments(ch, o.x + i * o.pitch, o.y, o.w, o.h, o.thick, o.slant, o.color) }
    if (o.unit) {
        // text is laid out in screen pixels, so undo the picture scale for its size
        val style = TextStyle(color = o.color, fontFamily = font, fontWeight = FontWeight.Bold,
            fontSize = (7.5f * scale / density / fontScale).sp)
        val layout = measurer.measure("km", style)
        withTransform({ scale(1f / scale, 1f / scale, pivot = Offset(o.x + 6 * o.pitch + 2f, o.y + o.h)) }) {
            drawText(layout, topLeft = Offset(o.x + 6 * o.pitch + 2f, o.y + o.h - layout.firstBaseline))
        }
    }
}

/** Which of the seven segments (a top, b top right, c bottom right, d bottom, e bottom left, f top left, g middle) are lit. */
internal fun segmentsOf(ch: Char): String = when (ch) {
    '0' -> "abcdef"; '1' -> "bc"; '2' -> "abged"; '3' -> "abgcd"; '4' -> "fgbc"; '5' -> "afgcd"
    '6' -> "afgedc"; '7' -> "abc"; '8' -> "abcdefg"; '9' -> "abcdfg"; '-' -> "g"; else -> ""
}

/** One 7-segment digit in the box (x, y, w, h), slanted by [slant] (x shift per unit of height, top to the right). */
internal fun DrawScope.drawSegments(ch: Char, x: Float, y: Float, w: Float, h: Float, t: Float, slant: Float, color: Color) {
    val lit = segmentsOf(ch)
    if (lit.isEmpty()) return
    fun p(px: Float, py: Float) = Offset(px + (y + h - py) * slant, py)
    val g = t * 0.25f       // small gap where segments meet
    val mid = y + h / 2
    fun horizontal(cy: Float) = Path().apply {
        val a = p(x + g + t / 2, cy); val b = p(x + w - g - t / 2, cy)
        moveTo(a.x, a.y); lineTo(a.x + t / 2, cy - t / 2); lineTo(b.x - t / 2, cy - t / 2); lineTo(b.x, b.y)
        lineTo(b.x - t / 2, cy + t / 2); lineTo(a.x + t / 2, cy + t / 2); close()
    }
    fun vertical(cx: Float, y0: Float, y1: Float) = Path().apply {
        val a = p(cx, y0 + g); val b = p(cx, y1 - g)     // tip to tip between the horizontal segments' centres
        moveTo(a.x, a.y); lineTo(a.x + t / 2, a.y + t / 2); lineTo(b.x + t / 2, b.y - t / 2); lineTo(b.x, b.y)
        lineTo(b.x - t / 2, b.y - t / 2); lineTo(a.x - t / 2, a.y + t / 2); close()
    }
    for (seg in lit) {
        val path = when (seg) {
            'a' -> horizontal(y + t / 2)
            'g' -> horizontal(mid)
            'd' -> horizontal(y + h - t / 2)
            'f' -> vertical(x + t / 2, y + t / 2, mid)
            'b' -> vertical(x + w - t / 2, y + t / 2, mid)
            'e' -> vertical(x + t / 2, mid, y + h - t / 2)
            else -> vertical(x + w - t / 2, mid, y + h - t / 2)   // 'c'
        }
        drawPath(path, color)
    }
}

private val NeedleRed = Color(0xFFE24236)
private val NeedleRedEdge = Color(0xFF8C2E1C)
private val NeedleRedLight = Color(0xFFFFB3A7)
private val Crimson = Color(0xFFD2163C)
private val CrimsonEdge = Color(0xFF7A0A1E)

/** Draws one needle (and its knob or hub) in the background picture's pixel units. */
private fun DrawScope.drawNeedle(n: Needle, angle: Float) {
    val window = n.window
    if (window != null) {
        clipPath(Path().apply(window)) { drawNeedleBody(n, angle) }
    } else {
        drawNeedleBody(n, angle)
    }
}

private fun DrawScope.drawNeedleBody(n: Needle, angle: Float) {
    val p = n.pivot
    if (n.style == NeedleStyle.SMALL_BLACK) {
        // small dials: dark hub under the needle, with a soft shadow
        drawCircle(Color.Black.copy(alpha = 0.45f), n.knob + 2.5f, p + Offset(1f, 2f))
        drawCircle(Brush.radialGradient(listOf(Color(0xFF3C3C3C), Color(0xFF0C0C0C)), center = p - Offset(3f, 3f),
            radius = n.knob * 1.3f), n.knob, p)
    }
    rotate(angle, pivot = p) {
        val path = Path().apply {
            moveTo(p.x - n.baseWidth / 2, p.y - n.from)
            lineTo(p.x - n.tipWidth / 2, p.y - n.to + n.tipWidth / 2)
            quadraticBezierTo(p.x, p.y - n.to - n.tipWidth / 3, p.x + n.tipWidth / 2, p.y - n.to + n.tipWidth / 2)
            lineTo(p.x + n.baseWidth / 2, p.y - n.from)
            close()
        }
        // drop shadow, cast down and to the right whatever the needle's angle (light from the top left)
        val shadow = if (n.style == NeedleStyle.CRIMSON) Offset(1.2f, 1.8f) else Offset(1.8f, 2.6f)
        withTransform({ rotate(-angle, pivot = p); translate(shadow.x, shadow.y); rotate(angle, pivot = p) }) {
            drawPath(path, Color.Black.copy(alpha = 0.45f))
        }
        when (n.style) {
            NeedleStyle.RED -> {
                drawPath(path, NeedleRed)
                drawPath(path, NeedleRedEdge, style = Stroke(width = 1.2f))
                // the pale stripe along the needle, slightly right of centre as in the picture
                drawLine(NeedleRedLight, Offset(p.x + 1f, p.y - n.from), Offset(p.x + 0.6f, p.y - n.to + 2f),
                    strokeWidth = 1.8f, cap = StrokeCap.Round)
            }
            NeedleStyle.SMALL_BLACK -> {
                drawPath(path, Color(0xFF050505))
                drawLine(Color(0xFF9A9A9A), Offset(p.x, p.y - n.from - 2f), Offset(p.x, p.y - n.to + 2f),
                    strokeWidth = 1.8f, cap = StrokeCap.Round)
            }
            NeedleStyle.CRIMSON -> {
                drawPath(path, Crimson)
                drawPath(path, CrimsonEdge, style = Stroke(width = 0.8f))
            }
        }
    }
    if (n.style == NeedleStyle.RED) {
        // knob over the pivot: dark dome with a soft shadow, and the silver insert that turns with the needle
        drawCircle(Color.Black.copy(alpha = 0.5f), n.knob + 3f, p + Offset(1.5f, 2.5f))
        drawCircle(Brush.radialGradient(listOf(Color(0xFF4A4A4A), Color(0xFF151515), Color(0xFF050505)),
            center = p - Offset(n.knob * 0.35f, n.knob * 0.45f), radius = n.knob * 1.6f), n.knob, p)
        drawCircle(Color(0xFF000000), n.knob, p, style = Stroke(width = 1.2f))
        rotate(angle, pivot = p) {
            val w = n.insert.height
            val l = n.insert.width
            val topLeft = Offset(p.x - w / 2, p.y - l / 2 - 1.5f)
            drawRoundRect(Color(0xFF0A0A0A), topLeft - Offset(1.5f, 1.5f), Size(w + 3f, l + 3f), CornerRadius((w + 3f) / 2))
            drawRoundRect(Brush.verticalGradient(listOf(Color(0xFFD4D4D4), Color(0xFF8E8E8E)), topLeft.y, topLeft.y + l),
                topLeft, Size(w, l), CornerRadius(w / 2))
        }
    }
}
