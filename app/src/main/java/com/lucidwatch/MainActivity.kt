package com.lucidwatch

import android.Manifest
import android.app.Activity
import android.app.AlarmManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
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
import androidx.wear.compose.foundation.lazy.itemsIndexed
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
    var lastNightOnset by remember {
        mutableStateOf(RealityCheckScheduler.getLastSleepOnsetTime(context))
    }
    var lastNightRemCues by remember {
        mutableStateOf(RealityCheckScheduler.getLastNightRemCues(context))
    }
    var isRecording by remember { mutableStateOf(false) }
    var playingFile by remember { mutableStateOf<String?>(null) }
    var recordings by remember { mutableStateOf(audioManager.listRecordings()) }
    var micPermissionWasPreviouslyRequested by remember { mutableStateOf(false) }
    var sensorPermissionsPreviouslyRequested by remember { mutableStateOf(false) }

    fun refreshSummary() {
        sleepSummary = RealityCheckScheduler.getLastSleepSummary(context)
        lastNightOnset = RealityCheckScheduler.getLastSleepOnsetTime(context)
        lastNightRemCues = RealityCheckScheduler.getLastNightRemCues(context)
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

    val bgHrPermissionLauncher =
            rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted
                ->
                if (!granted) {
                    Toast.makeText(
                                    context,
                                    "Allow Heart Rate 'All the time' for overnight REM cues",
                                    Toast.LENGTH_LONG
                            )
                            .show()
                }
            }

    fun requestBackgroundHrIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val bgPerm = Manifest.permission.BODY_SENSORS_BACKGROUND
            val hasFg =
                    ContextCompat.checkSelfPermission(context, Manifest.permission.BODY_SENSORS) ==
                            PackageManager.PERMISSION_GRANTED
            val hasBg =
                    ContextCompat.checkSelfPermission(context, bgPerm) ==
                            PackageManager.PERMISSION_GRANTED
            if (hasFg && !hasBg) {
                bgHrPermissionLauncher.launch(bgPerm)
            }
        }
    }

    val sensorPermissionsLauncher =
            rememberLauncherForActivityResult(
                    ActivityResultContracts.RequestMultiplePermissions()
            ) { perms ->
                val activityGranted = perms[Manifest.permission.ACTIVITY_RECOGNITION] == true
                if (activityGranted) {
                    scope.launch { SleepStateService.registerPassiveSleepListener(context) }
                    requestBackgroundHrIfNeeded()
                } else {
                    handlePermissionDenied(
                            context = context,
                            permission = Manifest.permission.ACTIVITY_RECOGNITION,
                            wasPreviouslyRequested = sensorPermissionsPreviouslyRequested,
                            permissionLabel = "physical activity"
                    )
                }
            }

    fun syncPassiveListener(rc: Boolean, rem: Boolean) {
        val needed = buildList {
            add(Manifest.permission.ACTIVITY_RECOGNITION)
            add(Manifest.permission.BODY_SENSORS)
            if (Build.VERSION.SDK_INT >= 34) {
                add("android.permission.health.READ_HEART_RATE")
            }
        }
        val missing =
                needed.filter {
                    ContextCompat.checkSelfPermission(context, it) !=
                            PackageManager.PERMISSION_GRANTED
                }

        if (rc || rem) {
            if (missing.isEmpty()) {
                scope.launch { SleepStateService.registerPassiveSleepListener(context) }
                if (rem) requestBackgroundHrIfNeeded()
            } else {
                val reqPrefs =
                        context.getSharedPreferences("permission_requests", Context.MODE_PRIVATE)
                sensorPermissionsPreviouslyRequested =
                        reqPrefs.getBoolean("requested_sensors", false)
                reqPrefs.edit().putBoolean("requested_sensors", true).apply()
                sensorPermissionsLauncher.launch(missing.toTypedArray())
            }
        } else {
            scope.launch { SleepStateService.unregisterPassiveSleepListener(context) }
        }
    }

    // Auto-sync listener and check READ_HEART_RATE_IN_BACKGROUND on app open
    LaunchedEffect(Unit) {
        if (rcEnabled || autoRemEnabled) {
            syncPassiveListener(rcEnabled, autoRemEnabled)
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                refreshSummary()
                dailyCheckCount = RealityCheckScheduler.getDailyCheckCount(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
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
                                    val reqPrefs =
                                            context.getSharedPreferences(
                                                    "permission_requests",
                                                    Context.MODE_PRIVATE
                                            )
                                    micPermissionWasPreviouslyRequested =
                                            reqPrefs.getBoolean("requested_mic", false)
                                    reqPrefs.edit().putBoolean("requested_mic", true).apply()
                                    micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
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
                ToggleChip(
                        checked = autoRemEnabled,
                        onCheckedChange = { active ->
                            if (active && !ensureExactAlarmPermission(context)) return@ToggleChip
                            autoRemEnabled = active
                            RealityCheckScheduler.setAutoRemEnabled(context, active)
                            syncPassiveListener(rcEnabled, active)
                            refreshSummary()
                            if (active) {
                                Toast.makeText(
                                                context,
                                                "Biometric REM cues enabled",
                                                Toast.LENGTH_SHORT
                                        )
                                        .show()
                            }
                        },
                        label = { Text("Overnight REM cues") },
                        secondaryLabel = { Text("Biometric HR + stillness") },
                        toggleControl = { Switch(checked = autoRemEnabled) },
                        modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(8.dp))
            }
            // --- LAST NIGHT REM ALARMS CARDS ---
            item {
                Text(
                        text =
                                if (lastNightOnset != null) "Last night (sleep $lastNightOnset)"
                                else "Last night REM cues",
                        style = MaterialTheme.typography.caption1,
                        color = Color(0xFFCE93D8),
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center
                )
                Spacer(modifier = Modifier.height(4.dp))
            }
            if (lastNightRemCues.isEmpty()) {
                item {
                    Card(
                            onClick = { refreshSummary() },
                            backgroundPainter =
                                    CardDefaults.cardBackgroundPainter(
                                            startBackgroundColor = Color(0xFF1A1625),
                                            endBackgroundColor = Color(0xFF1A1625)
                                    ),
                            modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                                text =
                                        if (lastNightOnset == null) "No sleep recorded yet"
                                        else "0 REM cues triggered",
                                style = MaterialTheme.typography.caption2,
                                color = Color(0xFFB0BEC5),
                                textAlign = TextAlign.Center,
                                modifier = Modifier.fillMaxWidth()
                        )
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                }
            } else {
                itemsIndexed(lastNightRemCues) { index, cueTime ->
                    TitleCard(
                            onClick = { refreshSummary() },
                            title = {
                                Text(
                                        text = "REM Cue #${index + 1}",
                                        color = Color(0xFFE1BEE7),
                                        fontWeight = FontWeight.Bold
                                )
                            },
                            time = {
                                Text(
                                        text = cueTime,
                                        color = Color.White,
                                        fontWeight = FontWeight.Bold
                                )
                            },
                            backgroundPainter =
                                    CardDefaults.cardBackgroundPainter(
                                            startBackgroundColor = Color(0xFF2A1B3D),
                                            endBackgroundColor = Color(0xFF1A1625)
                                    ),
                            modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                                text = "HR surge + stillness detected",
                                style = MaterialTheme.typography.caption3,
                                color = Color(0xFFB0BEC5)
                        )
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                }
            }
            // Daytime reality checks summary card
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
