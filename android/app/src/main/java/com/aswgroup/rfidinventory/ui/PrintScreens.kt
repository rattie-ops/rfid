package com.aswgroup.rfidinventory.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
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
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aswgroup.rfidinventory.print.AveryRfidProgramPositionOption
import com.aswgroup.rfidinventory.print.LabelSizeOption
import com.aswgroup.rfidinventory.print.NormalLabelLayoutOption
import com.aswgroup.rfidinventory.print.PRINT_OFFSET_MAX
import com.aswgroup.rfidinventory.print.PRINT_OFFSET_MIN
import com.aswgroup.rfidinventory.print.PriceItem
import com.aswgroup.rfidinventory.print.PrintDpiOption
import com.aswgroup.rfidinventory.print.PrintLayoutOption
import com.aswgroup.rfidinventory.print.PrintSpeedOption
import com.aswgroup.rfidinventory.print.PrinterVisualConfig
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

private val PGreen = Color(0xFF1A7F37)
private val PRed = Color(0xFFCF222E)
private val POrange = Color(0xFFD9822B)
private val PBlue = Color(0xFF2E75B6)

// =================================================================== IMPRIMIR ETIQUETAS
/**
 * Scan (or type) an LPN → the articles come from SAP → choose articles and quantities → IMPRIMIR.
 * Articles without the SAP RFID flag are encoded on the RFID printer first; the rest go to the normal printer.
 */
