package com.scrollmeter

import android.app.AppOpsManager
import android.app.usage.UsageStats
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import java.text.SimpleDateFormat
import java.util.*

data class AppUsage(val label: String, val packageName: String, val millis: Long, val scrolls: Long)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { ScrollMeterScreen() }
    }
}

@Composable
fun ScrollMeterScreen() {
    val context = LocalContext.current
    var range by remember { mutableStateOf("Today") }
    var refresh by remember { mutableIntStateOf(0) }
    val usageAllowed = remember(refresh) { hasUsageAccess(context) }
    val accessibilityEnabled = remember(refresh) { isAccessibilityServiceEnabled(context) }
    val stats = remember(range, refresh, usageAllowed) {
        if (usageAllowed) readUsage(context, range) else emptyList()
    }
    val total = stats.sumOf { it.millis }
    val scrollTotal = stats.sumOf { it.scrolls }

    MaterialTheme(colorScheme = darkColorScheme(primary = Color(0xFF63D8E8), secondary = Color(0xFFB78CFF), background = Color(0xFF0B1020), surface = Color(0xFF151C30))) {
        Scaffold { padding ->
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(padding).padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                item {
                    Text("ScrollMeter", style = MaterialTheme.typography.headlineLarge)
                    Text("Social media usage & scrolling tracker", style = MaterialTheme.typography.bodyMedium)
                }
                item {
                    Card {
                        Column(Modifier.padding(18.dp)) {
                            Text("$range screen time", style = MaterialTheme.typography.titleMedium)
                            Text(formatDuration(total), style = MaterialTheme.typography.headlineLarge)
                            Spacer(Modifier.height(8.dp))
                            Text("$scrollTotal scroll events recorded", style = MaterialTheme.typography.titleMedium)
                            Text("Scroll events are not the same as unique reels or videos viewed.")
                        }
                    }
                }
                item {
                    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                        listOf("Today", "7 days", "30 days").forEachIndexed { index, value ->
                            SegmentedButton(
                                selected = range == value,
                                onClick = { range = value },
                                shape = SegmentedButtonDefaults.itemShape(index, 3)
                            ) { Text(value) }
                        }
                    }
                }
                item {
                    Text("Permissions", style = MaterialTheme.typography.titleLarge)
                    PermissionRow("Usage access", usageAllowed, "Grant usage access") {
                        context.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
                    }
                    PermissionRow("Accessibility tracking", accessibilityEnabled, "Enable scroll tracking") {
                        context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                    }
                    Text(
                        "Why these permissions are needed:\n• Usage Access reads foreground time for Facebook, Facebook Lite, Instagram and YouTube.\n• Accessibility detects scroll events and displays the small floating timer/counter while one of those apps is open.\n\nThe service filters events by those four package names and reads limited accessibility metadata such as scroll deltas and view identifiers to estimate vertical scroll movements. It does not read visible text, messages, passwords or typed text. Because Android does not expose a passive global touch-release signal to this service, totals are estimates and may not equal deliberate finger swipes. Data stays on this phone.",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Text(
                        if (accessibilityEnabled) "Floating bubbles should appear when you open a tracked app." else "Enable Accessibility tracking to activate the floating bubbles.",
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
                item { Text("App breakdown", style = MaterialTheme.typography.titleLarge) }
                if (stats.isEmpty()) {
                    item { Text(if (!usageAllowed) "Grant Usage Access to see app time." else "No usage data for this period yet.") }
                } else {
                    items(stats) { item ->
                        Card {
                            Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                                Column(Modifier.weight(1f)) {
                                    Text(item.label, style = MaterialTheme.typography.titleMedium)
                                    Text("${item.scrolls} scroll events", style = MaterialTheme.typography.bodySmall)
                                }
                                Text(formatDuration(item.millis), style = MaterialTheme.typography.titleMedium)
                            }
                        }
                    }
                }
                item {
                    OutlinedButton(onClick = { refresh++ }, modifier = Modifier.fillMaxWidth()) {
                        Text("Refresh")
                    }
                }
                item {
                    Text("Important: Android provides foreground app duration. The accessibility service estimates vertical scroll movements from accessibility event deltas. It cannot prove that each movement came from a deliberate finger swipe, and some app screens may not emit scroll events.", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

@Composable
private fun PermissionRow(title: String, enabled: Boolean, action: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(if (enabled) "Enabled" else "Not enabled", style = MaterialTheme.typography.bodySmall)
        }
        if (!enabled) TextButton(onClick = onClick) { Text(action) }
    }
}

fun hasUsageAccess(context: Context): Boolean {
    val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
    val mode = appOps.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, android.os.Process.myUid(), context.packageName)
    return mode == AppOpsManager.MODE_ALLOWED
}

fun isAccessibilityServiceEnabled(context: Context): Boolean {
    val expected = "${context.packageName}/${ScrollAccessibilityService::class.java.name}"
    val enabled = Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
    return enabled.split(':').any { it.equals(expected, ignoreCase = true) }
}

fun readUsage(context: Context, range: String): List<AppUsage> {
    val now = System.currentTimeMillis()
    val cal = Calendar.getInstance().apply { timeInMillis = now }
    when (range) {
        "7 days" -> cal.add(Calendar.DAY_OF_YEAR, -7)
        "30 days" -> cal.add(Calendar.DAY_OF_YEAR, -30)
        else -> { cal.set(Calendar.HOUR_OF_DAY, 0); cal.set(Calendar.MINUTE, 0); cal.set(Calendar.SECOND, 0); cal.set(Calendar.MILLISECOND, 0) }
    }
    val start = cal.timeInMillis
    val manager = context.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
    val queried = manager.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, start, now) ?: emptyList()
    val packages = mapOf(
        "com.facebook.katana" to "Facebook",
        "com.facebook.lite" to "Facebook Lite",
        "com.instagram.android" to "Instagram",
        "com.google.android.youtube" to "YouTube"
    )
    val totals = queried.filter { packages.containsKey(it.packageName) }
        .groupBy { it.packageName }
        .map { (pkg, entries) -> AppUsage(packages[pkg]!!, pkg, entries.sumOf { it.totalTimeInForeground }, ScrollCounter.total(context, pkg, start, now)) }
    return packages.mapNotNull { (pkg, label) -> totals.find { it.packageName == pkg } ?: if (ScrollCounter.total(context, pkg, start, now) > 0) AppUsage(label, pkg, 0, ScrollCounter.total(context, pkg, start, now)) else null }
        .sortedByDescending { it.millis }
}

fun formatDuration(ms: Long): String {
    val minutes = ms / 60000
    val hours = minutes / 60
    return if (hours > 0) "${hours}h ${minutes % 60}m" else "${minutes}m"
}
