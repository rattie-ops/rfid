package com.aswgroup.rfidinventory.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AssignmentTurnedIn
import androidx.compose.material.icons.filled.Inventory
import androidx.compose.material.icons.filled.LocalOffer
import androidx.compose.material.icons.filled.LocalShipping
import androidx.compose.material.icons.filled.Print
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aswgroup.rfidinventory.R
import com.aswgroup.rfidinventory.reader.ReaderStatus

private data class MenuItem(
    val n: Int, val title: String, val subtitle: String, val icon: ImageVector,
    val color: Color, val tint: Color, val screen: Screen,
)

private val ITEMS = listOf(
    MenuItem(1, "Conteo Inventario", "Por categoría vs esperado", Icons.Filled.Inventory, Color(0xFF1F3864), Color(0xFFDCE6F7), Screen.INVENTORY),
    MenuItem(2, "Identificar RFID", "Artículos con RFID de fábrica", Icons.Filled.AssignmentTurnedIn, Color(0xFF8A3B12), Color(0xFFF8E1D5), Screen.COUNTS),
    MenuItem(3, "Búsqueda de Artículo", "Por EAN o UID", Icons.Filled.Search, Color(0xFF0B7A75), Color(0xFFD5F2EF), Screen.LOCATE),
    MenuItem(4, "Auditar LPN WMS", "Caja vs Oracle WMS", Icons.Filled.LocalShipping, Color(0xFFB35C00), Color(0xFFFBE7D0), Screen.AUDIT),
    MenuItem(5, "Grabar Etiquetas RFID", "Codificar EPC", Icons.Filled.LocalOffer, Color(0xFF6B3FA0), Color(0xFFE9DDF7), Screen.ENCODE),
    MenuItem(6, "Imprimir Etiquetas", "Por LPN · precio y RFID", Icons.Filled.Print, Color(0xFF2E6B2E), Color(0xFFDDF0DD), Screen.PRINT),
    MenuItem(7, "Configuración", "Tienda, lector, servidor", Icons.Filled.Settings, Color(0xFF4A4F5A), Color(0xFFE6E8EC), Screen.SETTINGS),
)

/** Start screen: header with logo + reader status, and a 2-column grid of big tiles. */
@Composable
fun MenuScreen(vm: MainViewModel) {
    val status by vm.readerStatus.collectAsState()
    val ctx = LocalContext.current
    val version = runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: ""

    Column(Modifier.fillMaxSize().background(Color(0xFFF3F4F8))) {
        // ---- header
        Row(
            Modifier.fillMaxWidth()
                .background(Brush.linearGradient(listOf(Color(0xFF0B1E3A), Color(0xFF1F3864))))
                .statusBarsPadding()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(46.dp).clip(RoundedCornerShape(12.dp))) {
                Image(painterResource(R.drawable.ic_launcher_background), null, Modifier.fillMaxSize())
                Image(painterResource(R.drawable.ic_launcher_foreground), null, Modifier.fillMaxSize())
            }
            Column(Modifier.padding(start = 12.dp).weight(1f)) {
                Text("ASW-RFID", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                val (txt, c) = when (val s = status) {
                    is ReaderStatus.Connected -> ("● ${s.name}" + (s.battery?.let { " · batería $it%" } ?: "")) to Color(0xFF9BE7A8)
                    ReaderStatus.Connecting -> "● Conectando lector…" to Color(0xFFFFD27A)
                    ReaderStatus.Reconnecting -> "● Reconectando lector…" to Color(0xFFFFD27A)
                    ReaderStatus.Disconnected -> "● Lector desconectado" to Color(0xFFC9D6EE)
                    is ReaderStatus.Error -> "● Error de lector · toque para reintentar" to Color(0xFFFF9C9C)
                }
                Text(txt, color = c, fontSize = 12.sp, maxLines = 1,
                    modifier = if (status is ReaderStatus.Error || status == ReaderStatus.Disconnected) Modifier.clickable { vm.reconnect() } else Modifier)
            }
            Text(vm.deviceId, color = Color(0xFFC9D6EE), fontSize = 12.sp)
        }

        // ---- tiles (2 columns). The tile height is computed from the free height, so all the options fit
        // on the screen of a TC21 (5") and a TC22 (6"); below a minimum size it scrolls instead of cutting.
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val rows = (ITEMS.size + 1) / 2
            val pad = 12.dp
            val gap = 10.dp
            val fit = (maxHeight - pad * 2 - gap * (rows - 1)) / rows
            val tileHeight = fit.coerceIn(88.dp, 150.dp)
            val compact = tileHeight < 124.dp || maxWidth < 340.dp
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(pad),
                verticalArrangement = Arrangement.spacedBy(gap),
            ) {
                ITEMS.chunked(2).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                        row.forEach { item -> Tile(item, Modifier.weight(1f).height(tileHeight), compact) { vm.openFromMenu(item.screen) } }
                    }
                }
            }
        }
        Text("v$version", color = Color(0xFF9AA0AA), fontSize = 11.sp,
            modifier = Modifier.align(Alignment.CenterHorizontally).navigationBarsPadding().padding(bottom = 6.dp))
    }
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun Tile(item: MenuItem, modifier: Modifier, compact: Boolean, onClick: () -> Unit) {
    Card(
        onClick = onClick,
        modifier = modifier,
        shape = RoundedCornerShape(if (compact) 14.dp else 18.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
    ) {
        Box(Modifier.fillMaxSize().padding(if (compact) 10.dp else 14.dp)) {
            Text("${item.n}", color = Color(0xFFC4C6D0), fontWeight = FontWeight.Bold, fontSize = 12.sp, modifier = Modifier.align(Alignment.TopEnd))
            Column {
                val box = if (compact) 38.dp else 54.dp
                Box(Modifier.size(box).background(item.tint, RoundedCornerShape(if (compact) 11.dp else 16.dp)), contentAlignment = Alignment.Center) {
                    Icon(item.icon, contentDescription = null, tint = item.color, modifier = Modifier.size(if (compact) 22.dp else 30.dp))
                }
                Spacer(Modifier.height(if (compact) 6.dp else 10.dp))
                Text(item.title, fontWeight = FontWeight.Bold, fontSize = if (compact) 14.sp else 16.sp, lineHeight = if (compact) 16.sp else 19.sp,
                    color = Color(0xFF1B1B1F), maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                Text(item.subtitle, fontSize = if (compact) 11.sp else 12.sp, color = Color(0xFF74777F), maxLines = if (compact) 1 else 2,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
            }
        }
    }
}

/** Placeholder for features not built yet. */
@Composable
fun ComingSoon(title: String, text: String) {
    Column(Modifier.fillMaxSize().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Text("Próximamente", fontSize = 24.sp, fontWeight = FontWeight.Bold, color = Color(0xFF1F3864))
        Text(title, fontSize = 18.sp, modifier = Modifier.padding(top = 8.dp))
        Text(text, color = Color(0xFF74777F), modifier = Modifier.padding(top = 12.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
}
