package com.luo.apps

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.TrafficStats
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.app.ActivityManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import java.util.Locale

private val NetworkBg = Color(0xFF090B10)
private val NetworkText = Color(0xFFE9EDF4)
private val NetworkMuted = Color(0xFFA3ADBA)
private data class DeviceSnapshot(val connected: Boolean, val transport: String, val validated: Boolean, val metered: Boolean, val down: Long, val up: Long, val battery: Int, val batteryTemp: Float, val charging: Boolean, val ramUsed: Long, val ramTotal: Long, val thermal: String)

class NetworkActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { MaterialTheme(colorScheme = darkColorScheme(background = NetworkBg, surface = Color(0xFF171B22), primary = NetworkText)) { LuoNetworkScreen(onBack = { finish() }, snapshot = ::readSnapshot) } }
    }

    private fun readSnapshot(): DeviceSnapshot {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val network = cm.activeNetwork
        val caps = network?.let { cm.getNetworkCapabilities(it) }
        val transport = when {
            caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true -> "Wi-Fi"
            caps?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true -> "Mobile data"
            caps?.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) == true -> "Ethernet"
            caps?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true -> "VPN"
            else -> "Offline"
        }
        val battery = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = battery?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = battery?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val temp = (battery?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0) / 10f
        val status = battery?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val memory = ActivityManager.MemoryInfo()
        (getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(memory)
        val thermal = if (Build.VERSION.SDK_INT >= 29) {
            val power = getSystemService(Context.POWER_SERVICE) as PowerManager
            when (power.currentThermalStatus) {
                PowerManager.THERMAL_STATUS_NONE -> "Normal"
                PowerManager.THERMAL_STATUS_LIGHT -> "Light"
                PowerManager.THERMAL_STATUS_MODERATE -> "Moderate"
                PowerManager.THERMAL_STATUS_SEVERE -> "Severe"
                PowerManager.THERMAL_STATUS_CRITICAL -> "Critical"
                PowerManager.THERMAL_STATUS_EMERGENCY -> "Emergency"
                PowerManager.THERMAL_STATUS_SHUTDOWN -> "Shutdown risk"
                else -> "Unknown"
            }
        } else "Not exposed by Android"
        val used = (memory.totalMem - memory.availMem).coerceAtLeast(0)
        return DeviceSnapshot(network != null, transport, caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true,
            cm.isActiveNetworkMetered, TrafficStats.getTotalRxBytes(), TrafficStats.getTotalTxBytes(),
            if (level >= 0 && scale > 0) level * 100 / scale else -1, temp,
            status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL,
            used, memory.totalMem, thermal)
    }
}

