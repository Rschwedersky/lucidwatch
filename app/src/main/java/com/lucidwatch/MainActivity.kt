package com.lucidwatch

import android.Manifest
import android.app.Activity
import android.app.AlarmManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.util.Log
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.material.*
import java.io.File
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { MaterialTheme { LucidWatchApp() } }
    }
}

@Composable
fun LucidWatchApp() {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val audioManager = remember { DreamAudioManager(context) }
    val powerManager = remember { context.getSystemService(Context.POWER_SERVICE) as PowerManager }
    val preferences = remember { context.getSharedPreferences("lucid_prefs", Context.MODE_PRIVATE) }

    var rcEnabled by remember {
        mutableStateOf(RealityCheckScheduler.isRealityCheckEnabled(context))
    }
    var dailyCheckCount by remember {
        mutableIntStateOf(RealityCheckScheduler.getDailyCheckCount(context))
    }
    var autoRemEnabled by remember {
        mutableStateOf(RealityCheckScheduler.isAutoRemEnabled(context))
    }
    var sleepSummary by remember {
        mutableStateOf(RealityCheckScheduler.getLastSleepSummary(context))
    }
    var isRecording by remember { mutableStateOf(false) }
    var playingFile by remember { mutableStateOf<String?>(null) }
    var recordings by remember { mutableStateOf(audioManager.listRecordings()) }
    var micPermissionWasPreviouslyRequested by remember { mutableStateOf(false) }
    var activityPermissionWasPreviouslyRequested by remember { mutableStateOf(false) }
    var vibrationTestStatus by remember { mutableStateOf("Tap to test vibration") }
    var batteryOptimizationIgnored by remember {
        mutableStateOf(powerManager.isIgnoringBatteryOptimizations(context.packageName))
    }
    var showBackgroundGuidance by remember {
        mutableStateOf(
                !batteryOptimizationIgnored &&
                        !preferences.getBoolean("background_guidance_seen", false)
        )
    }

    fun refreshSummary() {
        sleepSummary = RealityCheckScheduler.getLastSleepSummary(context)
    }

    fun dismissBackgroundGuidance() {
        preferences.edit().putBoolean("background_guidance_seen", true).apply()
        showBackgroundGuidance = false
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                refreshSummary()
                dailyCheckCount = RealityCheckScheduler.getDailyCheckCount(context)
                batteryOptimizationIgnored =
                        powerManager.isIgnoringBatteryOptimizations(context.packageName)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val micPermissionLauncher =
            rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted
                ->
                if (granted) {
                    audioManager.startRecording()
                    isRecording = true
                } else {
                    handlePermissionDenied(
                            context = context,
                            permission = Manifest.permission.RECORD_AUDIO,
                            wasPreviouslyRequested = micPermissionWasPreviouslyRequested,
                            permissionLabel = "microfone"
                    )
                }
            }

    val activityPermissionLauncher =
            rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted
                ->
                if (granted) {
                    scope.launch { SleepStateService.registerPassiveSleepListener(context) }
                } else {
                    handlePermissionDenied(
                            context = context,
                            permission = Manifest.permission.ACTIVITY_RECOGNITION,
                            wasPreviouslyRequested = activityPermissionWasPreviouslyRequested,
                            permissionLabel = "physical activity"
                    )
                }
            }

    fun requestRuntimePermission(permission: String) {
        val reqPrefs = context.getSharedPreferences("permission_requests", Context.MODE_PRIVATE)
        val key = "requested_" + permission.replace('.', '_')
        val wasPreviouslyRequested = reqPrefs.getBoolean(key, false)
        reqPrefs.edit().putBoolean(key, true).apply()

        when (permission) {
            Manifest.permission.RECORD_AUDIO -> {
                micPermissionWasPreviouslyRequested = wasPreviouslyRequested
                micPermissionLauncher.launch(permission)
            }
            Manifest.permission.ACTIVITY_RECOGNITION -> {
                activityPermissionWasPreviouslyRequested = wasPreviouslyRequested
                activityPermissionLauncher.launch(permission)
            }
        }
    }

    fun syncPassiveListener(rc: Boolean, rem: Boolean) {
        val hasPerm =
                ContextCompat.checkSelfPermission(
                        context,
                        Manifest.permission.ACTIVITY_RECOGNITION
                ) == PackageManager.PERMISSION_GRANTED

        if (rc || rem) {
            if (hasPerm) {
                scope.launch { SleepStateService.registerPassiveSleepListener(context) }
            } else {
                requestRuntimePermission(Manifest.permission.ACTIVITY_RECOGNITION)
            }
        } else {
            scope.launch { SleepStateService.unregisterPassiveSleepListener(context) }
        }
    }

    Scaffold(timeText = { TimeText() }, modifier = Modifier.background(Color.Black)) {
        ScalingLazyColumn(
                modifier = Modifier.fillMaxSize().background(Color.Black),
                horizontalAlignment = Alignment.CenterHorizontally,
                contentPadding =
                        PaddingValues(top = 28.dp, bottom = 40.dp, start = 12.dp, end = 12.dp)
        ) {
            item {
                Text(
                        text = "LucidWatch",
                        style = MaterialTheme.typography.title3,
                        color = Color(0xFF90CAF9),
                        fontWeight = FontWeight.Bold
                )
                Spacer(modifier = Modifier.height(8.dp))
            }

            item {
                Chip(
                        onClick = {
                            if (isRecording) {
                                audioManager.stopRecording()
                                isRecording = false
                                recordings = audioManager.listRecordings()
                                Toast.makeText(context, "Dream saved", Toast.LENGTH_SHORT).show()
                            } else {
                                val hasPerm =
                                        ContextCompat.checkSelfPermission(
                                                context,
                                                Manifest.permission.RECORD_AUDIO
                                        ) == PackageManager.PERMISSION_GRANTED
                                if (hasPerm) {
                                    audioManager.startRecording()
                                    isRecording = true
                                } else {
                                    requestRuntimePermission(Manifest.permission.RECORD_AUDIO)
                                }
                            }
                        },
                        label = { Text(if (isRecording) "Stop recording" else "Record a dream") },
                        secondaryLabel = {
                            Text(if (isRecording) "Recording audio…" else "Tap after waking")
                        },
                        colors =
                                ChipDefaults.chipColors(
                                        backgroundColor =
                                                if (isRecording) Color(0xFFB71C1C)
                                                else Color(0xFF1E88E5)
                                ),
                        modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(6.dp))
            }

            item {
                ToggleChip(
                        checked = rcEnabled,
                        onCheckedChange = { checked ->
                            if (checked && !ensureExactAlarmPermission(context)) return@ToggleChip
                            rcEnabled = checked
                            RealityCheckScheduler.setRealityCheckEnabled(context, checked)
                            syncPassiveListener(checked, autoRemEnabled)
                            refreshSummary()
                        },
                        label = { Text("Reality Checks") },
                        secondaryLabel = { Text("$dailyCheckCount/day after waking") },
                        toggleControl = { Switch(checked = rcEnabled) },
                        modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(6.dp))
            }
            // Stepper control to adjust daily reality checks (- / +)
            item {
                Card(
                        onClick = {},
                        enabled = false,
                        backgroundPainter =
                                CardDefaults.cardBackgroundPainter(
                                        startBackgroundColor = Color(0xFF1C222D),
                                        endBackgroundColor = Color(0xFF1C222D)
                                ),
                        modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        CompactButton(
                                onClick = {
                                    if (dailyCheckCount > 1) {
                                        if (rcEnabled && !ensureExactAlarmPermission(context))
                                                return@CompactButton
                                        val updated = dailyCheckCount - 1
                                        dailyCheckCount = updated
                                        RealityCheckScheduler.setDailyCheckCount(context, updated)
                                        refreshSummary()
                                    }
                                },
                                enabled = dailyCheckCount > 1,
                                colors =
                                        ButtonDefaults.buttonColors(
                                                backgroundColor = Color(0xFF2C3545)
                                        )
                        ) {
                            Text(
                                    text = "−",
                                    style = MaterialTheme.typography.title3,
                                    fontWeight = FontWeight.Bold
                            )
                        }
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                    text = "$dailyCheckCount checks",
                                    style = MaterialTheme.typography.body2,
                                    fontWeight = FontWeight.Bold,
                                    color = Color.White
                            )
                            Text(
                                    text = "per waking day",
                                    style = MaterialTheme.typography.caption3,
                                    color = Color(0xFF90A4AE)
                            )
                        }
                        CompactButton(
                                onClick = {
                                    if (dailyCheckCount < 24) {
                                        if (rcEnabled && !ensureExactAlarmPermission(context))
                                                return@CompactButton
                                        val updated = dailyCheckCount + 1
                                        dailyCheckCount = updated
                                        RealityCheckScheduler.setDailyCheckCount(context, updated)
                                        refreshSummary()
                                    }
                                },
                                enabled = dailyCheckCount < 24,
                                colors =
                                        ButtonDefaults.buttonColors(
                                                backgroundColor = Color(0xFF2C3545)
                                        )
                        ) {
                            Text(
                                    text = "+",
                                    style = MaterialTheme.typography.title3,
                                    fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
                Spacer(modifier = Modifier.height(6.dp))
            }
            item {
                Chip(
                        onClick = {
                            Log.d("LucidWatch", "TEST VIBRATION BUTTON PRESSED")
                            try {
                                AlarmVibration.realityCheck(context)
                                vibrationTestStatus = "Vibration command sent"
                            } catch (e: Exception) {
                                vibrationTestStatus = "Error: ${e.message}"
                                Log.e("LucidWatch", "Test vibration failed", e)
                            }
                        },
                        label = { Text("TEST VIBRATION") },
                        secondaryLabel = { Text(vibrationTestStatus) },
                        colors = ChipDefaults.chipColors(backgroundColor = Color(0xFF1565C0)),
                        modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(6.dp))
            }
            item {
                ToggleChip(
                        checked = autoRemEnabled,
                        onCheckedChange = { active ->
                            if (active && !ensureExactAlarmPermission(context)) return@ToggleChip
                            autoRemEnabled = active
                            RealityCheckScheduler.setAutoRemEnabled(context, active)
                            syncPassiveListener(rcEnabled, active)
                            refreshSummary()
                            if (active) {
                                Toast.makeText(context, "Sleep cues enabled", Toast.LENGTH_SHORT)
                                        .show()
                            }
                        },
                        label = { Text("Overnight cues") },
                        secondaryLabel = { Text("Schedule after sleep starts") },
                        toggleControl = { Switch(checked = autoRemEnabled) },
                        modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(6.dp))
            }
            item {
                Card(
                        onClick = { refreshSummary() },
                        backgroundPainter =
                                CardDefaults.cardBackgroundPainter(
                                        startBackgroundColor = Color(0xFF151922),
                                        endBackgroundColor = Color(0xFF151922)
                                ),
                        modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                            text = sleepSummary,
                            style = MaterialTheme.typography.caption2,
                            color = Color(0xFFB0BEC5),
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth()
                    )
                }
                Spacer(modifier = Modifier.height(10.dp))
            }
            item {
                Text(
                        text = "Dream journal (${recordings.size})",
                        style = MaterialTheme.typography.caption1,
                        color = Color.LightGray,
                        textAlign = TextAlign.Center
                )
                Spacer(modifier = Modifier.height(4.dp))
            }
            items(recordings) { file: File ->
                val isThisPlaying = playingFile == file.name
                CompactChip(
                        onClick = {
                            if (isThisPlaying) {
                                audioManager.stopPlayback()
                                playingFile = null
                            } else {
                                playingFile = file.name
                                audioManager.playRecording(file) { playingFile = null }
                            }
                        },
                        label = {
                            Text(
                                    text =
                                            (if (isThisPlaying) "⏹ " else "▶ ") +
                                                    file.nameWithoutExtension,
                                    maxLines = 1
                            )
                        },
                        modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}

private fun handlePermissionDenied(
        context: Context,
        permission: String,
        wasPreviouslyRequested: Boolean,
        permissionLabel: String
) {
    val activity = context as? Activity
    val shouldShowRationale = activity?.shouldShowRequestPermissionRationale(permission) == true
    if (wasPreviouslyRequested && !shouldShowRationale) {
        Toast.makeText(
                        context,
                        "$permissionLabel permission is blocked. Enable it in LucidWatch settings.",
                        Toast.LENGTH_LONG
                )
                .show()
        val settingsIntent =
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                    data = Uri.fromParts("package", context.packageName, null)
                    if (activity == null) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
        context.startActivity(settingsIntent)
    } else {
        Toast.makeText(
                        context,
                        "$permissionLabel permission is needed for this feature.",
                        Toast.LENGTH_LONG
                )
                .show()
    }
}

private fun ensureExactAlarmPermission(context: Context): Boolean {
    val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
    if (!alarmManager.canScheduleExactAlarms()) {
        Toast.makeText(context, "Enable Alarms and reminders for LucidWatch", Toast.LENGTH_LONG)
                .show()
        context.startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM))
        return false
    }
    return true
}
