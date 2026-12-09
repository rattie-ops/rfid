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
import androidx.compose.material.icons.filled.Settings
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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        perms.launch(arrayOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN))
        setContent {
            MaterialTheme(colorScheme = lightColorScheme(primary = Color(0xFF1F3864), secondary = Color(0xFF2E75B6))) {
                App(vm)
            }
        }
    }

    override fun onPause() {
        super.onPause()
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
    BackHandler(enabled = screen != Screen.HOME) { vm.go(if (screen == Screen.LOCATE && active != null) Screen.COUNT else Screen.HOME) }

    Scaffold(topBar = {
        CenterAlignedTopAppBar(
            title = {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        when (screen) {
                            Screen.HOME -> "Inventario RFID"
                            Screen.COUNT -> active?.name ?: "Conteo"
                            Screen.LOCATE -> "Buscar artículo"
                            Screen.ENCODE -> "Grabar etiquetas"
                            Screen.SETTINGS -> "Ajustes"
                        },
                        fontWeight = FontWeight.SemiBold, maxLines = 1,
                    )
                    ReaderChip(status)
                }
            },
            navigationIcon = {
                if (screen != Screen.HOME) IconButton(onClick = { vm.go(if (screen == Screen.LOCATE && active != null) Screen.COUNT else Screen.HOME) }) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, "Atrás")
                }
            },
            actions = {
                if (screen == Screen.HOME) IconButton(onClick = { vm.go(Screen.SETTINGS) }) { Icon(Icons.Filled.Settings, "Ajustes") }
            },
        )
    }) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            when (screen) {
                Screen.HOME -> HomeScreen(vm)
                Screen.COUNT -> CountScreen(vm)
                Screen.LOCATE -> LocateScreen(vm)
                Screen.ENCODE -> EncodeScreen(vm)
                Screen.SETTINGS -> SettingsScreen(vm)
            }
        }
    }
}

@Composable
fun ReaderChip(s: ReaderStatus) {
    val (txt, color) = when (s) {
        is ReaderStatus.Connected -> ("● ${s.name}" + (s.battery?.let { "  ·  batería $it%" } ?: "")) to Color(0xFF1A7F37)
        ReaderStatus.Connecting -> "● Conectando lector…" to Color(0xFFB08800)
        ReaderStatus.Disconnected -> "● Lector desconectado" to Color.Gray
        is ReaderStatus.Error -> "● Error de lector" to Color(0xFFCF222E)
    }
    Row(horizontalArrangement = Arrangement.Center) { Text(txt, fontSize = 12.sp, color = color, modifier = Modifier.padding(top = 1.dp)) }
}
