package com.aswgroup.rfidinventory.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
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
import androidx.compose.runtime.rememberUpdatedState
import kotlinx.coroutines.delay
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aswgroup.rfidinventory.export.ExportDest
import com.aswgroup.rfidinventory.export.ExportKind
import com.aswgroup.rfidinventory.reader.ReadMode
import com.aswgroup.rfidinventory.reader.ReaderStatus
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val Green = Color(0xFF1A7F37)
private val Red = Color(0xFFCF222E)
private val fmt = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.getDefault())

// =================================================================== HOME
@Composable
fun HomeScreen(vm: MainViewModel) {
    val sessions by vm.sessions.collectAsState()
    val server by vm.serverSessions.collectAsState()
    val pending by vm.pendingUploads.collectAsState()
    val status by vm.readerStatus.collectAsState()
    var newName by remember { mutableStateOf("") }
    var confirmDelete by remember { mutableStateOf<Long?>(null) }

    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (status is ReaderStatus.Error || status == ReaderStatus.Disconnected) item {
            Card(colors = CardDefaults.cardColors(containerColor = Color(0xFFFFEBE9))) {
                Column(Modifier.padding(12.dp)) {
                    Text((status as? ReaderStatus.Error)?.message ?: "Lector desconectado", color = Red)
                    Button(onClick = { vm.reconnect() }, modifier = Modifier.padding(top = 6.dp)) { Text("Reintentar") }
                }
            }
        }
        item {
            Text(
                "Lea los artículos para identificar cuáles traen RFID de fábrica (EAN y cantidad) y exportar la lista. " +
                    "Para contar la tienda contra el inventario use Conteo Inventario.",
                fontSize = 12.sp, color = Color.Gray, modifier = Modifier.padding(top = 8.dp),
            )
            Text("Nueva identificación", fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(newName, { newName = it }, placeholder = { Text("Nombre (opcional)") }, singleLine = true, modifier = Modifier.weight(1f))
                Spacer(Modifier.width(8.dp))
                Button(onClick = { vm.newLocalSession(newName); newName = "" }) { Text("Iniciar") }
            }
            Text("Si lo deja vacío se llama rfid_ean_ + fecha y hora (ej. rfid_ean_20261216_143005)", fontSize = 12.sp, color = Color.Gray)
        }
        if (vm.settings.serverEnabled) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Conteos del servidor", fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    TextButton(onClick = { vm.refreshServer() }) { Text("Actualizar") }
                }
                if (pending > 0) Text("$pending lecturas pendientes de subir", color = Color.Gray, fontSize = 13.sp)
            }
            if (server.isEmpty()) item { Text("No hay conteos abiertos en el servidor.", color = Color.Gray) }
            items(server, key = { "s${it.id}" }) { s ->
                Card(Modifier.fillMaxWidth().clickable { vm.openServerSession(s) }) {
                    Column(Modifier.padding(14.dp)) {
                        Text(s.name, fontWeight = FontWeight.SemiBold)
                        Text("${s.site} · ${s.unique_epcs} leídas de ${s.expected_units} esperadas", fontSize = 13.sp, color = Color.Gray)
                    }
                }
            }
        }
        item { Text("Lecturas guardadas en este equipo", fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 8.dp)) }
        if (sessions.isEmpty()) item { Text("Todavía no hay lecturas.", color = Color.Gray) }
        items(sessions, key = { "l${it.id}" }) { s ->
            Card(Modifier.fillMaxWidth().clickable { vm.openSession(s.id) }) {
                Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(s.name, fontWeight = FontWeight.SemiBold)
                        Text(
                            "${fmt.format(Date(s.createdAt))} · ${s.tagCount} etiquetas" +
                                (if (s.serverSessionId != null) " · servidor" + (if (s.unsynced > 0) " (${s.unsynced} por subir)" else " ✔") else ""),
                            fontSize = 13.sp, color = Color.Gray,
                        )
                    }
                    TextButton(onClick = { confirmDelete = s.id }) { Text("Borrar", color = Red) }
                }
            }
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
    confirmDelete?.let { id ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text("¿Borrar conteo?") },
            text = { Text("Se eliminarán las lecturas guardadas en este equipo.") },
            confirmButton = { TextButton(onClick = { vm.deleteSession(id); confirmDelete = null }) { Text("Borrar", color = Red) } },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("Cancelar") } },
        )
    }
}

