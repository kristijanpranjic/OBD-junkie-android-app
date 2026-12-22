package com.example.obdgauges

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog

/**
 * The car box: the recognised car's name, its VIN and where the name came from, with a NAME button that opens
 * the rename dialog. Shown at the top of the gauge screen and of OBD DIAG.
 */
@Composable
internal fun CarBox(car: CarInfo?, font: FontFamily, onRename: (String) -> Unit) {
    var renaming by remember { mutableStateOf(false) }
    CarLine(car, font) { renaming = true }
    if (renaming) {
        var text by remember { mutableStateOf(car?.name.orEmpty()) }
        Dialog(onDismissRequest = { renaming = false }) {
            Column(Modifier.background(Bg).border(1.dp, Line).padding(16.dp)) {
                Text("Name this car", color = Ink, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(6.dp))
                Text(
                    if (car?.vin != null) "Saved for this car (by its VIN). Leave it empty to use the name from the VIN."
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
                    MfdButton("SAVE", { onRename(text); renaming = false })
                    MfdButton("CANCEL", { renaming = false })
                }
            }
        }
    }
}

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
