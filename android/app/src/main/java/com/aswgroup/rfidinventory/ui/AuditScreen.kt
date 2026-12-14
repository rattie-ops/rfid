package com.aswgroup.rfidinventory.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aswgroup.rfidinventory.wms.AuditLine
import kotlinx.coroutines.delay

// Colors approved in the mockup: blue while reading, green when the WMS quantity is reached, amber when more were read.
private val ABlue = Color(0xFF2E75B6)
private val ABlueTrack = Color(0xFFE1E8F2)
private val AGreen = Color(0xFF1A7F37)
private val AGreenTrack = Color(0xFFD6EFDB)
private val AAmber = Color(0xFFB08800)
private val AAmberTrack = Color(0xFFF6E7B8)
private val ANavy = Color(0xFF1F3864)
private val ARed = Color(0xFFCF222E)

/**
 * Auditar LPN WMS: scan the LPN barcode (lower trigger) → articles from Oracle WMS → read the box with RFID
 * (upper trigger or LEER); each article fills its bar until the WMS quantity and turns green.
 */
@Composable
fun AuditScreen(vm: MainViewModel) {
    val ui by vm.audit.collectAsState()
    val busy by vm.readerBusy.collectAsState()
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    val focus = remember { FocusRequester() }
    var showOthers by remember { mutableStateOf(false) }
    // Cursor in the LPN box when the screen opens and after "Siguiente LPN", ready for the scanner.
    LaunchedEffect(ui.loadedLpn.isEmpty()) { delay(150); runCatching { focus.requestFocus() } }

    fun search() { keyboard?.hide(); vm.fetchAudit(ui.lpn) }

    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 6.dp)) {
            OutlinedTextField(
                ui.lpn, { vm.setAuditLpn(it) },
                label = { Text("LPN (escanee el código de la caja)") }, singleLine = true, enabled = !ui.loading,
                textStyle = androidx.compose.ui.text.TextStyle(fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii, imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { search() }, onDone = { search() }),
                modifier = Modifier.weight(1f).focusRequester(focus),
            )
            Button(onClick = { search() }, enabled = !ui.loading && ui.lpn.isNotBlank(),
                modifier = Modifier.padding(start = 8.dp).height(56.dp)) { Text("BUSCAR") }
        }

        if (ui.loading) Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 12.dp)) {
            CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
            Text("  Consultando Oracle WMS…")
        }
        ui.error?.let { e ->
            val access = e.contains("usuario", true) || e.contains("contraseña", true) || e.contains("URL", true)
            Card(
                colors = CardDefaults.cardColors(containerColor = if (access) Color(0xFFFFF8E6) else Color(0xFFFFEBE9)),
                shape = RoundedCornerShape(10.dp), modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
            ) {
                Column(Modifier.padding(12.dp)) {
                    Text(if (access) "Sin acceso al WMS" else "No se pudo traer el LPN", fontWeight = FontWeight.Bold, color = if (access) AAmber else ARed)
                    Text(e, fontSize = 13.sp, modifier = Modifier.padding(top = 3.dp))
                    if (access) Text("Revise Configuración → Oracle WMS.", fontSize = 12.sp, color = Color.Gray)
                }
            }
        }

        if (ui.lines.isNotEmpty()) {
            val done = ui.complete
            Row(verticalAlignment = Alignment.Bottom, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                Text("${ui.read}", fontSize = 38.sp, fontWeight = FontWeight.Bold, color = if (done) AGreen else ANavy)
                Text(" / ${ui.expected} piezas", fontSize = 16.sp, color = Color(0xFF4A4F5A), modifier = Modifier.weight(1f).padding(bottom = 6.dp))
                Text(
                    if (done) "✓ LPN completo" else if (busy) "leyendo…" else "${ui.lines.size} artículos",
                    color = if (done) AGreen else Color.Gray, fontWeight = if (done) FontWeight.Bold else FontWeight.Normal,
                    modifier = Modifier.padding(bottom = 8.dp),
                )
            }
            Bar(if (ui.expected > 0) ui.read.toFloat() / ui.expected else 0f, if (done) AGreen else ABlue, if (done) AGreenTrack else ABlueTrack, 12.dp, null)
            Text("LPN ${ui.loadedLpn} · Oracle WMS", fontSize = 11.sp, color = Color.Gray, modifier = Modifier.padding(top = 2.dp))
        }

        LazyColumn(Modifier.weight(1f).fillMaxWidth().padding(top = 4.dp)) {
            items(ui.lines, key = { it.key }) { line -> AuditRow(line) ; HorizontalDivider(color = Color(0xFFEEEEEE)) }
            val others = ui.notInLpn.values.sum() + ui.withoutEan
            if (ui.lines.isNotEmpty() && others > 0) {
                item {
                    Column(
                        Modifier.fillMaxWidth().padding(top = 6.dp).background(Color(0xFFF2F4F7), RoundedCornerShape(6.dp))
                            .clickable { showOthers = !showOthers }.padding(8.dp)
                    ) {
                        Row {
                            Text("No son de este LPN · $others", fontWeight = FontWeight.Bold, color = Color.Gray, modifier = Modifier.weight(1f))
                            Text(if (showOthers) "ocultar ▾" else "ver ▸", color = Color.Gray)
                        }
                        Text("EAN leídos que el WMS no tiene en esta caja (posible caja vecina). No se suman.", fontSize = 11.sp, color = Color.Gray)
                        if (showOthers) {
                            ui.notInLpn.forEach { (ean, n) ->
                                Row(Modifier.padding(top = 4.dp)) {
                                    Text(ean, fontFamily = FontFamily.Monospace, fontSize = 13.sp, modifier = Modifier.weight(1f))
                                    Text("$n", fontWeight = FontWeight.Bold)
                                }
                            }
                            if (ui.withoutEan > 0) Row(Modifier.padding(top = 4.dp)) {
                                Text("Etiquetas sin EAN", fontSize = 13.sp, modifier = Modifier.weight(1f)); Text("${ui.withoutEan}", fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
            item { Spacer(Modifier.height(8.dp)) }
        }

        if (ui.lines.isNotEmpty()) {
            Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                when {
                    busy -> Button(onClick = { vm.stopReader() }, colors = ButtonDefaults.buttonColors(containerColor = ARed),
                        modifier = Modifier.weight(1f).height(56.dp)) { Text("DETENER", fontSize = 18.sp) }
                    ui.complete -> {
                        OutlinedButton(onClick = { vm.auditAgain() }, modifier = Modifier.weight(1f).height(56.dp)) { Text("Volver a leer") }
                        Button(onClick = { vm.nextAudit(); focusManager.clearFocus() }, colors = ButtonDefaults.buttonColors(containerColor = AGreen),
                            modifier = Modifier.weight(1f).height(56.dp)) { Text("SIGUIENTE LPN", fontSize = 16.sp) }
                    }
                    else -> {
                        Button(onClick = { vm.toggleAuditRead() }, colors = ButtonDefaults.buttonColors(containerColor = ANavy),
                            modifier = Modifier.weight(1f).height(56.dp)) { Text("LEER", fontSize = 18.sp) }
                        OutlinedButton(onClick = { vm.auditAgain() }, modifier = Modifier.height(56.dp)) { Text("Limpiar") }
                    }
                }
            }
        }
    }
}

@Composable
private fun AuditRow(l: AuditLine) {
    val over = l.read > l.qty
    val (fill, track) = when {
        over -> AAmber to AAmberTrack
        l.done -> AGreen to AGreenTrack
        else -> ABlue to ABlueTrack
    }
    val label = when {
        over -> "▲ ${l.read} de ${l.qty} leídas · sobra ${l.over}"
        l.done -> "✓ ${l.read} de ${l.qty} leídas"
        else -> "${l.read} de ${l.qty} leídas"
    }
    Column(Modifier.fillMaxWidth().padding(vertical = 7.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(l.ean, fontFamily = FontFamily.Monospace, fontSize = 14.sp, modifier = Modifier.weight(1f))
            Text("WMS ", fontSize = 11.sp, color = Color.Gray)
            Text("${l.qty}", fontWeight = FontWeight.Bold, fontSize = 16.sp)
        }
        if (l.items.isNotBlank()) Text("Item ${l.items}", fontSize = 11.sp, color = Color.Gray)
        Bar(if (l.qty > 0) l.read.toFloat() / l.qty else 1f, fill, track, 24.dp, label)
    }
}

/** Rounded progress bar with the text inside. */
@Composable
private fun Bar(ratio: Float, fill: Color, track: Color, h: androidx.compose.ui.unit.Dp, label: String?) {
    Box(Modifier.fillMaxWidth().padding(top = 4.dp).height(h).background(track, RoundedCornerShape(6.dp))) {
        val r = ratio.coerceIn(0f, 1f)
        if (r > 0f) Box(Modifier.fillMaxWidth(r).fillMaxHeight().background(fill, RoundedCornerShape(6.dp)))
        if (label != null) Text(
            label, fontSize = 12.5.sp, fontWeight = FontWeight.Bold,
            // White on the colored part; dark while the bar is still short, so it stays readable.
            color = if (r < 0.4f) Color(0xFF34445A) else Color.White,
            modifier = Modifier.align(Alignment.CenterStart).padding(start = 8.dp),
        )
    }
}
