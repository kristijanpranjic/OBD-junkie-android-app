package com.example.obdgauges

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay

private enum class GaugePage { GAUGES, CUSTOMIZE, DIAG, DASH }

private data class Pick(val device: BluetoothDevice, val ble: Boolean)

private fun neededPermissions(): Array<String> =
    if (Build.VERSION.SDK_INT >= 31)
        arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
    else
        arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)

private fun Context.hasPermissions() = neededPermissions().all {
    ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED
}

/**
 * The whole gauge app (MFD rows, buttons and the adapter picker) as one composable,
 * shown full screen by MainActivity.
 * Customize Gauges and OBD DIAG open as pages inside the same area, and BACK returns to the gauges.
 */
@SuppressLint("MissingPermission")
@Composable
fun GaugeApp(vm: MfdViewModel) {
    val context = LocalContext.current
    val state by vm.state.collectAsStateWithLifecycle()
    val addMoreMsg by vm.addMore.collectAsStateWithLifecycle()
    var showPicker by remember { mutableStateOf(false) }
    var showSchemes by remember { mutableStateOf(false) }
    var showWifi by remember { mutableStateOf(false) }
    var paired by remember { mutableStateOf(listOf<Pick>()) }
    var found by remember { mutableStateOf(listOf<Pick>()) }
    var scanning by remember { mutableStateOf(false) }

    val adapter: BluetoothAdapter? = remember {
        context.getSystemService(BluetoothManager::class.java)?.adapter
    }

    val scanCallback = remember {
        object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val d = result.device
                if (d.name != null && found.none { it.device.address == d.address }) {
                    found = found + Pick(d, true)
                }
            }
        }
    }

    fun stopScan() {
        if (scanning) {
            try { adapter?.bluetoothLeScanner?.stopScan(scanCallback) } catch (_: Exception) {}
            scanning = false
        }
    }

    fun startScan() {
        val scanner = adapter?.bluetoothLeScanner ?: return
        found = emptyList()
        scanning = true
        try { scanner.startScan(scanCallback) } catch (_: Exception) { scanning = false }
    }

    fun openPicker() {
        paired = adapter?.bondedDevices?.map {
            Pick(it, ble = it.type == BluetoothDevice.DEVICE_TYPE_LE)
        } ?: emptyList()
        showPicker = true
    }

    val permLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { result -> if (result.values.all { it }) openPicker() }

    fun onMenu() {
        if (context.hasPermissions()) openPicker() else permLauncher.launch(neededPermissions())
    }

    LaunchedEffect(scanning) {
        if (scanning) {
            delay(15_000)
            stopScan()
        }
    }

    var page by rememberSaveable { mutableStateOf(GaugePage.GAUGES) }
    // while the dash is open, read only what it shows, so its needles update faster
    LaunchedEffect(page) { vm.dashActive = page == GaugePage.DASH }
    BackHandler(enabled = page != GaugePage.GAUGES) { page = GaugePage.GAUGES }

    when (page) {
        GaugePage.GAUGES -> MfdScreen(
            state = state,
            onLink = {
                when (state.link) {
                    // CONNECT: straight to the adapter used last time; the first time, pick one
                    Link.DEMO -> if (vm.hasRememberedAdapter()) vm.connectRemembered() else onMenu()
                    // CONNECTING... (tap cancels) and DISCONNECT: drop the link, back to demo
                    Link.SEARCHING, Link.CONNECTED -> vm.disconnect()
                }
            },
            onChooseAdapter = { onMenu() },
            onCustomize = { page = GaugePage.CUSTOMIZE },
            onDigitDash = { page = GaugePage.DASH },
            onDiag = { page = GaugePage.DIAG },
            onRenameCar = vm::renameCar,
            onMode = { vm.toggleUnits() },
            onScheme = { showSchemes = true },
        )
        GaugePage.CUSTOMIZE -> CustomizeScreen(
            hidden = state.hidden,
            onToggle = { label, visible -> vm.setGaugeVisible(label, visible) },
            onBack = { page = GaugePage.GAUGES },
            onAddMore = { vm.addMoreGauges() },
            addMoreMessage = addMoreMsg,
            onDismissAddMore = { vm.dismissAddMore() },
        )
        GaugePage.DIAG -> DiagScreen(vm, onBack = { page = GaugePage.GAUGES })
        GaugePage.DASH -> DigitDashScreen(state, onBack = { page = GaugePage.GAUGES })
    }

    if (showPicker) {
        Dialog(onDismissRequest = { stopScan(); showPicker = false }) {
            Column(Modifier.background(Bg).padding(16.dp)) {
                Text("Pick your OBD-II adapter", color = Ink, fontSize = 16.sp)
                Spacer(Modifier.height(8.dp))
                Text(
                    if (scanning) "Scanning for BLE adapters..." else "Scan for BLE adapter (vLinker, Vgate iCar)",
                    color = Red,
                    fontSize = 14.sp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { if (scanning) stopScan() else startScan() }
                        .padding(vertical = 10.dp),
                )
                // Wi-Fi adapters: no pairing, the phone joins the adapter's own Wi-Fi network
                Text(
                    "Wi-Fi adapter (Vgate iCar Wi-Fi, ELM327 Wi-Fi)",
                    color = Red,
                    fontSize = 14.sp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { stopScan(); showPicker = false; showWifi = true }
                        .padding(vertical = 10.dp),
                )
                if (paired.isEmpty() && found.isEmpty()) {
                    Text(
                        "Nothing yet. For a BLE adapter like the vLinker BT4.0 or Vgate iCar Pro BLE, turn the ignition on, don't pair it in Android settings, and tap Scan. Classic adapters (iCar 2, ELM327, OBDLink MX+) must be paired first (PIN 1234 or 0000).",
                        color = Color.LightGray, fontSize = 13.sp,
                    )
                }
                LazyColumn {
                    items(found + paired) { p ->
                        Text(
                            "${if (p.ble) "BLE  " else "BT   "}${p.device.name ?: "Unknown"}  ${p.device.address}",
                            color = Ink,
                            fontSize = 14.sp,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    stopScan()
                                    showPicker = false
                                    vm.connect(context, p.device, p.ble)
                                }
                                .padding(vertical = 12.dp),
                        )
                    }
                }
            }
        }
    }

    if (showWifi) {
        var addr by remember { mutableStateOf(vm.wifiAddress()) }
        val parsed = addr.trim().split(':').let { parts ->
            val host = parts.getOrNull(0)?.trim().orEmpty()
            val port = parts.getOrNull(1)?.trim()?.toIntOrNull() ?: 35000
            if (host.isNotEmpty()) host to port else null
        }
        Dialog(onDismissRequest = { showWifi = false }) {
            Column(Modifier.background(Bg).padding(16.dp)) {
                Text("Wi-Fi OBD-II adapter", color = Ink, fontSize = 16.sp)
                Spacer(Modifier.height(8.dp))
                Text(
                    "1. Ignition on, then join the adapter's Wi-Fi in Android settings (often called WiFi_OBDII, " +
                        "V-LINK or iCar). If Android warns there's no internet, choose to stay connected.\n" +
                        "2. Check the address below (most adapters use 192.168.0.10:35000) and tap CONNECT.",
                    color = Color.LightGray, fontSize = 13.sp,
                )
                Spacer(Modifier.height(12.dp))
                androidx.compose.foundation.text.BasicTextField(
                    value = addr,
                    onValueChange = { addr = it },
                    singleLine = true,
                    textStyle = androidx.compose.ui.text.TextStyle(color = Ink, fontSize = 18.sp),
                    cursorBrush = androidx.compose.ui.graphics.SolidColor(Red),
                    modifier = Modifier.fillMaxWidth().border(1.dp, Line).padding(10.dp),
                )
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MfdButton("CONNECT", {
                        parsed?.let { (h, p) -> showWifi = false; vm.connectWifi(h, p) }
                    })
                    MfdButton("CANCEL", { showWifi = false })
                }
            }
        }
    }

    if (showSchemes) {
        Dialog(onDismissRequest = { showSchemes = false }) {
            Column(Modifier.background(Bg).border(1.dp, Line).padding(16.dp)) {
                Text("COLOR SCHEME", color = Ink, fontSize = 16.sp)
                Spacer(Modifier.height(8.dp))
                for (sc in ThemeScheme.entries) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable { Schemes.select(context, sc); showSchemes = false }
                            .padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.size(28.dp, 18.dp).background(sc.bg).border(1.dp, sc.line)) {
                            Box(Modifier.align(Alignment.Center).size(16.dp, 6.dp).background(sc.accent))
                        }
                        Spacer(Modifier.width(12.dp))
                        Text(sc.label, color = if (sc == Schemes.current) Red else Ink, fontSize = 14.sp)
                    }
                }
            }
        }
    }
}
