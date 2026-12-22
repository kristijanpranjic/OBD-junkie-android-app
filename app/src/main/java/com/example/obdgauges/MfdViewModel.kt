package com.example.obdgauges

import android.app.Application
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothAdapter
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.sin

/**
 * Where the OBD link stands. Anything but CONNECTED shows the demo animation, so the gauges are never empty.
 * DEMO: not trying to connect (button: CONNECT). SEARCHING: trying the adapter every few seconds, demo
 * plays meanwhile (button: CONNECTING..., tap to cancel). CONNECTED: live readings (button: DISCONNECT).
 */
enum class Link { DEMO, SEARCHING, CONNECTED }

/** The adapter to connect to: Bluetooth (classic or LE) or Wi-Fi. [key] identifies it for saved settings. */
sealed class AdapterRef {
    abstract val key: String
    data class Bt(val device: BluetoothDevice, val ble: Boolean) : AdapterRef() {
        override val key: String get() = device.address
    }
    data class Wifi(val host: String, val port: Int) : AdapterRef() {
        override val key: String get() = "$host:$port"
    }
}

data class MfdState(
    val values: Map<String, Float?> = emptyMap(),
    val status: String = "DEMO",
    val link: Link = Link.DEMO,
    val fahrenheit: Boolean = false,
    /** Labels of gauges the user has switched off in Customize Gauges. */
    val hidden: Set<String> = emptySet(),
    /** The car the adapter is plugged into (null until connected). */
    val car: CarInfo? = null,
) {
    /** True while the gauges show demo values (not connected to the car). */
    val demo: Boolean get() = link != Link.CONNECTED
}

/** OBD DIAG page state. */
data class DiagState(
    val busy: Boolean = false,
    val scanned: Boolean = false,
    val codes: List<DtcEntry> = emptyList(),
    /** Check engine light on/off as the ECU reports it; null if unknown. */
    val milOn: Boolean? = null,
    val message: String? = null,
)

class MfdViewModel(app: Application) : AndroidViewModel(app) {
    private val _diag = MutableStateFlow(DiagState())
    val diag: StateFlow<DiagState> = _diag