@Composable
fun PrintScreen(vm: MainViewModel) {
    val ui by vm.print.collectAsState()
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    val focus = remember { FocusRequester() }
    var showHistory by remember { mutableStateOf(false) }
    // Cursor in the LPN box when the screen opens and after each LPN, ready for the scanner.
    LaunchedEffect(ui.items.isEmpty()) { delay(150); runCatching { focus.requestFocus() } }

    fun search() { keyboard?.hide(); focusManager.clearFocus(); vm.fetchLpn(ui.lpn) }

    val busy = ui.loading || ui.printing
    val chosen = ui.selected.filter { it in ui.items.indices }
    val labelsRfid = chosen.filter { ui.items[it].needsRfidLabel }.sumOf { ui.qty[it] ?: ui.items[it].qty }
    val labelsNormal = chosen.filter { !ui.items[it].needsRfidLabel }.sumOf { ui.qty[it] ?: ui.items[it].qty }

    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 8.dp)) {
            OutlinedTextField(
                ui.lpn, { vm.setPrintLpn(it) },
                label = { Text("LPN (escanee o escriba)") }, singleLine = true, enabled = !busy,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii, imeAction = ImeAction.Search, showKeyboardOnFocus = false),
                keyboardActions = KeyboardActions(onSearch = { search() }, onDone = { search() }),
                modifier = Modifier.weight(1f).focusRequester(focus),
            )
            Button(onClick = { search() }, enabled = !busy && ui.lpn.isNotBlank(), modifier = Modifier.padding(start = 8.dp).height(56.dp)) {
                Text("BUSCAR")
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Text("Imprimir al escanear", fontSize = 14.sp, modifier = Modifier.weight(1f))
            Switch(checked = ui.printOnScan, onCheckedChange = { vm.setPrintOnScan(it) }, enabled = !busy)
        }
        if (ui.printOnScan) Text("Al escanear un LPN se imprime todo de inmediato.", fontSize = 11.sp, color = Color.Gray)

        if (ui.loading) Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 12.dp)) {
            CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
            Text("  Consultando SAP…")
        }

        ui.result?.let { PMessage(it, ui.ok) }

        LazyColumn(Modifier.weight(1f).fillMaxWidth().padding(top = 6.dp)) {
            if (ui.items.isNotEmpty()) {
                item {
                    val all = chosen.size == ui.items.size
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Checkbox(all, { vm.selectAllPrint(it) }, enabled = !busy)
                        Text("${ui.items.size} artículo(s)", fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                        Text("RFID $labelsRfid · Normal $labelsNormal", fontSize = 12.sp, color = Color.Gray)
                    }
                    HorizontalDivider()
                }
                itemsIndexed(ui.items) { i, it ->
                    PrintItemRow(
                        item = it, selected = i in ui.selected, qty = ui.qty[i] ?: it.qty, enabled = !busy,
                        onToggle = { vm.togglePrintItem(i) }, onQty = { q -> vm.setPrintQty(i, q) },
                    )
                    HorizontalDivider(color = Color(0xFFEEEEEE))
                }
            }
            if (ui.history.isNotEmpty()) {
                item {
                    TextButton(onClick = { showHistory = !showHistory }) {
                        Text((if (showHistory) "▾ " else "▸ ") + "Historial de esta sesión (${ui.history.size})")
                    }
                }
                if (showHistory) itemsIndexed(ui.history.take(60)) { _, h ->
                    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(if (h.sentOk) "OK" else "ERROR", color = if (h.sentOk) PGreen else PRed,
                                fontWeight = FontWeight.Bold, fontSize = 12.sp, modifier = Modifier.width(52.dp))
                            Text("${h.printerType} · EAN ${h.ean.ifBlank { "-" }}", fontSize = 12.sp, modifier = Modifier.weight(1f))
                            Text(SimpleDateFormat("HH:mm:ss", Locale.US).format(Date(h.timeMillis)), fontSize = 11.sp, color = Color.Gray)
                        }
                        if (h.epc.isNotBlank()) Text(h.epc, fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = Color.Gray)
                        Text("LPN ${h.lpn} · ${h.description}", fontSize = 11.sp, color = Color.Gray, maxLines = 1)
                    }
                    HorizontalDivider(color = Color(0xFFEEEEEE))
                }
            }
            item { Spacer(Modifier.height(8.dp)) }
        }

        if (ui.printing) {
            val pct = if (ui.total > 0) ui.done.toFloat() / ui.total else 0f
            Text(ui.progress.ifBlank { "Imprimiendo…" }, fontSize = 13.sp)
            LinearProgressIndicator(progress = { pct.coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp))
            OutlinedButton(onClick = { vm.cancelPrint() }, modifier = Modifier.fillMaxWidth().height(52.dp).padding(bottom = 4.dp)) {
                Text("CANCELAR (termina la etiqueta en curso)")
            }
        } else {
            Row(Modifier.fillMaxWidth().padding(bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { vm.clearPrint() }, enabled = !busy && (ui.items.isNotEmpty() || ui.lpn.isNotBlank()),
                    modifier = Modifier.height(56.dp)) { Text("Limpiar") }
                Button(onClick = { vm.printSelected() }, enabled = !busy && labelsRfid + labelsNormal > 0,
                    modifier = Modifier.weight(1f).height(56.dp)) {
                    Text("IMPRIMIR ${labelsRfid + labelsNormal}", fontSize = 18.sp)
                }
            }
        }
    }
}

@Composable
private fun PrintItemRow(item: PriceItem, selected: Boolean, qty: Int, enabled: Boolean, onToggle: () -> Unit, onQty: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Checkbox(selected, { onToggle() }, enabled = enabled)
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val rfid = item.needsRfidLabel
                Text(
                    if (rfid) "GRABA RFID" else "NORMAL",
                    color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.background(if (rfid) POrange else PBlue, RoundedCornerShape(4.dp)).padding(horizontal = 5.dp, vertical = 1.dp),
                )
                Text(" " + (item.brand_descr ?: "").trim(), fontWeight = FontWeight.SemiBold, fontSize = 13.sp, maxLines = 1)
            }
            Text((item.arktx ?: "").trim(), fontSize = 12.sp, maxLines = 1)
            Text(
                listOfNotNull(
                    item.ean?.let { "EAN $it" } ?: "SIN EAN",
                    item.size.ifBlank { null }?.let { "Talla $it" },
                    item.kbetr2?.let { "${item.konwa ?: "$"} $it" },
                ).joinToString(" · "),
                fontSize = 11.sp, color = if (item.ean.isNullOrBlank()) PRed else Color.Gray, maxLines = 1,
            )
        }
        // Quantity: from 0 up to the quantity SAP sent.
        Row(verticalAlignment = Alignment.CenterVertically) {
            QtyButton("−", enabled && qty > 0) { onQty(qty - 1) }
            Text("$qty", fontWeight = FontWeight.Bold, fontSize = 16.sp, modifier = Modifier.width(30.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            QtyButton("+", enabled && qty < item.qty) { onQty(qty + 1) }
        }
    }
}

