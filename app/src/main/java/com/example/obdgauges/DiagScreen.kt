package com.example.obdgauges

import android.content.Intent
import android.net.Uri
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/**
 * "OBD DIAGNOSTIC": scans the car's trouble codes (stored, pending, permanent), shows what each
 * means, and can clear them. Same look and size as the gauge page. Tap a code to look it up online.
 */
@Composable
fun DiagScreen(vm: MfdViewModel, onBack: () -> Unit) {
    val font = rememberMfdFont()
    val ctx = LocalContext.current
    val diag by vm.diag.collectAsStateWithLifecycle()
    val state by vm.state.collectAsStateWithLifecycle()
    var confirmClear by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }

    BoxWithConstraints(Modifier.fillMaxSize().background(Bg)) {
        val portrait = isPortrait
        val mil = diag.milOn
        val messageText = diag.message ?: "Ignition on, then tap SCAN CODES"
        val scanLabel = if (diag.busy) "SCANNING..." else "SCAN CODES"
        val onScan: () -> Unit = { vm.scanCodes() }
        val onClear: () -> Unit = { if (!diag.busy) confirmClear = true }
        val lookUp: (DtcEntry) -> Unit = { dtc ->
            // search with the car's name when it's known, so the results fit this car
            val q = Uri.encode(listOfNotNull(dtc.code, state.car?.name, dtc.meaning).joinToString(" "))
            runCatching {
                ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search?q=$q"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }

        if (portrait) {
            // Upright phone: title and BACK, a check engine banner with the code count, the codes filling the middle,
            // then the message and the two big buttons at the bottom where the thumb reaches.
            Column(Modifier.fillMaxSize().padding(horizontal = 10.dp, vertical = 8.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("OBD DIAGNOSTIC", color = Ink, fontSize = 20.sp, fontStyle = FontStyle.Italic,
                        fontWeight = FontWeight.Bold, fontFamily = font, maxLines = 1, modifier = Modifier.weight(1f))
                    MfdButton("BACK", onBack)
                }
                Spacer(Modifier.height(8.dp))
                CarLine(state.car, font) { renaming = true }
                Spacer(Modifier.height(8.dp))
                MilBanner(mil, diag, font)
                Spacer(Modifier.height(8.dp))
                CodeList(diag, font, portrait = true, onOpen = lookUp, modifier = Modifier.weight(1f).fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                Text(messageText, color = Red, fontSize = 13.sp, fontFamily = font, maxLines = 2,
                    overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp))
                ButtonGrid(listOf(listOf(scanLabel to onScan, "CLEAR CODES" to onClear)))
            }
        } else {
            Column(Modifier.fillMaxSize().padding(horizontal = 14.dp, vertical = 8.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("OBD DIAGNOSTIC", color = Ink, fontSize = 20.sp, fontStyle = FontStyle.Italic,
                        fontWeight = FontWeight.Bold, fontFamily = font, maxLines = 1, modifier = Modifier.weight(1f))
                    Text(
                        when (mil) { true -> "CHECK ENGINE: ON"; false -> "CHECK ENGINE: OFF"; null -> "CHECK ENGINE: --" },
                        color = if (mil == true) Red else Schemes.current.muted,
                        fontSize = 13.sp, fontWeight = FontWeight.Bold, fontFamily = font, maxLines = 1,
                        modifier = Modifier.padding(end = 12.dp),
                    )
                    MfdButton("BACK", onBack)
                }
                Spacer(Modifier.height(6.dp))
                CarLine(state.car, font) { renaming = true }
                Spacer(Modifier.height(6.dp))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MfdButton(scanLabel, onScan)
                    MfdButton("CLEAR CODES", onClear)
                    Text(messageText, color = Red, fontSize = 12.sp, fontFamily = font,
                        maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.End, modifier = Modifier.weight(1f))
                }
                Spacer(Modifier.height(8.dp))
                CodeList(diag, font, portrait = false, onOpen = lookUp, modifier = Modifier.weight(1f).fillMaxWidth())
            }
        }
    }

    if (renaming) {
        var text by remember { mutableStateOf(state.car?.name.orEmpty()) }
        Dialog(onDismissRequest = { renaming = false }) {
            Column(Modifier.background(Bg).border(1.dp, Line).padding(16.dp)) {
                Text("Name this car", color = Ink, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(6.dp))
                Text(
                    if (state.car?.vin != null) "Saved for this car (by its VIN). Leave it empty to use the name from the VIN."
                    else "This car doesn't report its VIN, so the name is saved for this adapter.",
                    color = Schemes.current.muted, fontSize = 12.sp,
                )
                Spacer(Modifier.height(10.dp))
                androidx.compose.foundation.text.BasicTextField(
                    value = text, onValueChange = { text = it }, singleLine = true,
                    textStyle = androidx.compose.ui.text.TextStyle(color = Ink, fontSize = 18.sp),
                    cursorBrush = androidx.compose.ui.graphics.SolidColor(Red),
                    modifier = Modifier.fillMaxWidth().border(1.dp, Line).padding(10.dp),
                )
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MfdButton("SAVE", { vm.renameCar(text); renaming = false })
                    MfdButton("CANCEL", { renaming = false })
                }
            }
        }
    }

    if (confirmClear) {
        Dialog(onDismissRequest = { confirmClear = false }) {
            Column(Modifier.background(Bg).padding(16.dp)) {
                Text("Clear all trouble codes?", color = Ink, fontSize = 16.sp)
                Spacer(Modifier.height(8.dp))
                Text(
                    "This turns off the check engine light and resets the emission readiness monitors. " +
                        "Clear only after the fault is fixed. Engine off, ignition on.",
                    color = Color.LightGray, fontSize = 13.sp,
                )
                Row(Modifier.fillMaxWidth().padding(top = 16.dp), horizontalArrangement = Arrangement.End) {
                    Text("CANCEL", color = Ink, fontSize = 14.sp,
                        modifier = Modifier.clickable { confirmClear = false }.padding(12.dp))
                    Text("CLEAR", color = Red, fontSize = 14.sp,
                        modifier = Modifier.clickable { confirmClear = false; vm.clearCodes() }.padding(12.dp))
                }
            }
        }
    }
}

