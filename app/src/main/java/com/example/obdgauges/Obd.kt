package com.example.obdgauges

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * One row on the MFD. [pid] is the standard OBD-II mode 01 PID (hex string, e.g. "05").
 * A null [pid] means the car publishes no such reading, so the row always shows "---".
 * [decode] turns the raw data bytes into a display value. A null value is shown as "---".
 */
data class GaugeDef(
    val label: String,
    val icon: GaugeIcon,
    val pid: String?,
    val unit: String,
    val min: Float,
    val max: Float,
    val decimals: Int,
    /** Data bytes the car answers with for this PID (needed to split several-PID replies). */
    val len: Int = 1,
    /** A make-specific reading (service 22 from one module, see CarReadings.kt) instead of a mode 01 [pid]. */
    val ext: ExtPid? = null,
    /** The make an [ext] reading belongs to ("Mazda"), shown in Customize. */
    val make: String? = null,
    val decode: (IntArray) -> Float?,
)

/** The main screen has room for this many gauge rows; Customize Gauges never lets more be ticked on. */
const val MAX_GAUGES = 6

enum class GaugeIcon { VOLTAGE, SPEED, RPM, OIL_TEMP, WATER_TEMP, ACCEL, INTAKE_TEMP, PURGE, OXYGEN, PRESSURE, MAF, FUEL, GENERIC, GEARBOX, TYRE }

/**
 * What a stock Mazda 6 GG actually exposes on the generic OBD-II port.
 *
 * VOLTAGE: control module (battery) voltage, PID 42, shown from 9 to 16 V. It is read by the ECU,
 * so it can differ slightly from the voltage at the battery terminals.
 *
 * OIL-TEMP (PID 5C) is optional in the standard and many Mazda ECUs of this era do not answer it,
 * in which case that row also shows "---".
 *
 * ACCELERATION is the accelerator/throttle opening in % (PID 11).
 */
object Gauges {
    /** Built-in gauges, then the ones ADD MORE found on this car. Compose screens redraw when it changes. */
    val all: List<GaugeDef> get() = base + extras

    /** Readings ADD MORE added (saved, so they're there after a restart). */
    var extras by mutableStateOf(emptyList<GaugeDef>())
        private set

    private var loaded = false
    fun load(ctx: android.content.Context) {
        if (loaded) return
        loaded = true
        val pids = prefs(ctx).getStringSet("extra_pids", emptySet()).orEmpty()
        val car = prefs(ctx).getStringSet("car_pids", emptySet()).orEmpty()
        extras = catalog.filter { it.pid in pids } + car.sorted().mapNotNull { CarReadings.restore(it) }
    }

    /** Adds make-specific readings that ADD MORE found on this car (saved, like the others). */
    fun addCarReadings(ctx: android.content.Context, found: List<GaugeDef>) {
        val new = found.filter { f -> all.none { it.label == f.label } }
        if (new.isEmpty()) return
        extras = extras + new
        prefs(ctx).edit().putStringSet("car_pids", HashSet(extras.mapNotNull { CarReadings.key(it) })).apply()
    }

    /** Adds the catalog readings among [supported] PIDs that aren't gauges yet. Returns the new ones. */
    fun addSupported(ctx: android.content.Context, supported: Set<String>): List<GaugeDef> {
        val have = all.mapNotNull { it.pid }.toSet()
        val new = catalog.filter { it.pid in supported && it.pid !in have }
        if (new.isNotEmpty()) {
            extras = extras + new
            prefs(ctx).edit().putStringSet("extra_pids", HashSet(extras.mapNotNull { it.pid })).apply()
        }
        return new
    }

    private fun prefs(ctx: android.content.Context) = ctx.getSharedPreferences("mfd", android.content.Context.MODE_PRIVATE)

    /**
     * Odometer, PID A6: total distance in 0.1 km (4 bytes). Only newer cars report it (roughly 2019 on).
     * Shown in the DIGIT. DASH odometer windows, not as a gauge row.
     */
    val odometer = GaugeDef("ODOMETER", GaugeIcon.GENERIC, "A6", "km", 0f, 999_999f, 0, len = 4) { b ->
        if (b.size >= 4) ((b[0].toLong() shl 24) or (b[1].toLong() shl 16) or (b[2].toLong() shl 8) or b[3].toLong()) / 10f
        else null
    }