// =================================================================== COUNT
@Composable
fun CountScreen(vm: MainViewModel) {
    val live by vm.live.collectAsState()
    val busy by vm.readerBusy.collectAsState()
    val active by vm.active.collectAsState()
    val zones by vm.zones.collectAsState()
    val zone by vm.zone.collectAsState()
    val progress by vm.serverProgress.collectAsState()
    val syncError by vm.syncError.collectAsState()
    val showUid by vm.showUid.collectAsState()
    var confirmClear by remember { mutableStateOf(false) }
    val expected = progress?.expected_units ?: active?.expectedUnits ?: 0
    // Beep while reading each time new tags appear (not when the screen opens with a saved count).
    var lastUnique by remember { mutableStateOf(live.unique) }
    LaunchedEffect(live.unique) {
        if (busy && live.unique > lastUnique) Beeper.newTag()
        lastUnique = live.unique
    }

    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        if (zones.isNotEmpty()) {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                item { FilterChip(selected = zone == null, onClick = { vm.selectZone(null) }, label = { Text("Sin zona") }) }
                items(zones) { z -> FilterChip(selected = zone?.id == z.id, onClick = { vm.selectZone(z) }, label = { Text(z.code) }) }
            }
        }
        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
            Stat("Únicas", live.unique, big = true)
            Stat("Lecturas", live.totalReads)
            Stat("Lect./s", live.readsPerSec)
            Stat("Sin EAN", live.withoutEan)
        }
        if (expected > 0) {
            val pct = (live.unique - live.withoutEan).toFloat() / expected
            LinearProgressIndicator(progress = { pct.coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
            Text(
                "${"%.1f".format(pct * 100)}% de $expected esperadas" + (progress?.let { " · servidor: ${it.unique_epcs}" } ?: ""),
                fontSize = 13.sp, color = Color.Gray,
            )
        }
        syncError?.let { if (active?.serverSessionId != null) Text(it, fontSize = 12.sp, color = Red) }

        Button(
            onClick = { vm.toggleCount() },
            colors = ButtonDefaults.buttonColors(containerColor = if (busy) Red else MaterialThemePrimary()),
            modifier = Modifier.fillMaxWidth().height(64.dp).padding(top = 6.dp),
        ) { Text(if (busy) "DETENER" else "LEER  (o mantenga el gatillo)", fontSize = 18.sp) }

        Spacer(Modifier.height(8.dp))
        val pad = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedButton(onClick = { vm.export() }, contentPadding = pad, modifier = Modifier.weight(1f)) { Text("Exportar", maxLines = 1) }
            OutlinedButton(onClick = { confirmClear = true }, contentPadding = pad, modifier = Modifier.weight(1f)) { Text("Limpiar", maxLines = 1) }
            // EAN <-> UID switch
            Text("EAN", fontWeight = FontWeight.Medium, color = if (showUid) Color.Gray else MaterialThemePrimary(),
                modifier = Modifier.clickable { vm.setShowUid(false) })
            Switch(checked = showUid, onCheckedChange = { vm.setShowUid(it) })
            Text("UID", fontWeight = FontWeight.Medium, color = if (showUid) MaterialThemePrimary() else Color.Gray,
                modifier = Modifier.clickable { vm.setShowUid(true) })
        }
        val ex = vm.settings
        Text("Exporta directo con lo elegido en Configuración: ${ex.exportKind.label} · CSV · ${ex.exportDest.label}", fontSize = 11.sp, color = Color.Gray)
        HorizontalDivider(Modifier.padding(vertical = 8.dp))
        if (!showUid) {
            Row { Text("EAN", fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f)); Text("Cant.", fontWeight = FontWeight.SemiBold) }
            Text("Toque un EAN para buscarlo", fontSize = 11.sp, color = Color.Gray)
            LazyColumn(Modifier.weight(1f)) {
                items(live.byEan, key = { it.first }) { (ean, qty) ->
                    Row(Modifier.fillMaxWidth().clickable { vm.locateFromEan(ean) }.padding(vertical = 7.dp)) {
                        Text(ean, fontFamily = FontFamily.Monospace, modifier = Modifier.weight(1f))
                        Text("$qty", fontWeight = FontWeight.SemiBold)
                    }
                    HorizontalDivider(color = Color(0xFFEEEEEE))
                }
            }
        } else {
            val uids = live.uids.asReversed()   // most recent first
            Row { Text("UID (serial RFID)", fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f)); Text("EAN", fontWeight = FontWeight.SemiBold) }
            Text("${uids.size} UID · más recientes primero · toque uno para buscarlo", fontSize = 11.sp, color = Color.Gray)
            LazyColumn(Modifier.weight(1f)) {
                items(uids.size, key = { uids[it].first }) { i ->
                    val (epc, gtin) = uids[i]
                    Row(Modifier.fillMaxWidth().clickable { vm.locateFromUid(epc) }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(epc, fontFamily = FontFamily.Monospace, fontSize = 13.sp, modifier = Modifier.weight(1f), maxLines = 1)
                        if (gtin == null) Text("SIN EAN", fontFamily = FontFamily.Monospace, fontSize = 13.sp, color = Red)
                        else Text(if (gtin.startsWith("0")) gtin.substring(1) else gtin, fontFamily = FontFamily.Monospace, fontSize = 13.sp)
                    }
                    HorizontalDivider(color = Color(0xFFEEEEEE))
                }
            }
        }
    }
    if (confirmClear) AlertDialog(
        onDismissRequest = { confirmClear = false },
        title = { Text("¿Limpiar el conteo?") },
        text = { Text("Se borran las lecturas de este conteo en el equipo. Lo ya subido al servidor no se borra.") },
        confirmButton = { TextButton(onClick = { vm.clearCount(); confirmClear = false }) { Text("Limpiar", color = Red) } },
        dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Cancelar") } },
    )
}

