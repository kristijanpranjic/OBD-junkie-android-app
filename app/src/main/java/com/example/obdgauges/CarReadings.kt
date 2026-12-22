package com.example.obdgauges

/**
 * Readings that only some makes report, asked with the manufacturer's own request (service 22, "read data by
 * identifier") from one control module, instead of the standard OBD-II mode 01 that every car answers.
 *
 * Only read requests are used here: nothing is ever written to the car.
 *
 * A reading can sit at different addresses on different generations of the same make, so each one lists the
 * known [CarReading.variants]. ADD MORE tries them in order with the car connected and keeps the first one that
 * answers with a believable value (inside min..max). A reading the car doesn't answer is never added.
 */
data class ExtPid(
    /** CAN id of the module asked: 7E0 engine, 7E1 gearbox, 720 instrument cluster. */
    val header: String,
    /** Data identifier, 4 hex digits ("1E1C"); the request is "22" + did, the answer starts "62" + did. */
    val did: String,
)

class CarVariant(val ext: ExtPid, val decode: (IntArray) -> Float?)

class CarReading(
    /** Make as the VIN decoder names it ("Mazda"). */
    val make: String,
    val label: String,
    val icon: GaugeIcon,
    val unit: String,
    val min: Float,
    val max: Float,
    val decimals: Int,
    val variants: List<CarVariant>,
) {
    fun gauge(v: CarVariant) = GaugeDef(label, icon, null, unit, min, max, decimals, ext = v.ext, make = make, decode = v.decode)
}

object CarReadings {
    private fun s16(b: IntArray): Int? = if (b.size >= 2) ((b[0] shl 8) or b[1]).toShort().toInt() else null

    /**
     * Mazda (and Ford-built Mazdas). Sources: ScanGauge's Mazda X-Gauge list (the same three addresses, each on
     * the engine or the gearbox module) and Mazda owners' Torque / RaceChrono setups.
     */
    private val mazda = listOf(
        CarReading("Mazda", "ATF-TEMP", GaugeIcon.GEARBOX, "°C", 20f, 130f, 0, buildList {
            // Skyactiv (2012 on): signed 16-bit, 1/16 °C
            for (h in listOf("7E1", "7E0")) add(CarVariant(ExtPid(h, "1E1C")) { b -> s16(b)?.let { it / 16f } })
            // Ford-built automatics: 1 byte, ScanGauge's  °F = A * 42 / 25 - 57
            for (h in listOf("7E0", "7E1")) add(CarVariant(ExtPid(h, "17B3")) { b ->
                b.getOrNull(0)?.let { (it * 42f / 25f - 57f - 32f) * 5f / 9f }
            })
            // older Mazda automatics: 16-bit, whole °C
            for (h in listOf("7E0", "7E1")) add(CarVariant(ExtPid(h, "11BD")) { b -> s16(b)?.toFloat() })
        }),
    ) + (1..4).map { n ->
        // tyre pressure sensors on newer Mazdas (instrument cluster, 720): 1.373 kPa per step
        CarReading("Mazda", "TYRE $n", GaugeIcon.TYRE, "bar", 0f, 4f, 2,
            listOf(CarVariant(ExtPid("720", "2A0${4 + n}")) { b -> b.getOrNull(0)?.let { it * 1.373f / 100f } }))
    }

    val all: List<CarReading> = mazda

    /** The readings worth trying on this make; every one when the make is unknown (the car decides). */
    fun forMake(make: String?): List<CarReading> = if (make == null) all else all.filter { it.make == make }

    /** Rebuilds a saved gauge ("ATF-TEMP|7E1|1E1C"); null if this app version no longer has it. */
    fun restore(key: String): GaugeDef? {
        val (label, header, did) = key.split('|').takeIf { it.size == 3 } ?: return null
        val r = all.firstOrNull { it.label == label } ?: return null
        val v = r.variants.firstOrNull { it.ext.header == header && it.ext.did == did } ?: return null
        return r.gauge(v)
    }

    fun key(g: GaugeDef): String? = g.ext?.let { "${g.label}|${it.header}|${it.did}" }
}