    /** Bytes per PID, for every gauge this app knows. */
    val pidLength: Map<String, Int> by lazy {
        (base + catalog + odometer).filter { it.pid != null }.associate { it.pid!! to it.len } + ("01" to 4)
    }

    private val base = listOf(
        GaugeDef("VOLTAGE", GaugeIcon.VOLTAGE, "42", "V", 9f, 16f, 1, len = 2) { b ->
            if (b.size >= 2) (b[0] * 256 + b[1]) / 1000f else null
        },
        GaugeDef("SPEED", GaugeIcon.SPEED, "0D", "km/h", 0f, 240f, 0) { b ->
            b.getOrNull(0)?.toFloat()
        },
        GaugeDef("RPM", GaugeIcon.RPM, "0C", "rpm", 0f, 8000f, 0, len = 2) { b ->
            if (b.size >= 2) (b[0] * 256 + b[1]) / 4f else null
        },
        GaugeDef("OIL-TEMP", GaugeIcon.OIL_TEMP, "5C", "°C", 40f, 160f, 0) { b ->
            b.getOrNull(0)?.let { it - 40f }
        },
        GaugeDef("W-TEMP", GaugeIcon.WATER_TEMP, "05", "°C", 40f, 150f, 0) { b ->
            b.getOrNull(0)?.let { it - 40f }
        },
        GaugeDef("ACCELERATION", GaugeIcon.ACCEL, "11", "%", 0f, 100f, 1) { b ->
            b.getOrNull(0)?.let { it * 100f / 255f }
        },
        GaugeDef("INT-TEMP", GaugeIcon.INTAKE_TEMP, "0F", "°C", -20f, 80f, 0) { b ->
            b.getOrNull(0)?.let { it - 40f }
        },
        // extra readings (Customize Gauges; off until ticked). The Mazda 6 answers all four (checked with Torque).
        // Commanded evaporative purge, PID 2E: 0 to 100 %
        GaugeDef("COM-EVA", GaugeIcon.PURGE, "2E", "%", 0f, 100f, 0) { b ->
            b.getOrNull(0)?.let { it * 100f / 255f }
        },
        // Oxygen sensor 1, wide range: PID 34, bytes C and D are the current, (256C + D) / 256 - 128 mA.
        // Around 0 mA at the ideal mixture, negative = rich, positive = lean; the bar spans -2 to +2 mA.
        GaugeDef("OXYGEN", GaugeIcon.OXYGEN, "34", "mA", -2f, 2f, 2, len = 4) { b ->
            if (b.size >= 4) (b[2] * 256 + b[3]) / 256f - 128f else null
        },
        // Intake manifold absolute pressure, PID 0B: kPa (about 30 at idle, about 100 at full throttle)
        GaugeDef("INT-PRESS", GaugeIcon.PRESSURE, "0B", "kPa", 0f, 110f, 0) { b ->
            b.getOrNull(0)?.toFloat()
        },
        // Mass air flow, PID 10: (256A + B) / 100 g/s (a few g/s at idle, about 150 flat out on the 2.3)
        GaugeDef("MAF AIR", GaugeIcon.MAF, "10", "g/s", 0f, 160f, 1, len = 2) { b ->
            if (b.size >= 2) (b[0] * 256 + b[1]) / 100f else null
        },
        GaugeDef("FUEL-LVL", GaugeIcon.FUEL, "2F", "%", 0f, 100f, 0) { b -> b.getOrNull(0)?.let { it * 100f / 255f } },
        GaugeDef("TIMING", GaugeIcon.GENERIC, "0E", "°", -10f, 50f, 1) { b -> b.getOrNull(0)?.let { it / 2f - 64f } },
        GaugeDef("LOAD", GaugeIcon.GENERIC, "04", "%", 0f, 100f, 0) { b -> b.getOrNull(0)?.let { it * 100f / 255f } },
        GaugeDef("BARO", GaugeIcon.PRESSURE, "33", "kPa", 70f, 110f, 0) { b -> b.getOrNull(0)?.toFloat() },
        GaugeDef("FUEL-TRIM", GaugeIcon.FUEL, "06", "%", -25f, 25f, 1) { b -> b.getOrNull(0)?.let { (it - 128) * 100f / 128f } },
        GaugeDef("CAT-TEMP", GaugeIcon.INTAKE_TEMP, "3C", "°C", 0f, 900f, 0, len = 2) { b ->
            if (b.size >= 2) (b[0] * 256 + b[1]) / 10f - 40f else null
        },
    )