@Composable
private fun MaterialThemePrimary() = androidx.compose.material3.MaterialTheme.colorScheme.primary

@Composable
private fun Stat(label: String, value: Int, big: Boolean = false) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text("$value", fontSize = if (big) 40.sp else 22.sp, fontWeight = FontWeight.Bold)
        Text(label, fontSize = 12.sp, color = Color.Gray)
    }
}

@Composable
private fun Choice(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable(onClick = onClick)) {
        RadioButton(selected, onClick); Text(label, modifier = Modifier.padding(end = 8.dp))
    }
}

// =================================================================== LOCATE
@Composable
fun LocateScreen(vm: MainViewModel) {
    val ui by vm.locate.collectAsState()
    val busy by vm.readerBusy.collectAsState()
    val byUid = ui.mode == LocateMode.UID
    val p = ui.proximity
    val currentP by rememberUpdatedState(p)
    LaunchedEffect(busy) { while (busy) { if (currentP > 0) Beeper.proximity(currentP); delay(50) } }
    val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
    // Starting a search hides the on-screen keyboard, so the unit list below gets the whole screen.
    fun search() { keyboard?.hide(); focusManager.clearFocus(); vm.searchFor(ui.target) }

    // Cursor inside the scan box when the screen opens (and after switching EAN/UID),
    // so the TC22 scanner (DataWedge keystrokes) types straight into it.
    val focus = remember { androidx.compose.ui.focus.FocusRequester() }

    // Everything above the BUSCAR button scrolls as ONE list (header + units found), so on a TC21/TC22
    // the UIDs are always reachable by scrolling, even with the keyboard open. The circle shrinks once
    // units appear, to leave room for the list.
    val compact = !byUid && ui.units.isNotEmpty()
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                    Text("Buscar por", fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    Text("EAN", fontWeight = FontWeight.Medium, color = if (byUid) Color.Gray else MaterialThemePrimary(),
                        modifier = Modifier.clickable { vm.setLocateMode(LocateMode.EAN) }.padding(horizontal = 6.dp))
                    Switch(checked = byUid, onCheckedChange = { vm.setLocateMode(if (it) LocateMode.UID else LocateMode.EAN) })
                    Text("UID", fontWeight = FontWeight.Medium, color = if (byUid) MaterialThemePrimary() else Color.Gray,
                        modifier = Modifier.clickable { vm.setLocateMode(LocateMode.UID) }.padding(start = 6.dp))
                }
            }
            item {
                OutlinedTextField(
                    ui.target, { vm.setLocateTarget(it.trim()) },
                    label = { Text(if (byUid) "UID / EPC (24 caracteres)" else "EAN (escanee o escriba)") },
                    singleLine = true,
                    textStyle = androidx.compose.ui.text.TextStyle(fontFamily = if (byUid) FontFamily.Monospace else FontFamily.Default),
                    keyboardOptions = KeyboardOptions(
                        keyboardType = if (byUid) KeyboardType.Ascii else KeyboardType.Number, imeAction = ImeAction.Search,
                    ),
                    // The scanner sends Enter after the code: start searching right away.
                    keyboardActions = KeyboardActions(onSearch = { search() }, onDone = { search() }),
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp).focusRequester(focus),
                )
                Text(
                    if (byUid) "Busca UNA prenda exacta. Tip: toque un UID en la lista del conteo."
                    else "Busca cualquier unidad de este EAN (si faltan ceros adelante se agregan solos).",
                    fontSize = 12.sp, color = Color.Gray, modifier = Modifier.padding(top = 4.dp),
                )
            }
            item {
                val size = when { byUid -> 210.dp; compact -> 112.dp; else -> 160.dp }
                Column(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    ProximityRing(if (busy) p else null, size)
                    val (hint, hintColor) = when {
                        !busy -> "Presione BUSCAR o el gatillo" to Color.Gray
                        !byUid && ui.units.isEmpty() -> "Buscando unidades de este EAN…" to Color.Gray
                        else -> proximityWord(p) to proximityColor(p)
                    }
                    Text(hint, color = hintColor, fontSize = if (hintColor == Color.Gray) 13.sp else 16.sp,
                        fontWeight = if (hintColor == Color.Gray) FontWeight.Normal else FontWeight.Bold, modifier = Modifier.padding(top = 6.dp))
                }
            }
            if (!byUid && ui.units.isNotEmpty()) {
                item {
                    Text("${ui.units.size} unidad(es) detectada(s)", fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 12.dp))
                    Text("Toque una para buscar esa prenda exacta", fontSize = 11.sp, color = Color.Gray)
                    HorizontalDivider(Modifier.padding(top = 4.dp))
                }
                items(ui.units, key = { it.epc }) { u ->
                    Row(
                        Modifier.fillMaxWidth().clickable { vm.locateUnit(u.epc) }
                            .background(if (u == ui.units.first()) Color(0xFFEEF3FF) else Color.Transparent)
                            .padding(vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(u.epc, fontFamily = FontFamily.Monospace, fontSize = 12.sp, maxLines = 1, modifier = Modifier.weight(1f))
                        Box(Modifier.width(48.dp).height(8.dp).background(Color(0xFFE6E8EE), RoundedCornerShape(4.dp))) {
                            Box(Modifier.fillMaxWidth(u.proximity / 100f).height(8.dp).background(proximityColor(u.proximity), RoundedCornerShape(4.dp)))
                        }
                        Text("${u.rssi} dBm", fontFamily = FontFamily.Monospace, fontSize = 12.sp, modifier = Modifier.width(60.dp), textAlign = TextAlign.End)
                    }
                    HorizontalDivider(color = Color(0xFFEEEEEE))
                }
            }
            item { Spacer(Modifier.height(8.dp)) }
        }

        Button(onClick = { if (busy) vm.stopReader() else search() }, modifier = Modifier.fillMaxWidth().height(56.dp).padding(bottom = 4.dp)) {
            Text(if (busy) "DETENER" else "BUSCAR", fontSize = 18.sp)
        }
    }
}