@Composable
private fun QtyButton(t: String, enabled: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.size(34.dp)
            .background(if (enabled) Color(0xFFE8EEF8) else Color(0xFFF3F3F3), RoundedCornerShape(6.dp))
            .clickable(enabled = enabled) { onClick() },
        contentAlignment = Alignment.Center,
    ) { Text(t, fontSize = 18.sp, fontWeight = FontWeight.Bold, color = if (enabled) PBlue else Color.LightGray) }
}

@Composable
private fun PMessage(text: String, ok: Boolean?) {
    Card(
        colors = CardDefaults.cardColors(containerColor = when (ok) { true -> Color(0xFFDAFBE1); false -> Color(0xFFFFEBE9); null -> Color(0xFFF2F4F7) }),
        shape = RoundedCornerShape(8.dp), modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
    ) { Text(text, modifier = Modifier.padding(10.dp), fontSize = 13.sp) }
}

// =================================================================== CONFIGURACIÓN → IMPRESIÓN
/** Section of Configuración: SAP LPN service, label design and both printers. */
@Composable
fun PrintSettingsSection(vm: MainViewModel) {
    val s = vm.settings
    var url by remember { mutableStateOf(s.lpnUrl) }
    var user by remember { mutableStateOf(s.lpnUser) }
    var pass by remember { mutableStateOf(s.lpnPassword) }
    var layout by remember { mutableStateOf(s.printLayout) }
    var normalLayout by remember { mutableStateOf(s.normalLabelLayout) }
    var autoCal by remember { mutableStateOf(s.autoCalibrateRfid) }

    PTitle("Imprimir Etiquetas · servicio LPN (SAP)")
    PField("URL del servicio LPN", url) { url = it; s.lpnUrl = it }
    PField("Usuario", user) { user = it; s.lpnUser = it }
    PField("Contraseña", pass, secret = true) { pass = it; s.lpnPassword = it }
    Text("La contraseña se guarda cifrada en el equipo.", fontSize = 12.sp, color = Color.Gray)

    PTitle("Diseño de etiqueta")
    PChips(PrintLayoutOption.entries, layout, { it.label }) { layout = it; s.printLayout = it }
    Text("Etiqueta normal", fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp))
    PChips(NormalLabelLayoutOption.entries, normalLayout, { it.label }) { normalLayout = it; s.normalLabelLayout = it }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text("Calibrar RFID al inicio de cada LPN", Modifier.weight(1f))
        Switch(autoCal, { autoCal = it; s.autoCalibrateRfid = it })
    }

    PrinterBlock(vm, rfid = true)
    PrinterBlock(vm, rfid = false)
}