    /** Everything after the first MAX_GAUGES starts switched off, so the main screen keeps its first ones. */
    val addedLater: Set<String> get() = all.drop(MAX_GAUGES).map { it.label }.toSet()

    /**
     * Other standard OBD-II readings ADD MORE can add when the car reports it supports them.
     * Names are at most 9 characters so they never reach the tick box.
     */
    private val catalog = listOf(
        GaugeDef("L-TRIM 1", GaugeIcon.FUEL, "07", "%", -25f, 25f, 1) { b -> b.getOrNull(0)?.let { (it - 128) * 100f / 128f } },
        GaugeDef("S-TRIM 2", GaugeIcon.FUEL, "08", "%", -25f, 25f, 1) { b -> b.getOrNull(0)?.let { (it - 128) * 100f / 128f } },
        GaugeDef("L-TRIM 2", GaugeIcon.FUEL, "09", "%", -25f, 25f, 1) { b -> b.getOrNull(0)?.let { (it - 128) * 100f / 128f } },
        GaugeDef("FUEL-PRES", GaugeIcon.PRESSURE, "0A", "kPa", 0f, 765f, 0) { b -> b.getOrNull(0)?.let { it * 3f } },
        GaugeDef("O2 B1S1", GaugeIcon.OXYGEN, "14", "V", 0f, 1.1f, 2, len = 2) { b -> b.getOrNull(0)?.let { it / 200f } },
        GaugeDef("O2 B1S2", GaugeIcon.OXYGEN, "15", "V", 0f, 1.1f, 2, len = 2) { b -> b.getOrNull(0)?.let { it / 200f } },
        GaugeDef("RUN-TIME", GaugeIcon.GENERIC, "1F", "s", 0f, 3600f, 0, len = 2) { b -> if (b.size >= 2) (b[0] * 256 + b[1]).toFloat() else null },
        GaugeDef("MIL-DIST", GaugeIcon.GENERIC, "21", "km", 0f, 1000f, 0, len = 2) { b -> if (b.size >= 2) (b[0] * 256 + b[1]).toFloat() else null },
        GaugeDef("RAIL-PRES", GaugeIcon.PRESSURE, "22", "kPa", 0f, 5000f, 0, len = 2) { b -> if (b.size >= 2) (b[0] * 256 + b[1]) * 0.079f else null },
        GaugeDef("EGR-CMD", GaugeIcon.GENERIC, "2C", "%", 0f, 100f, 0) { b -> b.getOrNull(0)?.let { it * 100f / 255f } },
        GaugeDef("EGR-ERR", GaugeIcon.GENERIC, "2D", "%", -100f, 100f, 0) { b -> b.getOrNull(0)?.let { it * 100f / 128f - 100f } },
        GaugeDef("WARM-UPS", GaugeIcon.GENERIC, "30", "", 0f, 255f, 0) { b -> b.getOrNull(0)?.toFloat() },
        GaugeDef("CLR-DIST", GaugeIcon.GENERIC, "31", "km", 0f, 5000f, 0, len = 2) { b -> if (b.size >= 2) (b[0] * 256 + b[1]).toFloat() else null },
        GaugeDef("CAT-TEMP2", GaugeIcon.INTAKE_TEMP, "3D", "°C", 0f, 900f, 0, len = 2) { b -> if (b.size >= 2) (b[0] * 256 + b[1]) / 10f - 40f else null },
        GaugeDef("ABS-LOAD", GaugeIcon.GENERIC, "43", "%", 0f, 100f, 0, len = 2) { b -> if (b.size >= 2) (b[0] * 256 + b[1]) * 100f / 255f else null },
        GaugeDef("LAMBDA", GaugeIcon.OXYGEN, "44", "λ", 0.7f, 1.3f, 2, len = 2) { b -> if (b.size >= 2) (b[0] * 256 + b[1]) * 2f / 65536f else null },
        GaugeDef("REL-THROT", GaugeIcon.ACCEL, "45", "%", 0f, 100f, 0) { b -> b.getOrNull(0)?.let { it * 100f / 255f } },
        GaugeDef("AMB-TEMP", GaugeIcon.INTAKE_TEMP, "46", "°C", -20f, 50f, 0) { b -> b.getOrNull(0)?.let { it - 40f } },
        GaugeDef("THROT-B", GaugeIcon.ACCEL, "47", "%", 0f, 100f, 0) { b -> b.getOrNull(0)?.let { it * 100f / 255f } },
        GaugeDef("PEDAL-D", GaugeIcon.ACCEL, "49", "%", 0f, 100f, 0) { b -> b.getOrNull(0)?.let { it * 100f / 255f } },
        GaugeDef("PEDAL-E", GaugeIcon.ACCEL, "4A", "%", 0f, 100f, 0) { b -> b.getOrNull(0)?.let { it * 100f / 255f } },
        GaugeDef("THROT-CMD", GaugeIcon.ACCEL, "4C", "%", 0f, 100f, 0) { b -> b.getOrNull(0)?.let { it * 100f / 255f } },
        GaugeDef("REL-PEDAL", GaugeIcon.ACCEL, "5A", "%", 0f, 100f, 0) { b -> b.getOrNull(0)?.let { it * 100f / 255f } },
        GaugeDef("FUEL-RATE", GaugeIcon.FUEL, "5E", "L/h", 0f, 30f, 1, len = 2) { b -> if (b.size >= 2) (b[0] * 256 + b[1]) / 20f else null },
    )
}