    private val prefs = app.getSharedPreferences("mfd", Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(
        MfdState(hidden = loadHidden())
    )
    val state: StateFlow<MfdState> = _state

    private fun loadHidden(): Set<String> {
        Gauges.load(getApplication())
        var saved = prefs.getStringSet("hidden", null)?.toSet() ?: Gauges.addedLater
        // gauges this phone hasn't seen before start switched off (keeps your current choice)
        val known = prefs.getStringSet("known", null)?.toSet()
        if (known != null) saved = saved + Gauges.all.map { it.label }.filter { it !in known }
        else if (prefs.contains("hidden")) saved = saved + Gauges.addedLater
        prefs.edit().putStringSet("hidden", HashSet(saved)).putStringSet("known", HashSet(Gauges.all.map { it.label })).apply()
        // at least one gauge must stay on, and no more than MAX_GAUGES: a choice saved when the limit was 7
        // keeps its first MAX_GAUGES gauges (in screen order) and switches the rest off
        val shown = Gauges.all.filter { it.label !in saved }
        if (shown.isEmpty()) return Gauges.addedLater
        if (shown.size > MAX_GAUGES) {
            saved = saved + shown.drop(MAX_GAUGES).map { it.label }
            prefs.edit().putStringSet("hidden", HashSet(saved)).apply()
        }
        return saved
    }

    private var client: ObdClient? = null
    private var job: Job? = null          // the connection loop
    private var demoJob: Job? = null      // the demo animation, runs whenever the car isn't connected

    // Trip meter for the dashes (TRIP A on the S2000): distance driven while connected, from the speed readings.
    // Starts at 0 when the app starts; demo mode shows a fixed demo value instead.
    private var tripKm = 0.0
    private var lastTripMs = 0L

    /** Adds "TRIP" (km) to a set of readings, counting up from the speed since the previous call. */
    private fun withTrip(values: Map<String, Float?>): Map<String, Float?> {
        val now = System.currentTimeMillis()
        if (_state.value.link != Link.CONNECTED) {
            lastTripMs = 0L
            return values + ("TRIP" to 169.8f)
        }
        val kmh = values["SPEED"]
        if (kmh != null && lastTripMs != 0L) {
            val dt = (now - lastTripMs).coerceIn(0L, 5_000L)      // ignore long pauses (link stalls)
            tripKm += kmh * dt / 3_600_000.0
        }
        lastTripMs = now
        return values + ("TRIP" to tripKm.toFloat())
    }

    /** True while DIGIT. DASH is on screen: the car is asked only for the readings the dash shows. */
    @Volatile var dashActive = false

    /** True while auto-connect is on (not DEMO / DISCONNECT), and true while it's pausing between tries. */
    private var autoOn = false
    @Volatile private var waiting = false

    private val wakeReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            if (!autoOn || !waiting) return       // never interrupt a connection that's being made or used
            if (i.action == BluetoothAdapter.ACTION_STATE_CHANGED &&
                i.getIntExtra(BluetoothAdapter.EXTRA_STATE, 0) != BluetoothAdapter.STATE_ON) return
            startAuto()
        }
    }

    /**
     * Auto-connect: the adapter you last connected to is remembered. When the app starts, and whenever the
     * connection drops (ignition off, adapter unplugged), it keeps trying that adapter every few seconds,
     * so the gauges come back by themselves as soon as the adapter is powered and in range.
     * While it looks, the gauges play the demo. DISCONNECT stops the retries until the next app start or CONNECT.
     */
    init {
        if (hasRememberedAdapter()) startAuto() else startDemo()
        // Car start: the head unit wakes (screen on), Bluetooth comes on, or the adapter links up.
        // Any of these restarts the search at once instead of waiting for the next retry.
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
            addAction(android.bluetooth.BluetoothDevice.ACTION_ACL_CONNECTED)
        }
        androidx.core.content.ContextCompat.registerReceiver(getApplication(), wakeReceiver, filter,
            androidx.core.content.ContextCompat.RECEIVER_EXPORTED)
    }

    private fun hasBluetoothPermission(): Boolean {
        val perm = if (android.os.Build.VERSION.SDK_INT >= 31) android.Manifest.permission.BLUETOOTH_CONNECT
                   else android.Manifest.permission.BLUETOOTH
        return androidx.core.content.ContextCompat.checkSelfPermission(getApplication(), perm) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
    }

    /** The last adapter that connected, or null. */
    @android.annotation.SuppressLint("MissingPermission")
    private fun rememberedAdapter(): AdapterRef? {
        if (prefs.getString("auto_kind", "bt") == "wifi") {
            val host = prefs.getString("wifi_host", null) ?: return null
            return AdapterRef.Wifi(host, prefs.getInt("wifi_port", 35000))
        }
        val addr = prefs.getString("auto_addr", null) ?: return null
        val bt = getApplication<Application>().getSystemService(android.bluetooth.BluetoothManager::class.java)?.adapter ?: return null
        val device = runCatching { bt.getRemoteDevice(addr) }.getOrNull() ?: return null
        return AdapterRef.Bt(device, prefs.getBoolean("auto_ble", false))
    }

    /** True when an adapter has connected before, so CONNECT can go straight to it. */
    fun hasRememberedAdapter(): Boolean = when (rememberedAdapter()) {
        null -> false
        is AdapterRef.Wifi -> true
        is AdapterRef.Bt -> hasBluetoothPermission()
    }

    /** CONNECT with an adapter already remembered: leaves demo and connects to it. */
    fun connectRemembered() {
        if (hasRememberedAdapter()) startAuto() else startDemo()
    }

    /** Keeps (re)connecting to the remembered adapter until DISCONNECT or another CONNECT. Demo plays meanwhile. */
    private fun startAuto() {
        stop()
        autoOn = true
        runDemo()
        _state.value = _state.value.copy(link = Link.SEARCHING, status = "DEMO - LOOKING FOR ADAPTER...")
        job = viewModelScope.launch {
            var tries = 0
            while (true) {
                val ref = rememberedAdapter() ?: break
                if (ref is AdapterRef.Bt && !hasBluetoothPermission()) break
                val bt = getApplication<Application>().getSystemService(android.bluetooth.BluetoothManager::class.java)?.adapter
                if (ref is AdapterRef.Wifi || bt?.isEnabled == true) {
                    _state.value = _state.value.copy(status = if (tries == 0) "DEMO - CONNECTING..." else "DEMO - WAITING FOR ADAPTER...")
                    session(getApplication(), ref, auto = true)
                    tries++
                } else {
                    // After the head unit sleeps, its OBD Bluetooth is off until something turns it on.
                    // Turn it on here, so you don't have to open the head unit's Bluetooth app first.
                    _state.value = _state.value.copy(status = "DEMO - TURNING BLUETOOTH ON...")
                    @Suppress("DEPRECATION", "MissingPermission")
                    runCatching { bt?.enable() }
                }
                waiting = true
                try { delay(3000) } finally { waiting = false }   // try again every 3 s until the adapter answers
            }
            startDemo()
        }
    }

    /** Demo mode: no connection, no retries, the gauges animate. Also what DISCONNECT leads to. */
    fun startDemo() {
        stop()
        autoOn = false
        _state.value = _state.value.copy(link = Link.DEMO, status = "DEMO")
        runDemo()
    }

    /** Starts the demo animation if it isn't running already (the connection, if any, is left alone). */
    private fun runDemo() {
        if (demoJob?.isActive == true) return
        demoJob = viewModelScope.launch {
            var t = 0f
            while (true) {
                val s = (sin(t) + 1f) / 2f
                val m = mapOf(
                    "VOLTAGE" to (12.2f + 2.2f * s),
                    "SPEED" to (240f * s),
                    "RPM" to (900f + 5500f * s),
                    "OIL-TEMP" to 96f,
                    "W-TEMP" to 90f,
                    "ACCELERATION" to (5f + 90f * s),
                    "INT-TEMP" to 34f,
                    "COM-EVA" to (20f + 30f * s), "OXYGEN" to (-0.4f + 0.8f * s), "INT-PRESS" to (30f + 65f * s),
                    "MAF AIR" to (3f + 90f * s), "FUEL-LVL" to 62f, "TIMING" to (8f + 20f * s), "LOAD" to (15f + 75f * s),
                    "BARO" to 101f, "FUEL-TRIM" to (-3f + 6f * s), "CAT-TEMP" to 540f,
                    "ODOMETER" to 123_456f,
                )
                _state.value = _state.value.copy(values = withTrip(m))
                t += (2 * PI / 120).toFloat()
                delay(50)
            }
        }
    }

    /** CONNECT: picks this adapter, remembers it for auto-connect, and keeps it connected. */
    fun connect(context: Context, device: BluetoothDevice, ble: Boolean) {
        prefs.edit().putString("auto_kind", "bt").putString("auto_addr", device.address).putBoolean("auto_ble", ble).apply()
        startAuto()
    }

    /** CONNECT to a Wi-Fi adapter (the phone must be on the adapter's Wi-Fi), remembered like a Bluetooth one. */
    fun connectWifi(host: String, port: Int) {
        prefs.edit().putString("auto_kind", "wifi").putString("wifi_host", host).putInt("wifi_port", port).apply()
        startAuto()
    }

    /** The Wi-Fi adapter address to suggest: the last one used, else the usual 192.168.0.10:35000. */
    fun wifiAddress(): String = "${prefs.getString("wifi_host", "192.168.0.10")}:${prefs.getInt("wifi_port", 35000)}"

    /**
     * Works out which car this is, right after connecting: VIN from the car, then the name (see [Cars]).
     * Shows the offline name at once and, if that isn't the full model, looks it up online in the background.
     */
    private suspend fun identifyCar(c: ObdClient, ref: AdapterRef) {
        val ctx = getApplication<Application>()
        val vin = runCatching { c.readVin() }.getOrNull()
        val key = vin ?: "adapter:${ref.key}"
        val manual = Cars.manualName(ctx, key)
        val cached = vin?.let { Cars.cachedOnline(ctx, it) }
        val offline = vin?.let { Cars.decodeOffline(it) }
        val car = when {
            manual != null -> CarInfo(manual, vin, key, "your name")
            cached != null -> CarInfo(cached, vin, key, "from the VIN")
            offline != null -> CarInfo(offline, vin, key, "make only, looking up the model...")
            vin != null -> CarInfo(null, vin, key, "unknown make")
            else -> CarInfo(null, null, key, "this car doesn't report its VIN")
        }
        showCar(car)
        if (manual == null && cached == null && vin != null) {
            viewModelScope.launch {
                val online = Cars.decodeOnline(vin)
                if (online != null) {
                    Cars.cacheOnline(ctx, vin, online)
                    if (_state.value.car?.vin == vin && Cars.manualName(ctx, key) == null) {
                        showCar(CarInfo(online, vin, key, "from the VIN"))
                    }
                } else if (_state.value.car?.vin == vin && offline != null) {
                    showCar(CarInfo(offline, vin, key, "make only (no internet for the model)"))
                }
            }
        }
    }

    private fun showCar(car: CarInfo) {
        val s = _state.value
        _state.value = s.copy(car = car,
            // connected: the car's name (DISCONNECT already says it's connected, and the landscape status area is short)
            status = if (s.link == Link.CONNECTED) car.name?.uppercase() ?: "CONNECTED" else s.status)
    }

    /** Names the car yourself (blank = go back to the name from the VIN). Saved per car, or per adapter without a VIN. */
    fun renameCar(name: String) {
        val car = _state.value.car ?: return
        val ctx = getApplication<Application>()
        Cars.setManualName(ctx, car.key, name)
        val auto = car.vin?.let { Cars.cachedOnline(ctx, it) ?: Cars.decodeOffline(it) }
        showCar(if (name.isBlank()) car.copy(name = auto, source = "from the VIN") else car.copy(name = name.trim(), source = "your name"))
    }

    /** One connection to the adapter: runs until it drops. [auto] = quiet errors, the caller retries. */
    private suspend fun session(context: Context, ref: AdapterRef, auto: Boolean) {
        run {
            val transport = when (ref) {
                is AdapterRef.Bt -> if (ref.ble) BleTransport(context.applicationContext, ref.device) else ClassicTransport(ref.device)
                is AdapterRef.Wifi -> WifiTransport(context.applicationContext, ref.host, ref.port)
            }
            val c = ObdClient(transport)
            client = c
            try {
                c.connect()
                // live readings from here on: the demo stops and the gauges wait for the car's first answers
                demoJob?.cancel()
                demoJob = null
                _state.value = _state.value.copy(link = Link.CONNECTED, status = "CONNECTED", values = emptyMap())
                identifyCar(c, ref)
                // Fast gauges (RPM, speed, accelerator) are read every round, in one request when the
                // adapter allows it; slow ones (temperatures, voltage) one at a time, about once a second.
                // Every reading is shown as soon as it arrives.
                val values = HashMap<String, Float?>()
                var slowIndex = 0
                var lastSlow = 0L
                // odometer for the dash: every 5 s while a dash is open; after 3 unanswered tries the car
                // doesn't have it (PID A6 is only on newer cars), so stop asking until the next connection
                var lastOdo = 0L
                var odoMisses = 0
                while (true) {
                    val visible = if (dashActive) Gauges.all.filter { it.label in DASH_READINGS }
                                  else Gauges.all.filter { it.label !in _state.value.hidden }
                    if (visible.isEmpty()) { delay(200); continue }
                    val fast = visible.filter { it.label in FAST }
                    val slow = visible.filter { it.label !in FAST }
                    if (fast.isNotEmpty()) {
                        values.putAll(c.readMany(fast))
                        _state.value = _state.value.copy(values = withTrip(HashMap(values)))
                    }
                    val now = System.currentTimeMillis()
                    if (slow.isNotEmpty() && (fast.isEmpty() || now - lastSlow >= 1000L / slow.size)) {
                        val g = slow[slowIndex++ % slow.size]
                        values[g.label] = c.read(g)
                        lastSlow = now
                        _state.value = _state.value.copy(values = withTrip(HashMap(values)))
                    }
                    if (dashActive && odoMisses < 3 && now - lastOdo >= 5000L) {
                        lastOdo = now
                        val km = c.read(Gauges.odometer)
                        if (km == null) odoMisses++ else odoMisses = 0
                        values["ODOMETER"] = km
                        _state.value = _state.value.copy(values = withTrip(HashMap(values)))
                    }
                    // link went dead without an error (head unit slept, adapter slept): reconnect
                    if (System.currentTimeMillis() - c.lastAnswer > 5000)
                        throw java.io.IOException("adapter stopped answering")
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                // not connected any more (or never got there): back to demo while the caller retries
                val wasConnected = _state.value.link == Link.CONNECTED
                _state.value = _state.value.copy(link = Link.SEARCHING,
                    status = if (!auto) "DEMO - ERROR: ${e.message ?: "connection lost"}"
                             else if (wasConnected) "DEMO - ADAPTER LOST, RETRYING..." else _state.value.status)
                runDemo()
            } finally {
                c.close()
                client = null
            }
        }
    }

    /** ADD MORE: result message for the Customize page (null = nothing to show), and whether it's scanning. */
    private val _addMore = MutableStateFlow<String?>(null)
    val addMore: StateFlow<String?> = _addMore
    fun dismissAddMore() { _addMore.value = null }

    /**
     * Asks the car which standard readings it supports, then tries the make-specific readings for this car
     * (CarReadings.kt), and adds the new ones to Customize Gauges, ticked off.
     */
    fun addMoreGauges() {
        val c = client
        if (c == null) { _addMore.value = "Connect to the car first (ignition on), then tap ADD MORE."; return }
        _addMore.value = "Asking the car which readings it has..."
        viewModelScope.launch {
            val supported = runCatching { c.supportedPids() }.getOrNull()
            if (supported.isNullOrEmpty()) { _addMore.value = "The car didn't answer. Ignition on and try again."; return@launch }
            val new = Gauges.addSupported(getApplication(), supported).toMutableList()
            // make-specific readings: each one is kept only if this car answers it with a believable value
            val make = Cars.makeOf(_state.value.car?.vin)
            val tryThese = CarReadings.forMake(make).filter { r -> Gauges.all.none { it.label == r.label } }
            val found = ArrayList<GaugeDef>()
            for ((i, r) in tryThese.withIndex()) {
                _addMore.value = "Looking for ${make ?: "make"}-specific readings (${i + 1} of ${tryThese.size})..."
                runCatching { c.probe(r) }.getOrNull()?.let { found += r.gauge(it) }
            }
            Gauges.addCarReadings(getApplication(), found)
            new += found
            if (new.isNotEmpty()) {
                val hidden = _state.value.hidden + new.map { it.label }
                _state.value = _state.value.copy(hidden = hidden)
                prefs.edit().putStringSet("hidden", HashSet(hidden))
                    .putStringSet("known", HashSet(Gauges.all.map { it.label })).apply()
            }
            val known = Gauges.all.count { it.pid in supported } + Gauges.all.count { it.ext != null }
            _addMore.value = if (new.isEmpty()) "Your car reports $known readings this app knows. They're all in the list already."
                else "Added ${new.size} new reading${if (new.size == 1) "" else "s"}: ${new.joinToString(", ") { it.label }}. Tick them on below."
        }
    }

    /** Reads stored, pending and permanent trouble codes. In DEMO mode shows example codes. */
    fun scanCodes() {
        if (_diag.value.busy) return
        val c = client
        if (c == null) {
            if (_state.value.demo) {
                _diag.value = DiagState(busy = true, message = "Scanning (demo)...")
                viewModelScope.launch {
                    delay(1200)
                    _diag.value = DiagState(
                        scanned = true, milOn = true,
                        codes = listOf(DtcEntry("P0420", DtcKind.STORED), DtcEntry("P0171", DtcKind.STORED),
                            DtcEntry("P0301", DtcKind.PENDING)),
                        message = "DEMO: example codes, not from your car",
                    )
                }
            } else {
                _diag.value = DiagState(message = "Not connected. Go BACK and tap CONNECT first.")
            }
            return
        }
        _diag.value = _diag.value.copy(busy = true, message = "Scanning...")
        viewModelScope.launch {
            try {
                val mil = c.milStatus()
                val found = mutableListOf<DtcEntry>()
                var answered = false
                for ((mode, kind) in listOf("03" to DtcKind.STORED, "07" to DtcKind.PENDING, "0A" to DtcKind.PERMANENT)) {
                    val list = c.readDtcs(mode) ?: continue
                    answered = true
                    list.forEach { code -> if (found.none { it.code == code }) found += DtcEntry(code, kind) }
                }
                _diag.value = DiagState(
                    scanned = true, milOn = mil?.first, codes = found,
                    message = when {
                        !answered -> "The car did not answer the code request. Ignition on and try again."
                        found.isEmpty() -> "No trouble codes found"
                        else -> "${found.size} code${if (found.size == 1) "" else "s"} found. Tap a code to look it up."
                    },
                )
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                _diag.value = DiagState(message = "Scan failed: ${e.message ?: "adapter not responding"}")
            }
        }
    }

    /** Mode 04: clears the codes and turns the check engine light off (engine off, ignition on). */
    fun clearCodes() {
        if (_diag.value.busy) return
        val c = client
        if (c == null) {
            _diag.value = if (_state.value.demo) DiagState(scanned = true, milOn = false, message = "DEMO: codes cleared")
            else DiagState(message = "Not connected. Go BACK and tap CONNECT first.")
            return
        }
        _diag.value = _diag.value.copy(busy = true, message = "Clearing codes...")
        viewModelScope.launch {
            val ok = runCatching { c.clearDtcs() }.getOrDefault(false)
            if (ok) { _diag.value = DiagState(message = "Codes cleared. Scanning again..."); scanCodes() }
            else _diag.value = _diag.value.copy(busy = false, message = "The car refused to clear codes. Turn the engine off, ignition on, and retry.")
        }
    }

    /** DISCONNECT (or cancelling CONNECTING...): drops the link, stops retrying and goes back to demo. */
    fun disconnect() = startDemo()

    /** Shows or hides one gauge on the main screen and remembers the choice. */
    fun setGaugeVisible(label: String, visible: Boolean) {
        val hidden = if (visible) _state.value.hidden - label else _state.value.hidden + label
        _state.value = _state.value.copy(hidden = hidden)
        prefs.edit().putStringSet("hidden", HashSet(hidden)).apply()
    }

    fun toggleUnits() {
        _state.value = _state.value.copy(fahrenheit = !_state.value.fahrenheit)
    }

    /** Stops the connection loop and closes the link. The demo animation is handled by its callers. */
    private fun stop() {
        job?.cancel()
        job = null
        client?.close()
        client = null
    }

    private companion object {
        /** Gauges that change quickly and are read every round. */
        val FAST = setOf("RPM", "SPEED", "ACCELERATION", "INT-PRESS", "MAF AIR", "OXYGEN")
    }

    override fun onCleared() {
        runCatching { getApplication<Application>().unregisterReceiver(wakeReceiver) }
        stop()
        demoJob?.cancel()
    }
}
