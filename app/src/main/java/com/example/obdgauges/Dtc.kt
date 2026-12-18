package com.example.obdgauges

enum class DtcKind(val label: String) { STORED("STORED"), PENDING("PENDING"), PERMANENT("PERMANENT") }

data class DtcEntry(val code: String, val kind: DtcKind) {
    val meaning: String get() = Dtc.describe(code)
}

/** Decoding of OBD-II trouble codes (SAE J2012) and their meanings. */
object Dtc {

    /**
     * Parses an ELM327 reply to mode 03 / 07 / 0A (headers and spaces off) into codes.
     * Handles CAN replies (count byte, possibly multi-frame "0:" "1:" lines) and older protocols
     * (one "43" line per 3 codes). Returns null for NO DATA / errors.
     */
    fun parseReply(reply: String, mode: String): List<String>? {
        val responseId = when (mode.uppercase()) { "03" -> "43"; "07" -> "47"; else -> "4A" }
        val lines = reply.uppercase().split('\r', '\n').map { it.replace(" ", "").trim() }
            .filter { it.isNotEmpty() && it != "SEARCHING..." && !it.startsWith("BUSINIT") }
        if (lines.isEmpty() || lines.any { it.contains("NODATA") || it.contains("ERROR") || it.contains("?") || it.contains("UNABLE") })
            return if (lines.any { it.contains("NODATA") }) emptyList() else null

        val multiFrame = lines.any { Regex("^[0-9A-F]:").containsMatchIn(it) }
        val codes = mutableListOf<String>()
        if (multiFrame) {
            // "00A" (length) then "0:43..." "1:...": join the frames in order
            val data = lines.filter { it.contains(':') }.joinToString("") { it.substringAfter(':') }
            codes += codesAfter(data, responseId, canCount = true)
        } else {
            for (line in lines) codes += codesAfter(line, responseId, canCount = null)
        }
        return codes.distinct()
    }

    private fun codesAfter(hex: String, id: String, canCount: Boolean?): List<String> {
        val i = hex.indexOf(id)
        if (i < 0) return emptyList()
        var body = hex.substring(i + id.length)
        // CAN replies carry a count byte first: count * 2 bytes follow
        val count = body.take(2).toIntOrNull(16)
        val looksCan = canCount == true || (count != null && (body.length - 2) / 4 == count && (body.length - 2) % 4 == 0)
        if (looksCan) body = body.drop(2)
        return body.chunked(4).filter { it.length == 4 && it != "0000" }.map { decode(it) }
    }

    /** "0133" -> "P0133", "C123" -> "U0123"... (first two bits: P C B U). */
    fun decode(hex4: String): String {
        val first = hex4[0].digitToInt(16)
        val letter = "PCBU"[first shr 2]
        return "$letter${first and 3}${hex4.substring(1)}"
    }

    fun describe(code: String): String {
        MEANINGS[code]?.let { return it }
        if (code.length != 5) return "Unknown code"
        val generic = code[1] == '0' || code[1] == '2'
        val area = when (code[0]) {
            'P' -> when (code[2]) {
                '0', '1' -> "Fuel and air metering"
                '2' -> "Fuel and air metering (injector circuit)"
                '3' -> "Ignition system or misfire"
                '4' -> "Auxiliary emission controls"
                '5' -> "Vehicle speed, idle control or auxiliary inputs"
                '6' -> "Computer or output circuit"
                '7', '8', '9' -> "Transmission"
                else -> "Powertrain"
            }
            'C' -> "Chassis (ABS, brakes, steering, suspension)"
            'B' -> "Body (airbags, climate, lighting, seats)"
            'U' -> "Network communication between control modules"
            else -> "Unknown system"
        }
        return if (generic) "$area fault (no description stored for this code)"
        else "Mazda-specific code: $area. Tap to look it up."
    }