/** ELM327 client. Works over any [ObdTransport] (classic Bluetooth, Bluetooth LE or Wi-Fi). */
class ObdClient(private val transport: ObdTransport) {
    /** One command at a time: the gauge loop and the diagnostic page share the adapter. */
    private val lock = Mutex()
    private suspend fun request(cmd: String, timeoutMs: Long = 2500) = lock.withLock {
        transport.request(cmd, timeoutMs).also { if (it.isNotEmpty()) lastAnswer = System.currentTimeMillis() }
    }

    /**
     * When the adapter last answered anything (even "NO DATA" with the engine off). If it goes quiet,
     * the Bluetooth link is dead (head unit slept, adapter slept), and the gauge loop reconnects.
     */
    @Volatile var lastAnswer = System.currentTimeMillis()
        private set

    /** Adapter answers "010C1" (stop after the first reply instead of waiting for more ECUs). */
    private var countOk = false
    /** Adapter + car answer several PIDs in one request ("010C0D11"), and whether the count suffix works with it. */
    private var multiOk = false
    private var multiCountOk = false
    /** The car talks 11-bit CAN (most cars from about 2008, Mazda 6 from 2002): make-specific readings work. */
    private var can11 = false

    suspend fun connect() {
        transport.open()
        // reset, echo off, linefeeds off, spaces off, headers off, auto protocol
        if (request("ATZ", 4000).isEmpty() && request("ATZ", 3000).isEmpty())
            throw java.io.IOException("adapter not answering")
        for (cmd in listOf("ATE0", "ATL0", "ATS0", "ATH0", "ATSP0")) {
            request(cmd)
        }
        // warm up protocol detection (Mazda 6 GG uses ISO 15765-4 CAN 11bit/500k)
        request("0100", 8000)
        // speed-ups, each tested so older or clone adapters still work:
        // aggressive adaptive timing (shorter wait for the car's answer), falling back to normal adaptive timing
        if (!request("ATAT2").contains("OK")) request("ATAT1")
        countOk = parse(request("010C1"), "0C") != null
        val probe = listOf("0C", "0D", "11")
        multiCountOk = parseMany(request("010C0D11" + "1"), probe).size == probe.size
        multiOk = multiCountOk || parseMany(request("010C0D11"), probe).size == probe.size
        // protocol found by ATSP0: 6 = CAN 11-bit 500k, 8 = CAN 11-bit 250k ("A6" while still automatic)
        can11 = request("ATDPN").uppercase().trim().trimEnd('>').trim().let { it.endsWith("6") || it.endsWith("8") }
    }