// Proximity colors: green (far) → yellow → orange → red (very close).
private val P_GREEN = Color(0xFF1A7F37)
private val P_YELLOW = Color(0xFFD4A017)
private val P_ORANGE = Color(0xFFE8710A)
private val P_RED = Color(0xFFCF222E)
private val P_STOPS = listOf(0f to P_GREEN, 0.2f to P_GREEN, 0.5f to P_YELLOW, 0.75f to P_ORANGE, 1f to P_RED)

/** Color of a proximity 0-100, the same scale as the ring. */
private fun proximityColor(p: Int): Color {
    val t = p.coerceIn(0, 100) / 100f
    for (i in 0 until P_STOPS.size - 1) {
        val (a, ca) = P_STOPS[i]
        val (b, cb) = P_STOPS[i + 1]
        if (t <= b) return androidx.compose.ui.graphics.lerp(ca, cb, if (b > a) (t - a) / (b - a) else 0f)
    }
    return P_RED
}

private fun proximityWord(p: Int) = when {
    p < 30 -> "Lejos"
    p < 60 -> "Acercándose"
    p < 85 -> "Cerca"
    else -> "¡Muy cerca!"
}

/**
 * Ring that fills clockwise from the top as the tag gets closer, adding colors green → yellow → orange → red;
 * the rest stays light gray. [p] = null → not searching ("—").
 */