@Composable
private fun PrinterBlock(vm: MainViewModel, rfid: Boolean) {
    val s = vm.settings
    var c by remember { mutableStateOf(s.printerConfig(rfid)) }
    fun save(n: PrinterVisualConfig) { c = n; s.savePrinterConfig(rfid, n) }

    PTitle(if (rfid) "Impresora RFID (artículos sin etiqueta RFID)" else "Impresora normal (artículos con RFID de fábrica)")
    PField("IP de la impresora (puerto 9100)", c.ip, number = false, uri = true) { save(c.copy(ip = it.trim())) }
    Text("Tamaño", fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp))
    PChips(LabelSizeOption.entries, c.labelSize, {
        when (it) { LabelSizeOption.ACTUAL_55X35 -> "5.5×3.5"; LabelSizeOption.PEQUENA_45X25 -> "4.5×2.5"; LabelSizeOption.AVERY_AD387_U9_WEL -> "Avery AD-387" }
    }) { save(c.copy(labelSize = it)) }
    PChips(PrintDpiOption.entries, c.dpi, { it.label }) { save(c.copy(dpi = it)) }

    PSlider("Velocidad", c.speed.ips.toFloat(), 1f..10f, 8, { PrintSpeedOption.fromIps(it.roundToInt()).label }) {
        save(c.copy(speed = PrintSpeedOption.fromIps(it.roundToInt())))
    }
    PSlider("Oscuridad", c.darkness.toFloat(), 0f..30f, 29, { "${it.roundToInt()}" }) { save(c.copy(darkness = it.roundToInt())) }
    val offRange = PRINT_OFFSET_MIN.toFloat()..PRINT_OFFSET_MAX.toFloat()
    PSlider("Corrimiento horizontal (X)", c.offsetX.toFloat(), offRange, 0, { "${it.roundToInt()}" }) { save(c.copy(offsetX = it.roundToInt())) }
    PSlider("Corrimiento vertical (Y)", c.offsetY.toFloat(), offRange, 0, { "${it.roundToInt()}" }) { save(c.copy(offsetY = it.roundToInt())) }
    PSlider("Escala", c.scale, 0.80f..1.30f, 0, { String.format(Locale.US, "%.2f", it) }) {
        save(c.copy(scale = ((it * 100f).roundToInt() / 100f).coerceIn(0.80f, 1.30f)))
    }

    if (rfid && c.labelSize == LabelSizeOption.AVERY_AD387_U9_WEL) {
        Text("Posición de grabado RFID (Avery)", fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp))
        val pos = AveryRfidProgramPositionOption.fromZplPosition(c.rfidProgramPosition)
        PChips(AveryRfidProgramPositionOption.entries, pos, { it.zplPosition ?: "Auto" }) { save(c.copy(rfidProgramPosition = it.zplPosition)) }
        Text(pos.label + " · " + pos.description, fontSize = 11.sp, color = Color.Gray)
    }

    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 4.dp)) {
        OutlinedButton(onClick = { vm.testPrinter(rfid) }, enabled = c.ip.isNotBlank()) { Text("Probar conexión") }
        if (rfid) OutlinedButton(onClick = { vm.calibrateRfidPrinter() }, enabled = c.ip.isNotBlank()) { Text("Calibrar RFID") }
    }
}

@Composable
private fun PTitle(t: String) = Text(t, fontWeight = FontWeight.Bold, fontSize = 16.sp, modifier = Modifier.padding(top = 12.dp))

@Composable
private fun PField(label: String, value: String, secret: Boolean = false, number: Boolean = false, uri: Boolean = true, onChange: (String) -> Unit) {
    OutlinedTextField(
        value, onChange, label = { Text(label) }, singleLine = true, modifier = Modifier.fillMaxWidth(),
        visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = KeyboardOptions(
            keyboardType = when { number -> KeyboardType.Number; secret -> KeyboardType.Password; uri -> KeyboardType.Uri; else -> KeyboardType.Text },
        ),
    )
}

@Composable
private fun <T> PChips(options: List<T>, selected: T, label: (T) -> String, onSelect: (T) -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        options.forEach { o -> FilterChip(selected = o == selected, onClick = { onSelect(o) }, label = { Text(label(o)) }) }
    }
}

@Composable
private fun PSlider(label: String, initial: Float, range: ClosedFloatingPointRange<Float>, steps: Int, show: (Float) -> String, onSave: (Float) -> Unit) {
    var v by remember(initial) { mutableFloatStateOf(initial) }
    Column(Modifier.fillMaxWidth().padding(top = 2.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, fontSize = 13.sp, modifier = Modifier.weight(1f))
            Text(show(v), fontWeight = FontWeight.Bold, fontSize = 13.sp, color = PBlue)
        }
        Slider(value = v, onValueChange = { v = it }, onValueChangeFinished = { onSave(v) }, valueRange = range, steps = steps)
    }
}