@Composable
private fun LuoNetworkScreen(onBack: () -> Unit, snapshot: () -> DeviceSnapshot) {
    var data by remember { mutableStateOf(snapshot()) }
    var previousRx by remember { mutableLongStateOf(data.down) }
    var previousTx by remember { mutableLongStateOf(data.up) }
    var downSpeed by remember { mutableLongStateOf(0L) }
    var upSpeed by remember { mutableLongStateOf(0L) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(1000)
            val next = snapshot()
            downSpeed = if (previousRx >= 0 && next.down >= previousRx) next.down - previousRx else 0
            upSpeed = if (previousTx >= 0 && next.up >= previousTx) next.up - previousTx else 0
            previousRx = next.down; previousTx = next.up; data = next
        }
    }
    val ramPercent = if (data.ramTotal > 0) (data.ramUsed * 100 / data.ramTotal).toInt() else 0
    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xFF273243), NetworkBg, Color(0xFF08090C))))) {
        LazyColumn(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(horizontal = 20.dp), contentPadding = PaddingValues(bottom = 26.dp)) {
            item {
                Row(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 24.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onBack) { Icon(Icons.Rounded.ArrowBack, "Back", tint = NetworkText) }
                    Column(Modifier.weight(1f).padding(start = 8.dp)) {
                        Text("LUO NETWORK", color = NetworkText, fontSize = 13.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
                        Text("Connectivity & device intelligence", color = NetworkMuted, fontSize = 11.sp)
                    }
                    Icon(Icons.Rounded.Refresh, null, tint = NetworkMuted)
                }
                Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(26.dp), color = Color(0xAA171B22), border = BorderStroke(1.dp, Color(0x22FFFFFF))) {
                    Column(Modifier.padding(20.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(if (data.connected) Icons.Rounded.Wifi else Icons.Rounded.WifiOff, null, tint = if (data.validated) Color(0xFF8CE0B1) else NetworkMuted, modifier = Modifier.size(32.dp))
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(if (data.validated) "Internet connected" else if (data.connected) "Connected · Limited" else "You're offline", color = NetworkText, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                                Text(data.transport + if (data.metered) " · Metered" else " · Unmetered", color = NetworkMuted, fontSize = 11.sp)
                            }
                            Text(if (data.validated) "ONLINE" else "OFFLINE", color = if (data.validated) Color(0xFF8CE0B1) else NetworkMuted, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                        }
                        Spacer(Modifier.height(22.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            SpeedTile("DOWNLOAD", downSpeed, Icons.Rounded.Download, Modifier.weight(1f))
                            SpeedTile("UPLOAD", upSpeed, Icons.Rounded.Upload, Modifier.weight(1f))
                        }
                    }
                }
            }
            item { Text("DEVICE HEALTH", color = NetworkText, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.5.sp, modifier = Modifier.padding(top = 25.dp, bottom = 12.dp)) }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    MetricTile("BATTERY", if (data.battery >= 0) data.battery.toString() + "%" else "—", if (data.charging) "Charging" else "On battery", Icons.Rounded.BatteryChargingFull, Modifier.weight(1f))
                    MetricTile("TEMPERATURE", if (data.batteryTemp > 0) String.format(Locale.getDefault(), "%.1f°C", data.batteryTemp) else "—", "Battery sensor", Icons.Rounded.DeviceThermostat, Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 10.dp)) {
                    MetricTile("MEMORY", formatBytes(data.ramUsed), "$ramPercent% of " + formatBytes(data.ramTotal), Icons.Rounded.Memory, Modifier.weight(1f))
                    MetricTile("THERMAL", data.thermal, "Android thermal status", Icons.Rounded.Thermostat, Modifier.weight(1f))
                }
            }
            item {
                Surface(Modifier.fillMaxWidth().padding(top = 18.dp), shape = RoundedCornerShape(20.dp), color = Color(0x99171B22), border = BorderStroke(1.dp, Color(0x20FFFFFF))) {
                    Column(Modifier.padding(16.dp)) {
                        Text("NETWORK DIAGNOSTICS", color = NetworkText, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.3.sp)
                        DiagnosticRow("Transport", data.transport)
                        DiagnosticRow("Internet validation", if (data.validated) "Validated by Android" else "Not validated")
                        DiagnosticRow("Connection billing", if (data.metered) "Metered network" else "Unmetered network")
                        DiagnosticRow("Total received", formatBytes(data.down))
                        DiagnosticRow("Total sent", formatBytes(data.up))
                    }
                }
                Text("Live counters are device-wide estimates supplied by Android. Battery temperature is not CPU temperature; some devices do not expose thermal details.", color = NetworkMuted, fontSize = 10.sp, modifier = Modifier.padding(top = 10.dp, start = 4.dp, end = 4.dp))
            }
        }
    }
}

@Composable private fun SpeedTile(title: String, bytes: Long, icon: androidx.compose.ui.graphics.vector.ImageVector, modifier: Modifier = Modifier) {
    Surface(modifier, shape = RoundedCornerShape(17.dp), color = Color(0x1FFFFFFF)) {
        Column(Modifier.padding(13.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) { Icon(icon, null, tint = NetworkMuted, modifier = Modifier.size(16.dp)); Text(title, color = NetworkMuted, fontSize = 9.sp, modifier = Modifier.padding(start = 6.dp)) }
            Text(formatBytes(bytes) + "/s", color = NetworkText, fontSize = 18.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(top = 7.dp))
        }
    }
}
@Composable private fun MetricTile(title: String, value: String, detail: String, icon: androidx.compose.ui.graphics.vector.ImageVector, modifier: Modifier = Modifier) {
    Surface(modifier, shape = RoundedCornerShape(17.dp), color = Color(0x99171B22), border = BorderStroke(1.dp, Color(0x20FFFFFF))) {
        Column(Modifier.padding(13.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) { Icon(icon, null, tint = NetworkMuted, modifier = Modifier.size(16.dp)); Text(title, color = NetworkMuted, fontSize = 9.sp, modifier = Modifier.padding(start = 6.dp)) }
            Text(value, color = NetworkText, fontSize = 18.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(top = 8.dp), maxLines = 1)
            Text(detail, color = NetworkMuted, fontSize = 9.sp, modifier = Modifier.padding(top = 3.dp), maxLines = 1)
        }
    }
}
@Composable private fun DiagnosticRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = NetworkMuted, fontSize = 11.sp, modifier = Modifier.weight(1f))
        Text(value, color = NetworkText, fontSize = 11.sp, fontWeight = FontWeight.Medium)
    }
}
private fun formatBytes(bytes: Long): String {
    if (bytes < 0) return "—"
    if (bytes < 1024) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024) return String.format(Locale.getDefault(), "%.1f KB", kb)
    val mb = kb / 1024.0
    if (mb < 1024) return String.format(Locale.getDefault(), "%.1f MB", mb)
    return String.format(Locale.getDefault(), "%.2f GB", mb / 1024.0)
}
