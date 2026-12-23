package com.aswgroup.rfidinventory.ui

import android.Manifest
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Home
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aswgroup.rfidinventory.reader.ReaderStatus

class MainActivity : ComponentActivity() {
    private val vm: MainViewModel by viewModels()
    private val perms = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { vm.reconnect() }

    private var scanReceiver: android.content.BroadcastReceiver? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        com.aswgroup.rfidinventory.scan.DataWedge.configure(this)   // own DataWedge profile: scans arrive as Intents
        perms.launch(arrayOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN))
        setContent {
            MaterialTheme(colorScheme = lightColorScheme(primary = Color(0xFF1F3864), secondary = Color(0xFF2E75B6))) {
                App(vm)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        scanReceiver = com.aswgroup.rfidinventory.scan.DataWedge.start(this) { code -> vm.onBarcode(code) }
        vm.onAppResumed()   // screen on / back to the app: make sure the RFD40 still answers
    }

    override fun onPause() {
        super.onPause()
        com.aswgroup.rfidinventory.scan.DataWedge.stop(this, scanReceiver)
        scanReceiver = null
        vm.stopReader()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun App(vm: MainViewModel) {
    val screen by vm.screen.collectAsState()
    val status by vm.readerStatus.collectAsState()
    val active by vm.active.collectAsState()
    val msg by vm.message.collectAsState()
    val context = LocalContext.current

    LaunchedEffect(msg) {
        msg?.let { Toast.makeText(context, it, Toast.LENGTH_LONG).show(); vm.toast(null) }
    }
    BackHandler(enabled = screen != Screen.MENU) { vm.back() }

    if (screen == Screen.MENU) { MenuScreen(vm); return }

    Scaffold(topBar = {
        CenterAlignedTopAppBar(
            title = {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        when (screen) {
                            Screen.MENU -> "ASW-RFID"
                            Screen.COUNTS -> "Identificar RFID"
                            Screen.INVENTORY -> "Conteo Inventario"
                            Screen.COUNT -> active?.name ?: "Conteo"
                            Screen.LOCATE -> "Búsqueda de Artículo"
                            Screen.ENCODE -> "Grabar Etiquetas RFID"
                            Screen.RECEIVE -> "Recepción de PO"
                            Screen.PRINT -> "Imprimir Etiquetas"
                            Screen.SETTINGS -> "Configuración"
                            Screen.AUDIT -> "Auditar LPN WMS"
                        },
                        fontWeight = FontWeight.SemiBold, maxLines = 1,
                    )
                    ReaderChip(status)
                }
            },
            navigationIcon = {
                IconButton(onClick = { vm.back() }) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, "Atrás")
                }
            },
            actions = {
                if (screen == Screen.COUNTS) IconButton(onClick = { vm.go(Screen.MENU) }) { Icon(Icons.Filled.Home, "Menú") }
                if (screen == Screen.INVENTORY) InventorySyncAction(vm)
            },
        )
    }) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            when (screen) {
                Screen.MENU -> Unit
                Screen.COUNTS -> HomeScreen(vm)
                Screen.COUNT -> CountScreen(vm)
                Screen.INVENTORY -> InventoryScreen(vm)
                Screen.LOCATE -> LocateScreen(vm)
                Screen.ENCODE -> EncodeScreen(vm)
                Screen.SETTINGS -> SettingsScreen(vm)
                Screen.RECEIVE -> ComingSoon("Recepción de PO", "Aquí se recibirán con RFID los PO de la tienda, contra lo pedido en Retail Pro. Estará disponible cuando el servidor esté conectado a Retail Pro.")
                Screen.PRINT -> PrintScreen(vm)
                Screen.AUDIT -> AuditScreen(vm)
            }
        }
    }
}

@Composable
fun ReaderChip(s: ReaderStatus) {
    val (txt, color) = when (s) {
        is ReaderStatus.Connected -> ("● ${s.name}" + (s.battery?.let { "  ·  batería $it%" } ?: "")) to Color(0xFF1A7F37)
        ReaderStatus.Connecting -> "● Conectando lector…" to Color(0xFFB08800)
        ReaderStatus.Reconnecting -> "● Reconectando lector…" to Color(0xFFB08800)
        ReaderStatus.Disconnected -> "● Lector desconectado" to Color.Gray
        is ReaderStatus.Error -> "● Error de lector" to Color(0xFFCF222E)
    }
    Row(horizontalArrangement = Arrangement.Center) { Text(txt, fontSize = 12.sp, color = color, modifier = Modifier.padding(top = 1.dp)) }
}