    /** Common generic SAE J2012 codes. Anything else falls back to [describe]'s system description. */
    private val MEANINGS: Map<String, String> = mapOf(
        // Fuel and air metering
        "P0010" to "Camshaft position actuator circuit (bank 1)",
        "P0011" to "Camshaft timing over-advanced or system performance (bank 1)",
        "P0012" to "Camshaft timing over-retarded (bank 1)",
        "P0013" to "Exhaust camshaft position actuator circuit (bank 1)",
        "P0016" to "Crankshaft / camshaft position correlation (bank 1 sensor A)",
        "P0030" to "O2 sensor heater control circuit (bank 1 sensor 1)",
        "P0031" to "O2 sensor heater control circuit low (bank 1 sensor 1)",
        "P0032" to "O2 sensor heater control circuit high (bank 1 sensor 1)",
        "P0036" to "O2 sensor heater control circuit (bank 1 sensor 2)",
        "P0037" to "O2 sensor heater control circuit low (bank 1 sensor 2)",
        "P0038" to "O2 sensor heater control circuit high (bank 1 sensor 2)",
        "P0068" to "MAP / MAF and throttle position correlation",
        "P0100" to "Mass air flow (MAF) circuit malfunction",
        "P0101" to "Mass air flow (MAF) circuit range / performance",
        "P0102" to "Mass air flow (MAF) circuit low input",
        "P0103" to "Mass air flow (MAF) circuit high input",
        "P0105" to "Manifold absolute pressure (MAP) circuit malfunction",
        "P0106" to "Manifold absolute pressure (MAP) circuit range / performance",
        "P0107" to "Manifold absolute pressure (MAP) circuit low input",
        "P0108" to "Manifold absolute pressure (MAP) circuit high input",
        "P0110" to "Intake air temperature circuit malfunction",
        "P0111" to "Intake air temperature circuit range / performance",
        "P0112" to "Intake air temperature circuit low input",
        "P0113" to "Intake air temperature circuit high input",
        "P0115" to "Engine coolant temperature circuit malfunction",
        "P0116" to "Engine coolant temperature circuit range / performance",
        "P0117" to "Engine coolant temperature circuit low input",
        "P0118" to "Engine coolant temperature circuit high input",
        "P0120" to "Throttle position sensor A circuit malfunction",
        "P0121" to "Throttle position sensor A circuit range / performance",
        "P0122" to "Throttle position sensor A circuit low input",
        "P0123" to "Throttle position sensor A circuit high input",
        "P0125" to "Coolant temperature too low for closed loop fuel control",
        "P0128" to "Coolant thermostat (coolant temperature below thermostat regulating temperature)",
        "P0130" to "O2 sensor circuit malfunction (bank 1 sensor 1)",
        "P0131" to "O2 sensor circuit low voltage (bank 1 sensor 1)",
        "P0132" to "O2 sensor circuit high voltage (bank 1 sensor 1)",
        "P0133" to "O2 sensor circuit slow response (bank 1 sensor 1)",
        "P0134" to "O2 sensor circuit no activity detected (bank 1 sensor 1)",
        "P0135" to "O2 sensor heater circuit malfunction (bank 1 sensor 1)",
        "P0136" to "O2 sensor circuit malfunction (bank 1 sensor 2)",
        "P0137" to "O2 sensor circuit low voltage (bank 1 sensor 2)",
        "P0138" to "O2 sensor circuit high voltage (bank 1 sensor 2)",
        "P0139" to "O2 sensor circuit slow response (bank 1 sensor 2)",
        "P0140" to "O2 sensor circuit no activity detected (bank 1 sensor 2)",
        "P0141" to "O2 sensor heater circuit malfunction (bank 1 sensor 2)",
        "P0171" to "System too lean (bank 1)",
        "P0172" to "System too rich (bank 1)",
        "P0174" to "System too lean (bank 2)",
        "P0175" to "System too rich (bank 2)",
        "P0190" to "Fuel rail pressure sensor circuit malfunction",
        "P0191" to "Fuel rail pressure sensor circuit range / performance",
        "P0192" to "Fuel rail pressure sensor circuit low input",
        "P0193" to "Fuel rail pressure sensor circuit high input",
        // Injectors
        "P0200" to "Injector circuit malfunction",
        "P0201" to "Injector circuit malfunction, cylinder 1",
        "P0202" to "Injector circuit malfunction, cylinder 2",
        "P0203" to "Injector circuit malfunction, cylinder 3",
        "P0204" to "Injector circuit malfunction, cylinder 4",
        "P0205" to "Injector circuit malfunction, cylinder 5",
        "P0206" to "Injector circuit malfunction, cylinder 6",
        "P0217" to "Engine overheat condition",
        "P0219" to "Engine overspeed condition",
        "P0220" to "Throttle position sensor B circuit malfunction",
        "P0222" to "Throttle position sensor B circuit low input",
        "P0223" to "Throttle position sensor B circuit high input",
        "P0230" to "Fuel pump primary circuit malfunction",
        "P0234" to "Turbo / supercharger overboost condition",
        "P0299" to "Turbo / supercharger underboost",
        // Ignition and misfire
        "P0300" to "Random / multiple cylinder misfire detected",
        "P0301" to "Cylinder 1 misfire detected",
        "P0302" to "Cylinder 2 misfire detected",
        "P0303" to "Cylinder 3 misfire detected",
        "P0304" to "Cylinder 4 misfire detected",
        "P0305" to "Cylinder 5 misfire detected",
        "P0306" to "Cylinder 6 misfire detected",
        "P0316" to "Misfire detected on startup (first 1000 revolutions)",
        "P0325" to "Knock sensor 1 circuit malfunction (bank 1)",
        "P0326" to "Knock sensor 1 circuit range / performance (bank 1)",
        "P0327" to "Knock sensor 1 circuit low input (bank 1)",
        "P0328" to "Knock sensor 1 circuit high input (bank 1)",
        "P0335" to "Crankshaft position sensor A circuit malfunction",
        "P0336" to "Crankshaft position sensor A circuit range / performance",
        "P0337" to "Crankshaft position sensor A circuit low input",
        "P0338" to "Crankshaft position sensor A circuit high input",
        "P0339" to "Crankshaft position sensor A circuit intermittent",
        "P0340" to "Camshaft position sensor circuit malfunction",
        "P0341" to "Camshaft position sensor circuit range / performance",
        "P0342" to "Camshaft position sensor circuit low input",
        "P0343" to "Camshaft position sensor circuit high input",
        "P0350" to "Ignition coil primary / secondary circuit malfunction",
        "P0351" to "Ignition coil A primary / secondary circuit malfunction",
        "P0352" to "Ignition coil B primary / secondary circuit malfunction",
        "P0353" to "Ignition coil C primary / secondary circuit malfunction",
        "P0354" to "Ignition coil D primary / secondary circuit malfunction",
        "P0380" to "Glow plug / heater circuit A malfunction",
        // Emission controls
        "P0400" to "Exhaust gas recirculation (EGR) flow malfunction",
        "P0401" to "Exhaust gas recirculation (EGR) flow insufficient",
        "P0402" to "Exhaust gas recirculation (EGR) flow excessive",
        "P0403" to "Exhaust gas recirculation (EGR) circuit malfunction",
        "P0404" to "Exhaust gas recirculation (EGR) circuit range / performance",
        "P0405" to "EGR sensor A circuit low",
        "P0406" to "EGR sensor A circuit high",
        "P0420" to "Catalyst system efficiency below threshold (bank 1)",
        "P0421" to "Warm up catalyst efficiency below threshold (bank 1)",
        "P0430" to "Catalyst system efficiency below threshold (bank 2)",
        "P0440" to "Evaporative emission (EVAP) system malfunction",
        "P0441" to "EVAP system incorrect purge flow",
        "P0442" to "EVAP system leak detected (small leak)",
        "P0443" to "EVAP purge control valve circuit malfunction",
        "P0446" to "EVAP vent control circuit malfunction",
        "P0451" to "EVAP pressure sensor range / performance",
        "P0455" to "EVAP system leak detected (large leak)",
        "P0456" to "EVAP system leak detected (very small leak)",
        "P0457" to "EVAP system leak detected (fuel cap loose or off)",
        "P0460" to "Fuel level sensor circuit malfunction",
        "P0480" to "Cooling fan 1 control circuit malfunction",
        "P0481" to "Cooling fan 2 control circuit malfunction",
        // Speed, idle, inputs
        "P0500" to "Vehicle speed sensor malfunction",
        "P0501" to "Vehicle speed sensor range / performance",
        "P0503" to "Vehicle speed sensor intermittent / erratic / high",
        "P0505" to "Idle control system malfunction",
        "P0506" to "Idle control system RPM lower than expected",
        "P0507" to "Idle control system RPM higher than expected",
        "P0520" to "Engine oil pressure sensor / switch circuit malfunction",
        "P0524" to "Engine oil pressure too low",
        "P0530" to "A/C refrigerant pressure sensor circuit malfunction",
        "P0560" to "System voltage malfunction",
        "P0562" to "System voltage low",
        "P0563" to "System voltage high",
        "P0571" to "Cruise control / brake switch A circuit malfunction",
        // Computer and outputs
        "P0600" to "Serial communication link malfunction",
        "P0601" to "Engine control module memory check sum error",
        "P0602" to "Control module programming error",
        "P0603" to "Control module keep alive memory (KAM) error",
        "P0604" to "Control module random access memory (RAM) error",
        "P0605" to "Control module read only memory (ROM) error",
        "P0606" to "Control module processor fault",
        "P0607" to "Control module performance",
        "P0615" to "Starter relay circuit",
        "P0620" to "Generator (alternator) control circuit malfunction",
        "P0625" to "Generator field terminal circuit low",
        "P0626" to "Generator field terminal circuit high",
        "P0650" to "Check engine light (MIL) control circuit malfunction",
        // Transmission
        "P0700" to "Transmission control system malfunction (see transmission codes)",
        "P0705" to "Transmission range sensor circuit malfunction (PRNDL input)",
        "P0706" to "Transmission range sensor circuit range / performance",
        "P0710" to "Transmission fluid temperature sensor circuit malfunction",
        "P0711" to "Transmission fluid temperature sensor circuit range / performance",
        "P0712" to "Transmission fluid temperature sensor circuit low input",
        "P0713" to "Transmission fluid temperature sensor circuit high input",
        "P0715" to "Input / turbine speed sensor circuit malfunction",
        "P0720" to "Output speed sensor circuit malfunction",
        "P0725" to "Engine speed input circuit malfunction",
        "P0730" to "Incorrect gear ratio",
        "P0731" to "Gear 1 incorrect ratio",
        "P0732" to "Gear 2 incorrect ratio",
        "P0733" to "Gear 3 incorrect ratio",
        "P0734" to "Gear 4 incorrect ratio",
        "P0735" to "Gear 5 incorrect ratio",
        "P0740" to "Torque converter clutch circuit malfunction",
        "P0741" to "Torque converter clutch circuit performance or stuck off",
        "P0743" to "Torque converter clutch circuit electrical",
        "P0745" to "Pressure control solenoid malfunction",
        "P0750" to "Shift solenoid A malfunction",
        "P0755" to "Shift solenoid B malfunction",
        "P0760" to "Shift solenoid C malfunction",
        "P0765" to "Shift solenoid D malfunction",
        "P0770" to "Shift solenoid E malfunction",
        // Network
        "U0001" to "High speed CAN communication bus",
        "U0073" to "Control module communication bus off",
        "U0100" to "Lost communication with engine control module (ECM / PCM)",
        "U0101" to "Lost communication with transmission control module (TCM)",
        "U0121" to "Lost communication with anti-lock brake system (ABS) module",
        "U0140" to "Lost communication with body control module",
        "U0155" to "Lost communication with instrument cluster",
    )
}
