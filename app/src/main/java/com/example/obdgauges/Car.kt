package com.example.obdgauges

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Which car the adapter is plugged into.
 * [name] is the best name found ("Honda S2000", "Mazda 6", "BMW 4 Series"), null if unknown.
 * [vin] is the car's VIN, null when the car doesn't report it (common before about 2005).
 * [key] identifies the car for saved names: the VIN, or the adapter when there's no VIN.
 * [source] says where the name came from, for the OBD DIAG page.
 */
data class CarInfo(val name: String?, val vin: String?, val key: String, val source: String)

/**
 * Car recognition from the VIN (OBD mode 09, PID 02):
 *  1. a name you gave the car always wins;
 *  2. a name found online before (saved, so it works offline afterwards);
 *  3. offline: the make from the first three VIN characters (world manufacturer code), and the model for a
 *     few well-known VIN patterns;
 *  4. online: NHTSA's free VIN decoder (vpic.nhtsa.dot.gov) for the exact model. It knows every car sold in
 *     the US; cars built only for Europe or Japan may come back with just the make.
 */
object Cars {
    private const val PREFS = "obd_cars"

    /** Turns the adapter's reply to "0902" into a 17-character VIN, or null. Handles CAN and older formats. */
    fun parseVin(reply: String): String? {
        val sb = StringBuilder()
        for (raw in reply.uppercase().split('\r', '\n')) {
            var line = raw.replace(" ", "").trim()
            if (line.isEmpty()) continue
            if (line.length > 2 && line[1] == ':') line = line.substring(2)          // CAN frame number "0:"
            else if (line.length > 3 && line[2] == ':') line = line.substring(3)
            if (line.any { it !in "0123456789ABCDEF" }) continue                     // SEARCHING..., NO DATA
            if (line.length <= 3 && !line.startsWith("49")) continue                  // CAN byte count "014"
            val i = line.indexOf("4902")
            if (i >= 0) line = line.substring(i + 6)                                  // skip 49 02 and its count byte
            for (k in 0 until line.length / 2) {
                val b = line.substring(k * 2, k * 2 + 2).toIntOrNull(16) ?: continue
                val c = b.toChar()
                if (c in 'A'..'Z' || c in '0'..'9') sb.append(c)
            }
        }
        val v = sb.toString().filter { it in VIN_CHARS }
        return if (v.length >= 17) v.takeLast(17) else null
    }

    private const val VIN_CHARS = "ABCDEFGHJKLMNPRSTUVWXYZ0123456789"

    /** The make from the VIN's first characters ("Mazda"), or null if this app doesn't know it. */
    fun makeOf(vin: String?): String? = vin?.let { WMI[it.take(3)] ?: WMI2[it.take(2)] }

    /** Best name without the internet: "Honda S2000", "Mazda 6", "BMW", or null if the make is unknown. */
    fun decodeOffline(vin: String): String? {
        val make = WMI[vin.take(3)] ?: WMI2[vin.take(2)] ?: return null
        val model = MODELS.entries.firstOrNull { vin.startsWith(it.key) }?.value
        return listOfNotNull(make, model).joinToString(" ")
    }