    /**
     * A make-specific reading: service 22 to one module (its CAN id as the header), then back to the
     * standard broadcast header 7DF for everything else. Null when the car doesn't answer it.
     */
    suspend fun readExt(ext: ExtPid): IntArray? {
        if (!can11) return null
        lock.withLock {
            try {
                if (!transport.request("ATSH${ext.header}", 2500).contains("OK")) return null
                val reply = transport.request("22${ext.did}", 2500)
                if (reply.isNotEmpty()) lastAnswer = System.currentTimeMillis()
                return parseService22(reply, ext.did)
            } finally {
                transport.request("ATSH7DF", 2500)
            }
        }
    }

    /** "621E1C0A40" -> [0x0A, 0x40]. Negative answers ("7F22 31", not supported) give null. */
    private fun parseService22(reply: String, did: String): IntArray? {
        val lines = reply.uppercase().replace(" ", "").split('\r', '\n').map { it.trim() }.filter { it.isNotEmpty() }
        if (lines.any { it.contains("NODATA") || it.contains("?") || it.contains("ERROR") }) return null
        val framed = lines.any { Regex("^[0-9A-F]:").containsMatchIn(it) }
        val hex = lines.filter { !framed || it.contains(':') }.joinToString("") { it.substringAfter(':') }
        val marker = "62$did"
        val i = hex.indexOf(marker); if (i < 0) return null
        val data = hex.substring(i + marker.length).let { it.substring(0, it.length - it.length % 2) }
        if (data.isEmpty()) return null
        return IntArray(data.length / 2) { data.substring(it * 2, it * 2 + 2).toIntOrNull(16) ?: return null }
    }

    /** Tries each address of a make-specific reading; the first one that answers with a believable value. */
    suspend fun probe(r: CarReading): CarVariant? {
        if (!can11) return null
        for (v in r.variants) {
            val value = readExt(v.ext)?.let { v.decode(it) } ?: continue
            if (value in r.min - 30f..r.max + 30f) return v
        }
        return null
    }

    /** Data bytes each PID answers with, needed to split a several-PID reply. */
    private val pidLength get() = Gauges.pidLength

    /**
     * Reads several gauges at once: up to 6 PIDs in one request when the adapter and car allow it
     * (one round trip instead of six), else one request per gauge with the reply-count shortcut.
     */
    suspend fun readMany(gauges: List<GaugeDef>): Map<String, Float?> {
        val out = HashMap<String, Float?>()
        val withPid = gauges.filter { it.pid != null && it.pid in pidLength }
        gauges.filter { it.pid == null }.forEach { out[it.label] = if (it.ext != null) read(it) else null }
        if (multiOk && withPid.size > 1) {
            for (group in withPid.chunked(6)) {
                val pids = group.map { it.pid!! }
                val got = parseMany(request("01" + pids.joinToString("") + if (multiCountOk) "1" else ""), pids)
                for (g in group) out[g.label] = got[g.pid]?.let { g.decode(it) }
            }
        } else {
            for (g in withPid) out[g.label] = read(g)
        }
        gauges.filter { it.pid != null && it.pid !in pidLength }.forEach { out[it.label] = read(it) }
        return out
    }

    fun close() = transport.close()

    /** The car's VIN (mode 09, PID 02), or null if the car doesn't report it (common before about 2005). */
    suspend fun readVin(): String? = Cars.parseVin(request("0902", 6000))

