package com.luo.apps

import android.app.ActivityManager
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
import android.os.Environment
import android.os.StatFs
import java.io.File
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

private val NetworkBg get() = LuoPalette.background
private val NetworkText get() = LuoPalette.text
private val NetworkMuted get() = LuoPalette.muted
private data class DeviceSnapshot(
    val connected: Boolean = false, val transport: String = "Unavailable", val validated: Boolean = false,
    val metered: Boolean = false, val down: Long = -1, val up: Long = -1, val battery: Int = -1,
    val batteryTemp: Float = 0f, val charging: Boolean = false, val ramUsed: Long = 0,
    val ramTotal: Long = 0, val thermal: String = "Unavailable", val cpuPercent: Float = -1f,
    val storageUsed: Long = 0L, val storageTotal: Long = 0L
)

class NetworkActivity : ComponentActivity() {
    private var previousCpuTicks: CpuTicks? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(background = NetworkBg, surface = LuoPalette.surface, primary = NetworkText)) {
                LuoNetworkScreen(onBack = { finish() }, snapshot = ::readSnapshot)
            }
        }
    }

    private fun readSnapshot(): DeviceSnapshot {
        // Every Android service is isolated: an unavailable sensor must never crash the whole screen.
        val connectivity = runCatching { getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager }.getOrNull()
        val network = runCatching { connectivity?.activeNetwork }.getOrNull()
        val caps = runCatching { if (network != null) connectivity?.getNetworkCapabilities(network) else null }.getOrNull()
        val transport = when {
            runCatching { caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true }.getOrDefault(false) -> "Wi-Fi"
            runCatching { caps?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true }.getOrDefault(false) -> "Mobile data"
            runCatching { caps?.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) == true }.getOrDefault(false) -> "Ethernet"
            runCatching { caps?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true }.getOrDefault(false) -> "VPN"
            network != null -> "Other network"
            else -> "Offline"
        }
        val battery = runCatching { registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) }.getOrNull()
        val level = battery?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = battery?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val temp = (battery?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0) / 10f
        val status = battery?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val memory = ActivityManager.MemoryInfo()
        val memoryAvailable = runCatching {
            (getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager)?.getMemoryInfo(memory)
            memory.totalMem >= 0L && memory.availMem >= 0L
        }.getOrDefault(false)
        val thermal = if (Build.VERSION.SDK_INT >= 29) runCatching {
            val power = getSystemService(Context.POWER_SERVICE) as? PowerManager
            when (power?.currentThermalStatus) {
                PowerManager.THERMAL_STATUS_NONE -> "Normal"
                PowerManager.THERMAL_STATUS_LIGHT -> "Light"
                PowerManager.THERMAL_STATUS_MODERATE -> "Moderate"
                PowerManager.THERMAL_STATUS_SEVERE -> "Severe"
                PowerManager.THERMAL_STATUS_CRITICAL -> "Critical"
                PowerManager.THERMAL_STATUS_EMERGENCY -> "Emergency"
                PowerManager.THERMAL_STATUS_SHUTDOWN -> "Shutdown risk"
                else -> "Unavailable"
            }
        }.getOrDefault("Unavailable") else "Not exposed"
        val total = if (memoryAvailable) memory.totalMem.coerceAtLeast(0) else 0L
        val used = if (memoryAvailable) (total - memory.availMem).coerceAtLeast(0) else 0L
        val cpuPercent = runCatching {
            val current = File("/proc/stat").bufferedReader().use { CpuUsageSampler.parse(it.readLine().orEmpty()) }
            val previous = previousCpuTicks
            previousCpuTicks = current
            if (previous != null && current != null) CpuUsageSampler.usagePercent(previous, current) ?: -1f else -1f
        }.getOrDefault(-1f)
        val storage = runCatching { StatFs(Environment.getDataDirectory().absolutePath) }.getOrNull()
        val storageTotal = storage?.totalBytes ?: 0L
        val storageUsed = if (storage != null) (storageTotal - storage.availableBytes).coerceAtLeast(0L) else 0L
        return DeviceSnapshot(
            connected = network != null, transport = transport,
            validated = runCatching { caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true }.getOrDefault(false),
            metered = runCatching { connectivity?.isActiveNetworkMetered == true }.getOrDefault(false),
            down = runCatching { TrafficStats.getTotalRxBytes() }.getOrDefault(-1),
            up = runCatching { TrafficStats.getTotalTxBytes() }.getOrDefault(-1),
            battery = if (level >= 0 && scale > 0) (level * 100 / scale).coerceIn(0, 100) else -1,
            batteryTemp = temp, charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL,
            ramUsed = used, ramTotal = total, thermal = thermal, cpuPercent = cpuPercent,
            storageUsed = storageUsed, storageTotal = storageTotal
        )
    }
}

