package com.aswgroup.rfidinventory.ui

import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aswgroup.rfidinventory.inventory.CategoryProgress

private val IGreen = Color(0xFF1A7F37)
private val IAmber = Color(0xFFB08800)
private val IRed = Color(0xFFCF222E)
private val IBlue = Color(0xFF1F3864)

/** "Sync" button of the top bar (top right) of Conteo Inventario. */
@Composable
fun InventorySyncAction(vm: MainViewModel) {
    val ui by vm.inventory.collectAsState()
    if (ui.syncing) {
        CircularProgressIndicator(Modifier.padding(end = 16.dp).height(22.dp), strokeWidth = 2.dp)
    } else {
        TextButton(onClick = { vm.syncInventory() }, enabled = !ui.finishing) {
            Icon(Icons.Filled.Sync, contentDescription = null)
            Text(" Sync", fontWeight = FontWeight.Bold)
        }
    }
}

/**
 * Store count against the expected inventory, by category. Each category shows units read / expected
 * and its %, filling up live while the RFD40 reads.
 */
@Composable
fun InventoryScreen(vm: MainViewModel) {
    val ui by vm.inventory.collectAsState()
    val busy by vm.readerBusy.collectAsState()
    val pending by vm.pendingUploads.collectAsState()
    val syncError by vm.syncError.collectAsState()
    var confirmFinish by remember { mutableStateOf(false) }
    val snap = ui.snapshot

    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        // store + count
        Text(
            if (ui.storeName.isBlank()) "Sin tienda elegida" else "Tienda: ${ui.storeName}",
            fontWeight = FontWeight.SemiBold, fontSize = 15.sp, modifier = Modifier.padding(top = 4.dp),
        )
        if (ui.loaded) Text(ui.countName, fontSize = 12.sp, color = Color.Gray, maxLines = 1, overflow = TextOverflow.Ellipsis)

        if (!ui.loaded) {
            Spacer(Modifier.weight(0.3f))
            Text(
                when {
                    ui.storeId < 0 -> "Elija la tienda en Configuración y luego presione Sync (arriba a la derecha)."
                    else -> "Presione Sync (arriba a la derecha) para bajar el inventario esperado de la tienda por categoría."
                },
                textAlign = TextAlign.Center, color = Color(0xFF4A4F5A), modifier = Modifier.fillMaxWidth().padding(16.dp),
            )
            if (ui.storeId < 0) OutlinedButton(onClick = { vm.go(Screen.SETTINGS) }, modifier = Modifier.align(Alignment.CenterHorizontally)) { Text("Ir a Configuración") }
            ui.message?.let { MessageCard(it, ui.ok) }
            Spacer(Modifier.weight(1f))
            return@Column
        }

        // total
        Card(
            colors = CardDefaults.cardColors(containerColor = Color(0xFFEEF3FF)), shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
        ) {
            Column(Modifier.padding(12.dp)) {
                Row(verticalAlignment = Alignment.Bottom) {
                    Text("${snap.counted}", fontSize = 34.sp, fontWeight = FontWeight.Bold, color = IBlue)
                    Text(" / ${snap.expected} piezas", fontSize = 16.sp, color = Color(0xFF4A4F5A), modifier = Modifier.padding(bottom = 5.dp).weight(1f))
                    Text(snap.pct?.let { "$it%" } ?: "—", fontSize = 28.sp, fontWeight = FontWeight.Bold, color = pctColor(snap.ratio))
                }
                Bar(snap.ratio, Modifier.padding(top = 4.dp))
                val extra = buildList {
                    if (snap.notExpected > 0) add("${snap.notExpected} no esperadas")
                    if (snap.withoutEan > 0) add("${snap.withoutEan} sin EAN")
                    if (pending > 0) add("$pending por subir")
                }
                if (extra.isNotEmpty()) Text(extra.joinToString(" · "), fontSize = 12.sp, color = Color.Gray, modifier = Modifier.padding(top = 4.dp))
            }
        }
        syncError?.let { Text(it, fontSize = 12.sp, color = IRed) }
        ui.message?.let { MessageCard(it, ui.ok) }

        // categories
        Row(Modifier.padding(top = 10.dp, bottom = 2.dp)) {
            Text("Categoría", fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            Text("Leídas / Esperadas", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
            items(snap.categories, key = { it.kind.name + it.name }) { c -> CategoryRow(c) }
        }

        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = { vm.toggleInventoryRead() }, enabled = !ui.syncing && !ui.finishing,
                colors = ButtonDefaults.buttonColors(containerColor = if (busy) IRed else IBlue),
                modifier = Modifier.weight(1f).height(60.dp),
            ) { Text(if (busy) "DETENER" else "LEER", fontSize = 18.sp) }
            OutlinedButton(onClick = { confirmFinish = true }, enabled = !busy && !ui.syncing && !ui.finishing, modifier = Modifier.height(60.dp)) {
                Text(if (ui.finishing) "Enviando…" else "Terminar")
            }
        }
    }

    if (confirmFinish) AlertDialog(
        onDismissRequest = { confirmFinish = false },
        title = { Text("¿Terminar el conteo?") },
        text = { Text("Se suben todas las lecturas y el conteo se cierra en el servidor (${snap.counted} de ${snap.expected} piezas, ${snap.pct ?: 0}%). Aparecerá en el Historial de conteos de la web.") },
        confirmButton = { TextButton(onClick = { confirmFinish = false; vm.finishInventory() }) { Text("Terminar y enviar") } },
        dismissButton = { TextButton(onClick = { confirmFinish = false }) { Text("Seguir contando") } },
    )
}

