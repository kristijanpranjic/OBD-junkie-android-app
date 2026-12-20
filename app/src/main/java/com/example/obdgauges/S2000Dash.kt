package com.example.obdgauges

import android.content.Context
import android.text.format.DateFormat
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import java.util.Calendar
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * HONDA S2000: a bar-graph cluster. The background picture has every segment switched off (very dark orange),
 * the speed display showing dim "888", and the warning lights off. The lit bars are separate pictures that are
 * revealed one whole segment at a time; the speed digits are lit segment cut-outs from the real display; the
 * clock, odometer and trip are drawn as red 7-segment digits. Positions come from [S2000Data].
 */
internal class S2000Art(val rev: ImageBitmap, val temp: ImageBitmap, val fuel: ImageBitmap, val digits: ImageBitmap)

@Composable
internal fun rememberS2000Art(): S2000Art {
    val rev = ImageBitmap.imageResource(R.drawable.dash_s2000_rev)
    val temp = ImageBitmap.imageResource(R.drawable.dash_s2000_temp)
    val fuel = ImageBitmap.imageResource(R.drawable.dash_s2000_fuel)
    val digits = ImageBitmap.imageResource(R.drawable.dash_s2000_digits)
    return remember(rev, temp, fuel, digits) { S2000Art(rev, temp, fuel, digits) }
}

/** Rev counter: one segment per 100 rpm, 80 orange to 8000, 10 red to 9000, and the last thin one past 9000. */
internal fun s2000RevSegments(rpm: Float?): Int = ((rpm ?: 0f) / 100f).toInt().coerceIn(0, 91)

/** Water temperature, 20 segments from C to H: 50 C and below none, 90 C (normal) half, 130 C all. */
internal fun s2000TempSegments(c: Float?): Int =
    if (c == null) 0 else ceil((c - 50f) / 80f * 20f).toInt().coerceIn(0, 20)

/** Fuel, 37 segments from E to F, by fuel level %. */
internal fun s2000FuelSegments(pct: Float?): Int =
    if (pct == null) 0 else ceil(pct / 100f * 37f).toInt().coerceIn(0, 37)

/** Clock text as four places (hour tens, hour, minute tens, minute), following the phone's 12/24-hour setting. */
internal fun s2000Clock(ctx: Context): String {
    val c = Calendar.getInstance()
    val hour = if (DateFormat.is24HourFormat(ctx)) c.get(Calendar.HOUR_OF_DAY)
               else c.get(Calendar.HOUR).let { if (it == 0) 12 else it }
    return "%2d%02d".format(hour, c.get(Calendar.MINUTE))
}

private val SmallRed = Color(0xFFF25D4F)

/** Draws everything live on the S2000, in the background picture's pixels. */
internal fun DrawScope.drawS2000(
    art: S2000Art, rpm: Float?, temp: Float?, fuel: Float?, kmh: Float?, odo: Float?, trip: Float?, clock: String,
) {
    drawBar(art.rev, S2000Data.REV_BOUNDS, S2000Data.REV_CROP, s2000RevSegments(rpm))
    drawBar(art.temp, S2000Data.TEMP_BOUNDS, S2000Data.TEMP_CROP, s2000TempSegments(temp))
    drawBar(art.fuel, S2000Data.FUEL_BOUNDS, S2000Data.FUEL_CROP, s2000FuelSegments(fuel))

    // speed, km/h, right-aligned in three digits (unused places show only the dim ghost segments)
    val speed = kmh?.roundToInt()?.coerceIn(0, 999)?.toString()?.padStart(3, ' ') ?: "   "
    speed.forEachIndexed { i, ch ->
        val x = S2000Data.SPEED_POS[i * 2]
        val y = S2000Data.SPEED_POS[i * 2 + 1]
        for (seg in segmentsOf(ch)) {
            drawImage(
                art.digits,
                srcOffset = IntOffset((seg - 'a') * S2000Data.SEG_W, 0),
                srcSize = IntSize(S2000Data.SEG_W, S2000Data.SEG_H),
                dstOffset = IntOffset(x.roundToInt(), y.roundToInt()),
                dstSize = IntSize(S2000Data.SEG_W, S2000Data.SEG_H),
                filterQuality = FilterQuality.High,
            )
        }
    }

    val w = S2000Data.DIGIT_W
    val h = S2000Data.DIGIT_H
    val t = h * 0.1f
    val slant = 0.08f
    fun digitAt(ch: Char, right: Float, top: Float, dw: Float = w, dh: Float = h) =
        drawSegments(ch, right - dw - dh * slant, top, dw, dh, t, slant, SmallRed)

    // odometer, whole km in six places; "------" when the car doesn't report it
    val odoText = odo?.let { it.toLong().coerceIn(0, 999_999).toString().padStart(6, ' ') } ?: "------"
    odoText.forEachIndexed { i, ch -> digitAt(ch, S2000Data.ODO_RIGHTS[i], S2000Data.ODO_TOP) }

    // trip A: 0.0 to 999.9 km (wraps like the real one)
    trip?.let {
        val tenths = ((it * 10f).toLong() % 10_000).toInt()
        val text = (tenths / 10).toString().padStart(3, ' ') + (tenths % 10).toString()
        text.forEachIndexed { i, ch -> digitAt(ch, S2000Data.TRIP_RIGHTS[i], S2000Data.TRIP_TOP) }
        val d = t * 1.1f
        drawRect(SmallRed, Offset(S2000Data.TRIP_DOT_X - d / 2, S2000Data.TRIP_DOT_Y - d / 2), Size(d, d))
    }

    // clock h:mm
    clock.forEachIndexed { i, ch ->
        digitAt(ch, S2000Data.CLOCK_RIGHTS[i], S2000Data.CLOCK_TOP, S2000Data.CLOCK_W, S2000Data.CLOCK_H)
    }
    val d = t * 1.25f
    for (fy in floatArrayOf(0.29f, 0.73f)) {
        val cy = S2000Data.CLOCK_TOP + S2000Data.CLOCK_H * fy
        val cx = S2000Data.COLON_X + (S2000Data.CLOCK_H * (1f - fy)) * slant
        drawRect(SmallRed, Offset(cx - d / 2, cy - d / 2), Size(d, d))
    }
}

/**
 * One bar: the lit picture shown only over its first [lit] segments. [bounds] holds the segment boundaries
 * (inner x, inner y, outer x, outer y); the area between boundary 0 and boundary [lit] is exactly those segments.
 */
private fun DrawScope.drawBar(img: ImageBitmap, bounds: FloatArray, crop: FloatArray, lit: Int) {
    if (lit <= 0) return
    val path = Path().apply {
        moveTo(bounds[2], bounds[3])
        for (i in 1..lit) lineTo(bounds[i * 4 + 2], bounds[i * 4 + 3])
        for (i in lit downTo 0) lineTo(bounds[i * 4], bounds[i * 4 + 1])
        close()
    }
    clipPath(path) {
        drawImage(
            img,
            dstOffset = IntOffset(crop[0].toInt(), crop[1].toInt()),
            dstSize = IntSize((crop[2] - crop[0]).toInt(), (crop[3] - crop[1]).toInt()),
            filterQuality = FilterQuality.High,
        )
    }
}