    /** Online lookup (NHTSA vPIC): "Honda S2000", "BMW 4 Series", "Mazda 6"; null if it can't tell. */
    suspend fun decodeOnline(vin: String): String? = withContext(Dispatchers.IO) {
        runCatching {
            val url = URL("https://vpic.nhtsa.dot.gov/api/vehicles/DecodeVinValues/$vin?format=json")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                connectTimeout = 6000; readTimeout = 8000
            }
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            conn.disconnect()
            val r = JSONObject(body).getJSONArray("Results").getJSONObject(0)
            val make = r.optString("Make").trim()
            val model = r.optString("Model").trim()
            if (make.isEmpty()) return@runCatching null
            nameOf(make, model)
        }.getOrNull()
    }

    /** "HONDA" + "S2000" -> "Honda S2000"; "MAZDA" + "Mazda6" -> "Mazda 6"; "BMW" + "4-Series" -> "BMW 4 Series". */
    fun nameOf(make: String, model: String): String {
        val m = MAKE_NAMES[make.uppercase()] ?: make.lowercase().split(' ', '-').joinToString(" ") { w ->
            w.replaceFirstChar { it.uppercase() }
        }
        var mod = model.replace("-Series", " Series").trim()
        if (mod.uppercase().startsWith(m.uppercase())) mod = mod.substring(m.length).trim()       // "Mazda6" -> "6"
        return if (mod.isEmpty()) m else "$m $mod"
    }

    fun manualName(ctx: Context, key: String): String? = prefs(ctx).getString("manual_$key", null)
    fun setManualName(ctx: Context, key: String, name: String?) {
        prefs(ctx).edit().apply { if (name.isNullOrBlank()) remove("manual_$key") else putString("manual_$key", name.trim()) }.apply()
    }
    fun cachedOnline(ctx: Context, vin: String): String? = prefs(ctx).getString("online_$vin", null)
    fun cacheOnline(ctx: Context, vin: String, name: String) = prefs(ctx).edit().putString("online_$vin", name).apply()

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Makes written the way the brand writes them. */
    private val MAKE_NAMES = mapOf(
        "BMW" to "BMW", "MINI" to "MINI", "GMC" to "GMC", "KIA" to "Kia", "MERCEDES-BENZ" to "Mercedes-Benz",
        "LAND ROVER" to "Land Rover", "ALFA ROMEO" to "Alfa Romeo", "ASTON MARTIN" to "Aston Martin",
        "ROLLS-ROYCE" to "Rolls-Royce", "SEAT" to "SEAT", "SKODA" to "Škoda", "CITROEN" to "Citroën", "DS" to "DS",
        "MG" to "MG", "SMART" to "smart", "RAM" to "Ram",
    )

    /** World manufacturer identifiers (first three VIN characters) -> make. The common ones worldwide. */
    private val WMI = mapOf(
        // Japan
        "JHM" to "Honda", "JHL" to "Honda", "JHG" to "Honda", "JH2" to "Honda", "JH4" to "Acura",
        "JM1" to "Mazda", "JM3" to "Mazda", "JM7" to "Mazda", "JMZ" to "Mazda",
        "JT2" to "Toyota", "JT3" to "Toyota", "JT4" to "Toyota", "JTD" to "Toyota", "JTE" to "Toyota", "JTN" to "Toyota",
        "JTM" to "Toyota", "JTF" to "Toyota", "JTK" to "Toyota", "JTH" to "Lexus", "JTJ" to "Lexus",
        "JN1" to "Nissan", "JN6" to "Nissan", "JN8" to "Nissan", "JNK" to "Infiniti", "JNR" to "Infiniti",
        "JF1" to "Subaru", "JF2" to "Subaru", "JS2" to "Suzuki", "JS3" to "Suzuki", "JSA" to "Suzuki", "JSM" to "Suzuki",
        "JA3" to "Mitsubishi", "JA4" to "Mitsubishi", "JMB" to "Mitsubishi", "JMY" to "Mitsubishi", "JA7" to "Mitsubishi",
        "JAA" to "Isuzu", "JDA" to "Daihatsu",
        // Korea
        "KMH" to "Hyundai", "KM8" to "Hyundai", "KMF" to "Hyundai", "KNA" to "Kia", "KND" to "Kia", "KNE" to "Kia",
        "KNM" to "Renault", "KL1" to "Chevrolet", "KLA" to "Chevrolet", "KPT" to "SsangYong", "KMT" to "Genesis",
        // Germany
        "WBA" to "BMW", "WBS" to "BMW", "WBX" to "BMW", "WBY" to "BMW", "WB1" to "BMW", "WB3" to "BMW",
        "WMW" to "MINI", "WDB" to "Mercedes-Benz", "WDC" to "Mercedes-Benz", "WDD" to "Mercedes-Benz",
        "WDF" to "Mercedes-Benz", "W1K" to "Mercedes-Benz", "W1N" to "Mercedes-Benz", "W1V" to "Mercedes-Benz",
        "WVW" to "Volkswagen", "WVG" to "Volkswagen", "WV1" to "Volkswagen", "WV2" to "Volkswagen",
        "WAU" to "Audi", "WA1" to "Audi", "WUA" to "Audi", "WP0" to "Porsche", "WP1" to "Porsche",
        "W0L" to "Opel", "W0V" to "Opel", "WF0" to "Ford", "WME" to "smart",
        // rest of Europe
        "VF1" to "Renault", "VF3" to "Peugeot", "VF7" to "Citroën", "VR3" to "Peugeot", "VR7" to "Citroën",
        "VF8" to "Matra", "VSS" to "SEAT", "VS6" to "Ford", "VSK" to "Nissan", "VWV" to "Volkswagen",
        "TMB" to "Škoda", "TMA" to "Hyundai", "TRU" to "Audi", "U5Y" to "Kia", "UU1" to "Dacia",
        "ZFA" to "Fiat", "ZAR" to "Alfa Romeo", "ZFF" to "Ferrari", "ZHW" to "Lamborghini", "ZAM" to "Maserati",
        "ZLA" to "Lancia", "ZCF" to "Iveco", "YV1" to "Volvo", "YV4" to "Volvo", "YS3" to "Saab",
        "SAJ" to "Jaguar", "SAL" to "Land Rover", "SAR" to "Rover", "SCC" to "Lotus", "SCF" to "Aston Martin",
        "SCB" to "Bentley", "SCA" to "Rolls-Royce", "SB1" to "Toyota", "SJN" to "Nissan", "SHH" to "Honda",
        "SHS" to "Honda", "SFD" to "Alexander Dennis", "NMT" to "Toyota", "VNK" to "Toyota", "XTA" to "Lada",
        // North America
        "1HG" to "Honda", "2HG" to "Honda", "5FN" to "Honda", "5J6" to "Honda", "19X" to "Honda", "19U" to "Acura",
        "1YV" to "Mazda", "4F2" to "Mazda", "4F4" to "Mazda", "3MZ" to "Mazda", "3MV" to "Mazda",
        "4T1" to "Toyota", "4T3" to "Toyota", "5TD" to "Toyota", "5TF" to "Toyota", "2T1" to "Toyota", "2T3" to "Toyota",
        "1N4" to "Nissan", "1N6" to "Nissan", "5N1" to "Nissan", "3N1" to "Nissan", "4S3" to "Subaru", "4S4" to "Subaru",
        "5UX" to "BMW", "5YM" to "BMW", "4US" to "BMW", "3VW" to "Volkswagen", "1VW" to "Volkswagen",
        "1FA" to "Ford", "1FT" to "Ford", "1FM" to "Ford", "1FD" to "Ford", "2FM" to "Ford", "3FA" to "Ford",
        "1G1" to "Chevrolet", "1GC" to "Chevrolet", "2G1" to "Chevrolet", "1GT" to "GMC", "1GK" to "GMC",
        "1G6" to "Cadillac", "1GY" to "Cadillac", "1C3" to "Chrysler", "2C3" to "Chrysler", "1C4" to "Jeep",
        "1J4" to "Jeep", "1J8" to "Jeep", "1B3" to "Dodge", "1D7" to "Dodge", "2B3" to "Dodge", "1C6" to "Ram",
        "5YJ" to "Tesla", "7SA" to "Tesla", "5NP" to "Hyundai", "5XY" to "Kia", "5XX" to "Kia", "58A" to "Lexus",
        "4JG" to "Mercedes-Benz", "55S" to "Mercedes-Benz",
    )

    /** First two characters, when the three-character code isn't in the table. */
    private val WMI2 = mapOf(
        "JH" to "Honda", "JM" to "Mazda", "JT" to "Toyota", "JN" to "Nissan", "JF" to "Subaru", "JS" to "Suzuki",
        "JA" to "Mitsubishi", "KM" to "Hyundai", "KN" to "Kia", "WB" to "BMW", "WD" to "Mercedes-Benz",
        "WV" to "Volkswagen", "WA" to "Audi", "WP" to "Porsche", "YV" to "Volvo", "ZF" to "Fiat", "TM" to "Škoda",
    )

    /** A few models that a VIN shows without a database (start of the VIN -> model). */
    private val MODELS = mapOf(
        "JHMAP1" to "S2000", "JHMAP2" to "S2000",
        // Mazda 6: GG/GY (2002-2008), GH (2008-2013), GJ/GL (2012 on); US-built 2003-2008 starts 1YVHP / 1YVFP
        "JMZGG" to "6", "JMZGY" to "6", "JM1GG" to "6", "JM1GY" to "6", "1YVHP" to "6", "1YVFP" to "6",
        "JMZGH" to "6", "JM1GH" to "6", "1YVHZ" to "6", "JMZGJ" to "6", "JMZGL" to "6", "JM1GJ" to "6", "JM1GL" to "6",
    )
}