@Composable
private fun LuoNetworkScreen(onBack: () -> Unit, snapshot: () -> DeviceSnapshot) {
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    var data by remember { mutableStateOf(DeviceSnapshot()) }
    var previousRx by remember { mutableLongStateOf(-1L) }
    var previousTx by remember { mutableLongStateOf(-1L) }
    var previousSampleAt by remember { mutableLongStateOf(0L) }
    var downSpeed by remember { mutableLongStateOf(-1L) }
    var upSpeed by remember { mutableLongStateOf(-1L) }
    var refreshing by remember { mutableStateOf(false) }
    var lastUpdated by remember { mutableStateOf("Waiting for first reading…") }

    suspend fun refresh() {
        if (refreshing) return
        refreshing = true
        try {
            // Android service calls and traffic counters must never block Compose's main thread.
            val next = withContext(Dispatchers.IO) {
                runCatching(snapshot).getOrDefault(DeviceSnapshot())
            }
            val now = SystemClock.elapsedRealtime()
            val elapsed = if (previousSampleAt > 0L) (now - previousSampleAt).coerceAtLeast(1L) else 0L
            downSpeed = calculateTrafficRate(next.down, previousRx, elapsed)
            upSpeed = calculateTrafficRate(next.up, previousTx, elapsed)
            previousRx = next.down
            previousTx = next.up
            previousSampleAt = now
            data = next
            lastUpdated = "Updated just now"
        } finally {
            refreshing = false
        }
    }

    LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            refresh()
            while (true) {
                delay(2000)
                refresh()
            }
        }
    }
    val ramPercent = if (data.ramTotal > 0) (data.ramUsed * 100 / data.ramTotal).toInt().coerceIn(0, 100) else 0
    LuoGlassBackdrop {
        LazyColumn(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(horizontal = 19.dp), contentPadding = PaddingValues(bottom = 30.dp)) {
            item {
                Row(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 22.dp), verticalAlignment = Alignment.CenterVertically) {
                    LuoGlassIconButton(onClick = onBack, icon = { Icon(Icons.Rounded.ArrowBack, "Back", tint = NetworkText) })
                    Column(Modifier.weight(1f).padding(start = 12.dp)) {
                        Text("LUO NETWORK", color = NetworkText, fontSize = 13.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
                        Text("Your device, at a glance", color = NetworkMuted, fontSize = 11.sp)
                    }
                    LuoGlassIconButton(onClick = { scope.launch { refresh() } }, icon = {
                        if (refreshing) CircularProgressIndicator(Modifier.size(17.dp), strokeWidth = 2.dp, color = NetworkText)
                        else Icon(Icons.Rounded.Refresh, "Refresh", tint = NetworkText)
                    })
                }
                LuoGlassPanel(Modifier.fillMaxWidth(), radius = 28.dp) {
                    Column(Modifier.padding(19.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(48.dp).background(LuoThemeColor(Color(0x1FFFFFFF)), RoundedCornerShape(17.dp)), contentAlignment = Alignment.Center) {
                                Icon(if (data.connected) Icons.Rounded.Wifi else Icons.Rounded.WifiOff, null, tint = if (data.validated) LuoThemeColor(Color(0xFF8FE7BD)) else NetworkMuted, modifier = Modifier.size(25.dp))
                            }
                            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                                Text(if (data.validated) "Internet connected" else if (data.connected) "Connected · Limited" else "You're offline", color = NetworkText, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                                Text(if (!data.connected) "No active network" else data.transport + if (data.metered) " · Metered" else " · Unmetered", color = NetworkMuted, fontSize = 11.sp)
                            }
                            Text(if (data.validated) "ONLINE" else if (data.connected) "LIMITED" else "OFFLINE", color = if (data.validated) LuoThemeColor(Color(0xFF8FE7BD)) else NetworkMuted, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                        }
                        Spacer(Modifier.height(20.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            SpeedTile("DOWNLOAD", downSpeed, Icons.Rounded.Download, Modifier.weight(1f))
                            SpeedTile("UPLOAD", upSpeed, Icons.Rounded.Upload, Modifier.weight(1f))
                        }
                        Text(lastUpdated, color = NetworkMuted.copy(alpha = .75f), fontSize = 9.sp, modifier = Modifier.padding(top = 12.dp))
                    }
                }
            }
            item { Text("DEVICE HEALTH", color = NetworkText, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.6.sp, modifier = Modifier.padding(top = 25.dp, bottom = 12.dp)) }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    MetricTile("BATTERY", if (data.battery >= 0) "${data.battery}%" else "—", if (data.battery < 0) "Status unavailable" else if (data.charging) "Charging" else "On battery", Icons.Rounded.BatteryChargingFull, Modifier.weight(1f))
                    MetricTile("TEMPERATURE", if (data.batteryTemp > 0) String.format(Locale.getDefault(), "%.1f°C", data.batteryTemp) else "—", "Battery sensor", Icons.Rounded.DeviceThermostat, Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 10.dp)) {
                    MetricTile("MEMORY", if (data.ramTotal > 0L) formatBytes(data.ramUsed) else "—", if (data.ramTotal > 0L) "$ramPercent% of " + formatBytes(data.ramTotal) else "Unavailable on this device", Icons.Rounded.Memory, Modifier.weight(1f))
                    MetricTile("THERMAL", data.thermal, "Android thermal status", Icons.Rounded.Thermostat, Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 10.dp)) {
                    MetricTile("CPU LOAD", if (data.cpuPercent >= 0f) String.format(Locale.getDefault(), "%.0f%%", data.cpuPercent) else "—", "System-wide · /proc/stat", Icons.Rounded.DeveloperBoard, Modifier.weight(1f))
                    val storagePercent = if (data.storageTotal > 0L) (data.storageUsed * 100L / data.storageTotal).toInt().coerceIn(0, 100) else -1
                    MetricTile("INTERNAL STORAGE", if (data.storageTotal > 0L) formatBytes(data.storageUsed) else "—", if (storagePercent >= 0) "$storagePercent% of " + formatBytes(data.storageTotal) else "Unavailable", Icons.Rounded.Storage, Modifier.weight(1f))
                }
            }
            item {
                LuoGlassPanel(Modifier.fillMaxWidth().padding(top = 19.dp), radius = 23.dp) {
                    Column(Modifier.padding(17.dp)) {
                        Text("NETWORK DIAGNOSTICS", color = NetworkText, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.4.sp)
                        DiagnosticRow("Transport", data.transport)
                        DiagnosticRow("Internet validation", if (data.validated) "Validated by Android" else "Not validated")
                        DiagnosticRow("Connection billing", if (data.metered) "Metered network" else "Unmetered network")
                        DiagnosticRow("Total received", formatBytes(data.down))
                        DiagnosticRow("Total sent", formatBytes(data.up))
                    }
                }
                Text("Readings are supplied by Android. Battery temperature is not CPU temperature; some devices hide thermal details.", color = NetworkMuted, fontSize = 10.sp, modifier = Modifier.padding(top = 11.dp, start = 4.dp, end = 4.dp))
            }
        }
    }
}

@Composable private fun SpeedTile(title: String, bytes: Long, icon: androidx.compose.ui.graphics.vector.ImageVector, modifier: Modifier = Modifier) {
    LuoGlassPanel(modifier, radius = 17.dp, subtle = true) {
        Column(Modifier.padding(13.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) { Icon(icon, null, tint = NetworkMuted, modifier = Modifier.size(16.dp)); Text(title, color = NetworkMuted, fontSize = 9.sp, modifier = Modifier.padding(start = 6.dp)) }
            Text(formatBytes(bytes) + "/s", color = NetworkText, fontSize = 18.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(top = 7.dp))
        }
    }
}
@Composable private fun MetricTile(title: String, value: String, detail: String, icon: androidx.compose.ui.graphics.vector.ImageVector, modifier: Modifier = Modifier) {
    LuoGlassPanel(modifier, radius = 18.dp, subtle = true) {
        Column(Modifier.padding(13.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) { Icon(icon, null, tint = NetworkMuted, modifier = Modifier.size(16.dp)); Text(title, color = NetworkMuted, fontSize = 9.sp, modifier = Modifier.padding(start = 6.dp)) }
            Text(value, color = NetworkText, fontSize = 17.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(top = 8.dp), maxLines = 1)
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