@Composable
private fun ProximityRing(p: Int?, size: androidx.compose.ui.unit.Dp) {
    val value = (p ?: 0).coerceIn(0, 100)
    val stroke = size * 0.11f
    Box(Modifier.size(size), contentAlignment = Alignment.Center) {
        androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
            val w = stroke.toPx()
            val inset = w / 2
            val arcSize = androidx.compose.ui.geometry.Size(this.size.width - w, this.size.height - w)
            val topLeft = androidx.compose.ui.geometry.Offset(inset, inset)
            val style = androidx.compose.ui.graphics.drawscope.Stroke(width = w)
            drawArc(Color(0xFFE1E8F2), 0f, 360f, false, topLeft, arcSize, style = style)
            if (value > 0) {
                // The sweep gradient starts at 3 o'clock: rotate the drawing so the ring starts at the top.
                rotate(-90f) {
                    drawArc(
                        brush = androidx.compose.ui.graphics.Brush.sweepGradient(*P_STOPS.toTypedArray(), center = center),
                        startAngle = 0f, sweepAngle = 360f * value / 100f, useCenter = false,
                        topLeft = topLeft, size = arcSize, style = style,
                    )
                }
            }
        }
        Text(
            if (p == null) "—" else "$value%",
            fontSize = (size.value * 0.27f).sp, fontWeight = FontWeight.Bold,
            color = if (p == null) Color.Gray else proximityColor(value),
        )
    }
}