@Composable
private fun CategoryRow(c: CategoryProgress) {
    val special = c.kind != CategoryProgress.Kind.CATEGORY
    Column(Modifier.fillMaxWidth().padding(vertical = 7.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(c.name, fontWeight = FontWeight.Medium, color = if (special) Color(0xFF8A5A00) else Color(0xFF1B1B1F),
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Text(if (special) "${c.counted}" else "${c.counted} / ${c.expected}", fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
            Text(c.pct?.let { "  $it%" } ?: "", fontWeight = FontWeight.Bold, color = pctColor(c.ratio), fontSize = 15.sp)
        }
        if (!special) Bar(c.ratio, Modifier.padding(top = 4.dp))
    }
    HorizontalDivider(color = Color(0xFFEEEEEE))
}

@Composable
private fun Bar(ratio: Float?, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().height(10.dp).background(Color(0xFFE3E6EC), RoundedCornerShape(5.dp))) {
        val r = (ratio ?: 0f).coerceIn(0f, 1f)
        if (r > 0f) Box(Modifier.fillMaxWidth(r).fillMaxHeight().background(pctColor(ratio), RoundedCornerShape(5.dp)))
    }
}

/** Green when the category is complete, amber when it passed half, blue below. Over 100% stays green. */
private fun pctColor(ratio: Float?): Color = when {
    ratio == null -> Color.Gray
    ratio >= 1f -> IGreen
    ratio >= 0.5f -> IAmber
    else -> Color(0xFF2E75B6)
}

@Composable
private fun MessageCard(text: String, ok: Boolean?) {
    Card(
        colors = CardDefaults.cardColors(containerColor = when (ok) { true -> Color(0xFFDAFBE1); false -> Color(0xFFFFEBE9); null -> Color(0xFFF2F4F7) }),
        shape = RoundedCornerShape(8.dp), modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
    ) { Text(text, modifier = Modifier.padding(10.dp), fontSize = 13.sp) }
}

// =================================================================== CONFIGURACIÓN → TIENDA
/** First section of Configuración: the store this device counts (used by Conteo Inventario). */
@Composable
fun StoreSettingsSection(vm: MainViewModel) {
    val sites by vm.sites.collectAsState()
    val loading by vm.sitesLoading.collectAsState()
    var name by remember { mutableStateOf(vm.settings.storeName) }
    var open by remember { mutableStateOf(false) }

    Text("Tienda", fontWeight = FontWeight.Bold, fontSize = 16.sp, modifier = Modifier.padding(top = 4.dp))
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(name.ifBlank { "No elegida" }, fontSize = 15.sp, color = if (name.isBlank()) IRed else Color(0xFF1B1B1F), modifier = Modifier.weight(1f))
        OutlinedButton(onClick = { open = true; vm.loadSites() }, enabled = vm.settings.serverEnabled) { Text("Elegir tienda") }
    }
    Text(
        if (vm.settings.serverEnabled) "La lista de tiendas viene del servidor. Conteo Inventario usa el inventario esperado de esta tienda."
        else "Para elegir la tienda configure primero el servidor (más abajo).",
        fontSize = 12.sp, color = Color.Gray,
    )

    if (open) AlertDialog(
        onDismissRequest = { open = false },
        title = { Text("Elegir tienda") },
        text = {
            if (loading) Row(verticalAlignment = Alignment.CenterVertically) { CircularProgressIndicator(Modifier.height(24.dp)); Text("  Cargando…") }
            else if (sites.isEmpty()) Text("No hay tiendas en el servidor (créelas en la web → Sites).")
            else LazyColumn(Modifier.height(420.dp)) {
                items(sites, key = { it.id }) { s ->
                    Column(
                        Modifier.fillMaxWidth()
                            .background(if (s.id == vm.settings.storeId) Color(0xFFEEF3FF) else Color.Transparent)
                            .padding(vertical = 2.dp)
                    ) {
                        TextButton(onClick = { vm.chooseStore(s); name = s.name; open = false }, modifier = Modifier.fillMaxWidth()) {
                            Column(Modifier.fillMaxWidth()) {
                                Text(s.name, fontWeight = FontWeight.SemiBold, color = Color(0xFF1B1B1F))
                                Text(listOfNotNull(s.code, s.brand, s.country, if (s.type == "warehouse") "bodega" else null).joinToString(" · "),
                                    fontSize = 12.sp, color = Color.Gray)
                            }
                        }
                    }
                    HorizontalDivider(color = Color(0xFFEEEEEE))
                }
            }
        },
        confirmButton = { TextButton(onClick = { open = false }) { Text("Cerrar") } },
    )
}