/** STORED / PENDING / PERMANENT tag next to a trouble code. */
@Composable
private fun DtcKindBadge(dtc: DtcEntry) {
    val c = if (dtc.kind == DtcKind.STORED) Red else Schemes.current.muted
    Box(
        Modifier.width(84.dp).border(1.dp, c).padding(vertical = 3.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(dtc.kind.label, color = c, fontSize = 10.sp, fontWeight = FontWeight.Bold)
    }
}

/**
 * Portrait: full-width check engine banner. The light's state in large type (accent color when it's on, outlined
 * in the accent too), and how many codes of each kind the last scan found.
 */
@Composable
private fun MilBanner(mil: Boolean?, diag: DiagState, font: FontFamily) {
    val on = mil == true
    val c = if (on) Red else Schemes.current.muted
    Row(
        Modifier.fillMaxWidth().border(2.dp, if (on) Red else Line).padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text("CHECK ENGINE", color = Schemes.current.muted, fontSize = 11.sp, fontWeight = FontWeight.Bold, fontFamily = font)
            Text(when (mil) { true -> "ON"; false -> "OFF"; null -> "--" }, color = c, fontSize = 26.sp,
                fontStyle = FontStyle.Italic, fontWeight = FontWeight.Bold, fontFamily = font)
        }
        if (diag.scanned) {
            Column(horizontalAlignment = Alignment.End) {
                for (kind in DtcKind.entries) {
                    val n = diag.codes.count { it.kind == kind }
                    Text("$n ${kind.label}", color = if (n > 0 && kind == DtcKind.STORED) Red else if (n > 0) Ink else Schemes.current.muted,
                        fontSize = 12.sp, fontWeight = FontWeight.Bold, fontFamily = font)
                }
            }
        }
    }
}

/** The trouble codes, or a note when there are none. Portrait cards put the full meaning under the code. */
@Composable
private fun CodeList(diag: DiagState, font: FontFamily, portrait: Boolean, onOpen: (DtcEntry) -> Unit, modifier: Modifier) {
    Box(modifier.border(2.dp, Line)) {
        if (diag.codes.isEmpty()) {
            Text(
                when {
                    diag.busy -> "Reading codes from the car..."
                    diag.scanned -> "NO TROUBLE CODES"
                    else -> "No scan yet"
                },
                color = if (diag.scanned && !diag.busy) Ink else Schemes.current.muted,
                fontSize = 18.sp, fontStyle = FontStyle.Italic, fontWeight = FontWeight.Bold, fontFamily = font,
                modifier = Modifier.align(Alignment.Center),
            )
        } else {
            LazyColumn(Modifier.fillMaxSize().padding(4.dp), verticalArrangement = Arrangement.spacedBy(if (portrait) 4.dp else 3.dp)) {
                items(diag.codes) { dtc ->
                    if (portrait) {
                        Column(
                            Modifier.fillMaxWidth().border(1.dp, Line).clickable { onOpen(dtc) }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                        ) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text(dtc.code, color = Ink, fontSize = 26.sp, fontStyle = FontStyle.Italic,
                                    fontWeight = FontWeight.Bold, fontFamily = font, modifier = Modifier.weight(1f))
                                DtcKindBadge(dtc)
                            }
                            Text(dtc.meaning, color = Ink, fontSize = 15.sp, fontFamily = font, maxLines = 4,
                                overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp))
                            Text("TAP TO LOOK UP  ›", color = Schemes.current.muted, fontSize = 11.sp,
                                fontWeight = FontWeight.Bold, fontFamily = font, modifier = Modifier.padding(top = 6.dp))
                        }
                    } else {
                        Row(
                            Modifier.fillMaxWidth().height(46.dp).border(1.dp, Line)
                                .clickable { onOpen(dtc) }
                                .padding(horizontal = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(dtc.code, color = Ink, fontSize = 22.sp, fontStyle = FontStyle.Italic,
                                fontWeight = FontWeight.Bold, fontFamily = font, modifier = Modifier.width(92.dp))
                            DtcKindBadge(dtc)
                            Text(dtc.meaning, color = Ink, fontSize = 14.sp, fontFamily = font, maxLines = 2,
                                overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(start = 12.dp))
                            Text("›", color = Schemes.current.muted, fontSize = 22.sp)
                        }
                    }
                }
            }
        }
    }
}

/** The car the adapter is plugged into: its name (or "UNKNOWN CAR"), VIN and where the name came from; NAME edits it. */
@Composable
private fun CarLine(car: CarInfo?, font: FontFamily, onRename: () -> Unit) {
    Row(Modifier.fillMaxWidth().border(1.dp, Line).padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(
                car?.name?.uppercase() ?: if (car == null) "NOT CONNECTED" else "UNKNOWN CAR",
                color = Ink, fontSize = 16.sp, fontStyle = FontStyle.Italic, fontWeight = FontWeight.Bold,
                fontFamily = font, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Text(
                when {
                    car == null -> "Connect to the car to recognise it"
                    car.vin != null -> "VIN ${car.vin} - ${car.source}"
                    else -> car.source.replaceFirstChar { it.uppercase() }
                },
                color = Schemes.current.muted, fontSize = 11.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
        }
        if (car != null) {
            Spacer(Modifier.width(8.dp))
            MfdButton("NAME", onRename)
        }
    }
}