// =================================================================== ENCODE
@Composable
fun EncodeScreen(vm: MainViewModel) {
    val ui by vm.encode.collectAsState()
    val focus = remember { androidx.compose.ui.focus.FocusRequester() }
    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Text("1. Escanee el código de barras del artículo (o escríbalo).")
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
            OutlinedTextField(
                ui.gtin, { vm.setEncodeGtin(it) }, label = { Text("EAN / UPC") }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                modifier = Modifier.weight(1f).focusRequester(focus),
            )
            // Codificar | Imprimir. Imprimir needs the price from Retail Pro (server): shown, but not available yet.
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(start = 10.dp).width(84.dp)) {
                Text("Codificar", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = MaterialThemePrimary())
                Switch(checked = false, onCheckedChange = null, enabled = false)
            }
        }
        Text("Si al código le faltan ceros adelante (11-13 dígitos), se agregan solos.", fontSize = 12.sp, color = Color.Gray)
        Text("Imprimir: disponible cuando el servidor esté conectado a Retail Pro.", fontSize = 12.sp, color = Color.Gray,
            modifier = Modifier.padding(bottom = 8.dp))
        Text("2. Acerque UNA etiqueta en blanco al lector y presione Grabar (o el gatillo).")
        Text(
            "Prefijo de empresa GS1: ${vm.settings.companyPrefixLength} dígitos" + if (vm.settings.serverEnabled) " · seriales del servidor" else " · seriales locales",
            fontSize = 12.sp, color = Color.Gray, modifier = Modifier.padding(top = 4.dp),
        )
        Spacer(Modifier.height(16.dp))
        Button(onClick = { vm.writeTag() }, enabled = !ui.working, modifier = Modifier.fillMaxWidth().height(60.dp)) {
            Text(if (ui.working) "Trabajando…" else "GRABAR", fontSize = 18.sp)
        }
        ui.result?.let {
            Card(
                colors = CardDefaults.cardColors(containerColor = when (ui.ok) { true -> Color(0xFFDAFBE1); false -> Color(0xFFFFEBE9); null -> Color(0xFFF2F4F7) }),
                shape = RoundedCornerShape(8.dp), modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
            ) { Text(it, modifier = Modifier.padding(14.dp), fontFamily = FontFamily.Monospace) }
        }
        Text("Grabadas en esta sesión: ${ui.written}", color = Color.Gray, modifier = Modifier.padding(top = 12.dp))
    }

    ui.confirm?.let { c ->
        AlertDialog(
            onDismissRequest = { vm.answerEncode(false) },
            title = { Text("La etiqueta ya tiene un EPC") },
            text = { Text(c.text) },
            confirmButton = { TextButton(onClick = { vm.answerEncode(true) }) { Text("Sí, grabar") } },
            dismissButton = { TextButton(onClick = { vm.answerEncode(false) }) { Text("No") } },
        )
    }
}