    /** Returns the decoded value for this gauge, or null if the car doesn't support it. */
    suspend fun read(g: GaugeDef): Float? {
        g.ext?.let { ext -> return readExt(ext)?.let { g.decode(it) } }
        val pid = g.pid ?: return null
        val bytes = parse(request("01$pid" + if (countOk) "1" else ""), pid) ?: return null
        return g.decode(bytes)
    }

    /**
     * Which mode 01 PIDs the car supports: asks 0100, 0120, 0140... each answers a 32-bit map of the
     * next 32 PIDs, and its last bit says whether the next range exists.
     */
    suspend fun supportedPids(): Set<String> {
        val out = HashSet<String>()
        var base = 0
        while (base <= 0xA0) {
            val range = "%02X".format(base)
            val b = parse(request("01$range", 4000), range) ?: break
            if (b.size < 4) break
            for (i in 0 until 32) {
                if (b[i / 8] and (0x80 shr (i % 8)) != 0) out += "%02X".format(base + i + 1)
            }
            if (b[3] and 0x01 == 0) break
            base += 0x20
        }
        return out
    }

    /** Check engine light state and number of stored codes (PID 01 01), or null if unanswered. */
    suspend fun milStatus(): Pair<Boolean, Int>? {
        val b = parse(request("0101"), "01") ?: return null
        val a = b.getOrNull(0) ?: return null
        return (a and 0x80 != 0) to (a and 0x7F)
    }

    /**
     * Reads trouble codes. [mode] "03" = stored (confirmed), "07" = pending, "0A" = permanent.
     * Returns codes like "P0301"; empty if none; null if the car doesn't answer that mode.
     */
    suspend fun readDtcs(mode: String): List<String>? {
        val reply = request(mode, 6000)
        return Dtc.parseReply(reply, mode)
    }

    /** Mode 04: clears stored codes, freeze frame and readiness monitors, and turns the check engine light off. */
    suspend fun clearDtcs(): Boolean {
        val reply = request("04", 6000).replace("\r", "").replace("\n", "").replace(" ", "").uppercase()
        return reply.contains("44")
    }

    /**
     * Splits a several-PID reply into each PID's bytes. Single frame: "410C1AF80D3211FF".
     * Longer replies come in numbered CAN frames: "00E" (byte count), "0:410C1AF80D32", "1:11FF...".
     */
    private fun parseMany(reply: String, pids: List<String>): Map<String, IntArray> {
        val lines = reply.uppercase().replace(" ", "").split('\r', '\n').map { it.trim() }.filter { it.isNotEmpty() }
        if (lines.any { it.contains("NODATA") || it.contains("?") || it.contains("ERROR") }) return emptyMap()
        val framed = lines.any { Regex("^[0-9A-F]:").containsMatchIn(it) }
        val hex = lines.filter { !framed || it.contains(':') }.joinToString("") { it.substringAfter(':') }
        val start = hex.indexOf("41"); if (start < 0) return emptyMap()
        val out = HashMap<String, IntArray>()
        var i = start + 2
        while (i + 2 <= hex.length) {
            val pid = hex.substring(i, i + 2)
            if (pid !in pids) break
            val n = pidLength[pid] ?: break
            if (i + 2 + n * 2 > hex.length) break
            out[pid] = IntArray(n) { hex.substring(i + 2 + it * 2, i + 4 + it * 2).toIntOrNull(16) ?: return out }
            i += 2 + n * 2
        }
        return out
    }

    /** Extracts data bytes from a reply like "410C1AF8" (spaces off). */
    private fun parse(reply: String, pid: String): IntArray? {
        val clean = reply.replace("\r", "").replace("\n", "").replace(" ", "").uppercase()
        if (clean.contains("NODATA") || clean.contains("?") || clean.contains("ERROR")) return null
        val marker = "41$pid"
        val i = clean.indexOf(marker)
        if (i < 0) return null
        val hex = clean.substring(i + marker.length)
        val n = hex.length / 2
        if (n == 0) return null
        return IntArray(n) { hex.substring(it * 2, it * 2 + 2).toIntOrNull(16) ?: return null }
    }
}