// =================================================================== SETTINGS
@Composable
fun SettingsScreen(vm: MainViewModel) {
    val s = vm.settings
    var sim by remember { mutableStateOf(s.useSimulator) }
    var mode by remember { mutableStateOf(s.readMode) }
    var server by remember { mutableStateOf(s.serverUrl) }
    var apiKey by remember { mutableStateOf(s.apiKey) }
    var host by remember { mutableStateOf(s.smbHost) }
    var share by remember { mutableStateOf(s.smbShare) }
    var user by remember { mutableStateOf(s.smbUser) }
    var pass by remember { mutableStateOf(s.smbPassword) }
    var domain by remember { mutableStateOf(s.smbDomain) }
    var cpLen by remember { mutableStateOf(s.companyPrefixLength.toString()) }

    val type by vm.deviceType.collectAsState()
    val bodega = type == com.aswgroup.rfidinventory.data.DeviceType.BODEGA
    var stripZeros by remember { mutableStateOf(s.scanStripZeros) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // Bodega / Tienda: each type sees only its menus and settings. Changes at once, no PIN.
        Section("Tipo de equipo")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            com.aswgroup.rfidinventory.data.DeviceType.entries.forEach { t ->
                FilterChip(selected = type == t, onClick = { vm.setDeviceType(t) }, label = { Text(t.label) }, modifier = Modifier.weight(1f))
            }
        }
        Text("Define los menús que ve este equipo.", fontSize = 12.sp, color = Color.Gray)

        if (!bodega) StoreSettingsSection(vm)

        Section("Lector")
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Usar lector simulado (sin RFD40)", Modifier.weight(1f)); Switch(sim, { sim = it; vm.setSimulator(it) })
        }
        Text("Modo de lectura")
        ReadMode.entries.forEach { m -> Choice(m.label, mode == m) { mode = m; s.readMode = m; vm.applyReaderSettings() } }
        Text("Normal: lee todas las etiquetas siempre, aunque se hayan leído en otro conteo. Áreas densas: más rápido con miles de prendas juntas.", fontSize = 12.sp, color = Color.Gray)
        OutlinedButton(onClick = { vm.reconnect() }) { Text("Reconectar lector") }

        Section("Ajuste de Potencia RFID")
        Text("Más potencia = lee más lejos. Menos potencia = solo lo que está cerca (evita leer la zona de al lado).", fontSize = 12.sp, color = Color.Gray)
        if (bodega) {
            PowerSlider("1. Auditar LPN WMS", s.powerAudit, "Recomendado 15-20 dBm: lee la caja de enfrente y no las vecinas") { s.powerAudit = it }
            PowerSlider("2. Identificar RFID", s.powerCount, "Recomendado 30 dBm (máximo alcance)") { s.powerCount = it }
            PowerSlider("3. Búsqueda de Artículo", s.powerLocate, "Recomendado 30 dBm; bájela para afinar cuando ya está cerca") { s.powerLocate = it }
            PowerSlider("4. Grabar Etiquetas", s.powerEncode, "Recomendado 10-15 dBm para grabar solo la etiqueta pegada al lector") { s.powerEncode = it }
        } else {
            PowerSlider("1. Conteo Inventario e Identificar RFID", s.powerCount, "Recomendado 30 dBm (máximo alcance)") { s.powerCount = it }
            PowerSlider("2. Búsqueda de Artículo", s.powerLocate, "Recomendado 30 dBm; bájela para afinar cuando ya está cerca") { s.powerLocate = it }
            PowerSlider("3. Recepción de PO", s.powerReceive, "Recomendado 20-25 dBm para leer solo la caja frente al lector") { s.powerReceive = it }
            PowerSlider("4. Grabar Etiquetas", s.powerEncode, "Recomendado 10-15 dBm para grabar solo la etiqueta pegada al lector") { s.powerEncode = it }
        }

        Section("Escáner de código de barras")
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Quitar ceros a la izquierda al escanear", Modifier.weight(1f)); Switch(stripZeros, { stripZeros = it; s.scanStripZeros = it })
        }
        Text("Se aplica a todos los escaneos de la app. Ej.: 0012345678905 → 12345678905.", fontSize = 12.sp, color = Color.Gray)

        Section("Servidor (opcional)")
        Field("URL del servidor (ej. http://192.168.1.20:8000)", server) { server = it; s.serverUrl = it }
        Field("API key", apiKey, secret = true) { apiKey = it; s.apiKey = it }
        Text("Sin servidor la app funciona sola: cuenta, saca EAN y exporta.", fontSize = 12.sp, color = Color.Gray)

        Section("Carpeta de red Windows (opcional)")
        Field("Servidor / IP (ej. 192.168.1.10)", host) { host = it; s.smbHost = it }
        Field("Carpeta compartida (ej. Inventarios)", share) { share = it; s.smbShare = it }
        Field("Usuario", user) { user = it; s.smbUser = it }
        Field("Contraseña", pass, secret = true) { pass = it; s.smbPassword = it }
        Field("Dominio (opcional)", domain) { domain = it; s.smbDomain = it }
        OutlinedButton(onClick = { vm.testSmb() }, enabled = host.isNotBlank() && share.isNotBlank()) { Text("Probar conexión") }
        Text("La contraseña se guarda cifrada en el equipo.", fontSize = 12.sp, color = Color.Gray)

        ExportSettingsSection(vm)

        Section("Grabación de etiquetas")
        Field("Largo del prefijo de empresa GS1 (6-12)", cpLen, number = true) {
            cpLen = it; it.toIntOrNull()?.let { n -> if (n in 6..12) s.companyPrefixLength = n }
        }

        if (bodega) {
            WmsSettingsSection(vm)
            PrintSettingsSection(vm)
        } else {
            StorePrinterSection(vm)
        }

        Text("ID del equipo: ${vm.deviceId}", fontSize = 12.sp, color = Color.Gray, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(top = 16.dp))
    }
}

@Composable
private fun PowerSlider(label: String, initial: Int, hint: String, onSave: (Int) -> Unit) {
    var v by remember { mutableFloatStateOf(initial.toFloat()) }
    Column(Modifier.fillMaxWidth().padding(top = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
            Text("${v.toInt()} dBm", fontWeight = FontWeight.Bold, color = MaterialThemePrimary())
        }
        Slider(value = v, onValueChange = { v = it }, onValueChangeFinished = { onSave(v.toInt()) }, valueRange = 10f..30f, steps = 19)
        Text(hint, fontSize = 11.sp, color = Color.Gray)
    }
}

@Composable
private fun Section(t: String) = Text(t, fontWeight = FontWeight.Bold, fontSize = 16.sp, modifier = Modifier.padding(top = 12.dp))

@Composable
private fun Field(label: String, value: String, secret: Boolean = false, number: Boolean = false, onChange: (String) -> Unit) {
    OutlinedTextField(
        value, onChange, label = { Text(label) }, singleLine = true, modifier = Modifier.fillMaxWidth(),
        visualTransformation = if (secret) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
        keyboardOptions = KeyboardOptions(keyboardType = if (number) KeyboardType.Number else if (secret) KeyboardType.Password else KeyboardType.Uri),
    )
}

/** Configuración → Exportar · Identificar RFID: chosen once, the Exportar button uses it without asking. */
@Composable
private fun ExportSettingsSection(vm: MainViewModel) {
    val s = vm.settings
    var kind by remember { mutableStateOf(s.exportKind) }
    var dest by remember { mutableStateOf(s.exportDest) }
    var noEan by remember { mutableStateOf(s.exportIncludeNoEan) }
    Section("Exportar · Identificar RFID")
    Text("Contenido")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ExportKind.entries.forEach { k -> FilterChip(selected = kind == k, onClick = { kind = k; s.exportKind = k }, label = { Text(k.label) }) }
    }
    Text("EAN: un renglón por EAN con su cantidad · EAN + detalle: un renglón por etiqueta (EAN, UID, serial, fecha)", fontSize = 12.sp, color = Color.Gray)
    Text("Formato")
    FilterChip(selected = true, onClick = {}, label = { Text("CSV") })
    Text("Destino")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ExportDest.entries.forEach { d -> FilterChip(selected = dest == d, onClick = { dest = d; s.exportDest = d }, label = { Text(d.label) }) }
    }
    Text(
        if (dest == ExportDest.DOWNLOADS) "Descargas = carpeta Descargas/InventarioRFID del equipo"
        else if (s.smbEnabled) "Se envía a la carpeta de red de arriba" else "Complete la carpeta de red de arriba para usar este destino",
        fontSize = 12.sp, color = if (dest == ExportDest.SMB && !s.smbEnabled) Red else Color.Gray,
    )
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Incluir etiquetas sin EAN", Modifier.weight(1f)); Switch(noEan, { noEan = it; s.exportIncludeNoEan = it })
    }
}

/** Configuración → Oracle WMS (Auditar LPN WMS). */
@Composable
private fun WmsSettingsSection(vm: MainViewModel) {
    val s = vm.settings
    var url by remember { mutableStateOf(s.wmsUrl) }
    var user by remember { mutableStateOf(s.wmsUser) }
    var pass by remember { mutableStateOf(s.wmsPassword) }
    Section("Oracle WMS (Auditar LPN)")
    Field("URL del WMS", url) { url = it; s.wmsUrl = it }
    Field("Usuario WMS", user) { user = it; s.wmsUser = it }
    Field("Contraseña WMS", pass, secret = true) { pass = it; s.wmsPassword = it }
    OutlinedButton(onClick = { vm.testWms() }, enabled = url.isNotBlank() && user.isNotBlank() && pass.isNotEmpty()) { Text("Probar conexión") }
    Text("La contraseña se guarda cifrada en el equipo. La URL viene puesta; solo cambia si el WMS cambia de ambiente.", fontSize = 12.sp, color = Color.Gray)
}
