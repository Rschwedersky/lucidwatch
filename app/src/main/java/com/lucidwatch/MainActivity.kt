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
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.foundation.lazy.itemsIndexed
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material3.*
import com.lucidwatch.ui.theme.*
import java.io.File
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { LucidWatchTheme { LucidWatchApp() } }
    }
}

@Composable
fun LucidWatchApp() {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val audioManager = remember { DreamAudioManager(context) }
    val pagerState = rememberPagerState(pageCount = { 3 })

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
    var pendingDeleteFile by remember { mutableStateOf<File?>(null) }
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
                            permissionLabel = "microphone"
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
                val activityGranted =
                        ContextCompat.checkSelfPermission(
                                context,
                                Manifest.permission.ACTIVITY_RECOGNITION
                        ) == PackageManager.PERMISSION_GRANTED

                if (activityGranted) {
                    scope.launch { SleepStateService.registerPassiveSleepListener(context) }
                    if (autoRemEnabled) requestBackgroundHrIfNeeded()
                } else {
                    Toast.makeText(
                                    context,
                                    "Allow Physical Activity & Sensors in Watch Settings for REM cues",
                                    Toast.LENGTH_LONG
                            )
                            .show()
                }
            }

    fun syncPassiveListener(rc: Boolean, rem: Boolean) {
        if (!rc && !rem) {
            scope.launch { SleepStateService.unregisterPassiveSleepListener(context) }
            return
        }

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

        if (missing.isEmpty()) {
            scope.launch { SleepStateService.registerPassiveSleepListener(context) }
            if (rem) requestBackgroundHrIfNeeded()
        } else {
            sensorPermissionsLauncher.launch(missing.toTypedArray())
        }
    }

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

    fun toggleRecording() {
        if (isRecording) {
            audioManager.stopRecording()
            isRecording = false
            recordings = audioManager.listRecordings()
            Toast.makeText(context, "Dream saved", Toast.LENGTH_SHORT).show()
        } else {
            val hasPerm =
                    ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                            PackageManager.PERMISSION_GRANTED
            if (hasPerm) {
                audioManager.startRecording()
                isRecording = true
            } else {
                val reqPrefs =
                        context.getSharedPreferences("permission_requests", Context.MODE_PRIVATE)
                micPermissionWasPreviouslyRequested = reqPrefs.getBoolean("requested_mic", false)
                reqPrefs.edit().putBoolean("requested_mic", true).apply()
                micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
            }
        }
    }

    AppScaffold(timeText = { TimeText() }, modifier = Modifier.background(ObsidianBlack)) {
        Box(modifier = Modifier.fillMaxSize().background(ObsidianBlack)) {
            HorizontalPager(state = pagerState, modifier = Modifier.fillMaxSize()) { page ->
                when (page) {
                    // ==========================================
                    // TAB 1: REALITY CHECKS & DAYTIME TIMES
                    // ==========================================
                    0 -> {
                        val rcListState = rememberScalingLazyListState()
                        ScreenScaffold(
                                scrollState = rcListState,
                                contentPadding =
                                        PaddingValues(
                                                top = 28.dp,
                                                bottom = 36.dp,
                                                start = 12.dp,
                                                end = 12.dp
                                        )
                        ) { contentPadding ->
                            ScalingLazyColumn(
                                    state = rcListState,
                                    modifier = Modifier.fillMaxSize().background(ObsidianBlack),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    contentPadding = contentPadding
                            ) {
                                item {
                                    Icon(
                                            imageVector = Icons.Rounded.Visibility,
                                            contentDescription = "Reality Checks",
                                            tint = if (rcEnabled) MustardGold else PlatinumGray,
                                            modifier = Modifier.size(22.dp)
                                    )
                                    Spacer(modifier = Modifier.height(8.dp))
                                }
                                // Reality Checks Switch
                                item {
                                    SwitchButton(
                                            checked = rcEnabled,
                                            onCheckedChange = { checked ->
                                                if (checked && !ensureExactAlarmPermission(context))
                                                        return@SwitchButton
                                                rcEnabled = checked
                                                RealityCheckScheduler.setRealityCheckEnabled(
                                                        context,
                                                        checked
                                                )
                                                syncPassiveListener(checked, autoRemEnabled)
                                                refreshSummary()
                                            },
                                            label = {
                                                Text(
                                                        text = "Reality Checks",
                                                        fontWeight = FontWeight.Medium
                                                )
                                            },
                                            secondaryLabel = {
                                                Text("$dailyCheckCount/day after waking")
                                            },
                                            colors =
                                                    SwitchButtonDefaults.switchButtonColors(
                                                            checkedContainerColor = VelvetGraphite,
                                                            checkedContentColor = PearlWhite,
                                                            checkedSecondaryContentColor =
                                                                    MustardGold,
                                                            checkedThumbColor = MustardGold,
                                                            checkedTrackColor = SatinGraphite,
                                                            uncheckedContainerColor =
                                                                    VelvetGraphite,
                                                            uncheckedContentColor = PearlWhite,
                                                            uncheckedSecondaryContentColor =
                                                                    PlatinumGray,
                                                            uncheckedThumbColor = PlatinumGray,
                                                            uncheckedTrackColor = ObsidianBlack
                                                    ),
                                            modifier =
                                                    Modifier.fillMaxWidth()
                                                            .border(
                                                                    width = 1.dp,
                                                                    color =
                                                                            if (rcEnabled)
                                                                                    MustardGold
                                                                                            .copy(
                                                                                                    alpha =
                                                                                                            0.45f
                                                                                            )
                                                                            else DarkTitanium,
                                                                    shape =
                                                                            RoundedCornerShape(
                                                                                    26.dp
                                                                            )
                                                            )
                                    )
                                    Spacer(modifier = Modifier.height(6.dp))
                                }
                                // Daily Check Count Stepper
                                item {
                                    Card(
                                            onClick = {},
                                            enabled = false,
                                            colors =
                                                    CardDefaults.cardColors(
                                                            containerColor = VelvetGraphite
                                                    ),
                                            border = BorderStroke(1.dp, DarkTitanium),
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
                                                            if (rcEnabled &&
                                                                            !ensureExactAlarmPermission(
                                                                                    context
                                                                            )
                                                            )
                                                                    return@CompactButton
                                                            val updated = dailyCheckCount - 1
                                                            dailyCheckCount = updated
                                                            RealityCheckScheduler
                                                                    .setDailyCheckCount(
                                                                            context,
                                                                            updated
                                                                    )
                                                            refreshSummary()
                                                        }
                                                    },
                                                    enabled = dailyCheckCount > 1,
                                                    colors =
                                                            ButtonDefaults.buttonColors(
                                                                    containerColor = SatinGraphite,
                                                                    contentColor = PearlWhite,
                                                                    disabledContainerColor =
                                                                            ObsidianBlack,
                                                                    disabledContentColor =
                                                                            DarkTitanium
                                                            )
                                            ) { Text("−", fontWeight = FontWeight.Bold) }
                                            Column(
                                                    horizontalAlignment =
                                                            Alignment.CenterHorizontally
                                            ) {
                                                Text(
                                                        text = "$dailyCheckCount checks",
                                                        style = MaterialTheme.typography.bodyMedium,
                                                        fontWeight = FontWeight.Bold,
                                                        color = PearlWhite
                                                )
                                                Text(
                                                        text = "per waking day",
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = PlatinumGray
                                                )
                                            }
                                            CompactButton(
                                                    onClick = {
                                                        if (dailyCheckCount < 24) {
                                                            if (rcEnabled &&
                                                                            !ensureExactAlarmPermission(
                                                                                    context
                                                                            )
                                                            )
                                                                    return@CompactButton
                                                            val updated = dailyCheckCount + 1
                                                            dailyCheckCount = updated
                                                            RealityCheckScheduler
                                                                    .setDailyCheckCount(
                                                                            context,
                                                                            updated
                                                                    )
                                                            refreshSummary()
                                                        }
                                                    },
                                                    enabled = dailyCheckCount < 24,
                                                    colors =
                                                            ButtonDefaults.buttonColors(
                                                                    containerColor = SatinGraphite,
                                                                    contentColor = PearlWhite,
                                                                    disabledContainerColor =
                                                                            ObsidianBlack,
                                                                    disabledContentColor =
                                                                            DarkTitanium
                                                            )
                                            ) { Text("+", fontWeight = FontWeight.Bold) }
                                        }
                                    }
                                    Spacer(modifier = Modifier.height(8.dp))
                                }
                                // Reality Check Times Summary Card
                                item {
                                    Card(
                                            onClick = { refreshSummary() },
                                            colors =
                                                    CardDefaults.cardColors(
                                                            containerColor = VelvetGraphite
                                                    ),
                                            border =
                                                    BorderStroke(
                                                            1.dp,
                                                            if (rcEnabled)
                                                                    MustardGold.copy(alpha = 0.25f)
                                                            else DarkTitanium
                                                    ),
                                            modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Text(
                                                text = sleepSummary,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = PearlWhite,
                                                textAlign = TextAlign.Center,
                                                modifier = Modifier.fillMaxWidth()
                                        )
                                    }
                                }
                            }
                        }
                    }
                    // ==========================================
                    // TAB 2: OVERNIGHT REM CUES & LAST NIGHT TIMES
                    // ==========================================
                    1 -> {
                        val remListState = rememberScalingLazyListState()
                        ScreenScaffold(
                                scrollState = remListState,
                                contentPadding =
                                        PaddingValues(
                                                top = 28.dp,
                                                bottom = 36.dp,
                                                start = 12.dp,
                                                end = 12.dp
                                        )
                        ) { contentPadding ->
                            ScalingLazyColumn(
                                    state = remListState,
                                    modifier = Modifier.fillMaxSize().background(ObsidianBlack),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    contentPadding = contentPadding
                            ) {
                                item {
                                    Icon(
                                            imageVector = Icons.Rounded.Bedtime,
                                            contentDescription = "Overnight REM",
                                            tint =
                                                    if (autoRemEnabled) AmethystPurple
                                                    else PlatinumGray,
                                            modifier = Modifier.size(22.dp)
                                    )
                                    Spacer(modifier = Modifier.height(8.dp))
                                }
                                // Overnight REM Switch
                                item {
                                    SwitchButton(
                                            checked = autoRemEnabled,
                                            onCheckedChange = { active ->
                                                if (active && !ensureExactAlarmPermission(context))
                                                        return@SwitchButton
                                                autoRemEnabled = active
                                                RealityCheckScheduler.setAutoRemEnabled(
                                                        context,
                                                        active
                                                )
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
                                            label = {
                                                Text(
                                                        text = "Overnight REM cues",
                                                        fontWeight = FontWeight.Medium
                                                )
                                            },
                                            secondaryLabel = { Text("Biometric HR + stillness") },
                                            colors =
                                                    SwitchButtonDefaults.switchButtonColors(
                                                            checkedContainerColor = VelvetGraphite,
                                                            checkedContentColor = PearlWhite,
                                                            checkedSecondaryContentColor =
                                                                    AmethystPurple,
                                                            checkedThumbColor = AmethystPurple,
                                                            checkedTrackColor = SatinGraphite,
                                                            uncheckedContainerColor =
                                                                    VelvetGraphite,
                                                            uncheckedContentColor = PearlWhite,
                                                            uncheckedSecondaryContentColor =
                                                                    PlatinumGray,
                                                            uncheckedThumbColor = PlatinumGray,
                                                            uncheckedTrackColor = ObsidianBlack
                                                    ),
                                            modifier =
                                                    Modifier.fillMaxWidth()
                                                            .border(
                                                                    width = 1.dp,
                                                                    color =
                                                                            if (autoRemEnabled)
                                                                                    AmethystPurple
                                                                                            .copy(
                                                                                                    alpha =
                                                                                                            0.5f
                                                                                            )
                                                                            else DarkTitanium,
                                                                    shape =
                                                                            RoundedCornerShape(
                                                                                    26.dp
                                                                            )
                                                            )
                                    )
                                    Spacer(modifier = Modifier.height(10.dp))
                                }
                                // Last Night Header
                                item {
                                    Text(
                                            text =
                                                    if (lastNightOnset != null)
                                                            "LAST NIGHT • SLEEP $lastNightOnset"
                                                    else "LAST NIGHT REM TIMES",
                                            style =
                                                    MaterialTheme.typography.labelSmall.copy(
                                                            letterSpacing = 0.8.sp
                                                    ),
                                            color = PlatinumGray,
                                            fontWeight = FontWeight.SemiBold,
                                            textAlign = TextAlign.Center
                                    )
                                    Spacer(modifier = Modifier.height(6.dp))
                                }
                                if (lastNightRemCues.isEmpty()) {
                                    item {
                                        Card(
                                                onClick = { refreshSummary() },
                                                colors =
                                                        CardDefaults.cardColors(
                                                                containerColor = VelvetGraphite
                                                        ),
                                                border = BorderStroke(1.dp, DarkTitanium),
                                                modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Text(
                                                    text =
                                                            if (lastNightOnset == null)
                                                                    "No sleep recorded yet"
                                                            else "0 REM cues triggered",
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = PlatinumGray,
                                                    textAlign = TextAlign.Center,
                                                    modifier = Modifier.fillMaxWidth()
                                            )
                                        }
                                    }
                                } else {
                                    itemsIndexed(lastNightRemCues) { index, cueTime ->
                                        TitleCard(
                                                onClick = { refreshSummary() },
                                                title = {
                                                    Text(
                                                            text = "REM Cue #${index + 1}",
                                                            color = PearlWhite,
                                                            fontWeight = FontWeight.Medium
                                                    )
                                                },
                                                time = {
                                                    Text(
                                                            text = cueTime,
                                                            color = MustardGold,
                                                            fontWeight = FontWeight.Bold
                                                    )
                                                },
                                                colors =
                                                        CardDefaults.cardColors(
                                                                containerColor = VelvetGraphite,
                                                                contentColor = PlatinumGray
                                                        ),
                                                modifier =
                                                        Modifier.fillMaxWidth()
                                                                .border(
                                                                        1.dp,
                                                                        AmethystPurple.copy(
                                                                                alpha = 0.45f
                                                                        ),
                                                                        RoundedCornerShape(18.dp)
                                                                )
                                        ) {
                                            Text(
                                                    text = "HR surge + stillness detected",
                                                    style = MaterialTheme.typography.labelSmall
                                            )
                                        }
                                        Spacer(modifier = Modifier.height(4.dp))
                                    }
                                }
                            }
                        }
                    }
                    // ==========================================
                    // TAB 3: DREAM RECORDER & JOURNAL
                    // ==========================================
                    2 -> {
                        val journalListState = rememberScalingLazyListState()
                        ScreenScaffold(
                                scrollState = journalListState,
                                contentPadding =
                                        PaddingValues(
                                                top = 28.dp,
                                                bottom = 36.dp,
                                                start = 12.dp,
                                                end = 12.dp
                                        )
                        ) { contentPadding ->
                            ScalingLazyColumn(
                                    state = journalListState,
                                    modifier = Modifier.fillMaxSize().background(ObsidianBlack),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    contentPadding = contentPadding
                            ) {
                                item {
                                    Icon(
                                            imageVector = Icons.Rounded.Mic,
                                            contentDescription = "Dream Recorder",
                                            tint =
                                                    if (isRecording) RecordingCrimson
                                                    else PearlWhite,
                                            modifier = Modifier.size(22.dp)
                                    )
                                    Spacer(modifier = Modifier.height(10.dp))
                                }

                                // Minimalist Record Medallion
                                item {
                                    Box(
                                            contentAlignment = Alignment.Center,
                                            modifier =
                                                    Modifier.size(88.dp)
                                                            .clip(CircleShape)
                                                            .background(VelvetGraphite)
                                                            .border(
                                                                    width = 1.5.dp,
                                                                    color =
                                                                            if (isRecording)
                                                                                    RecordingCrimson
                                                                            else AmethystPurple,
                                                                    shape = CircleShape
                                                            )
                                                            .clickable { toggleRecording() }
                                    ) {
                                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                            Box(
                                                    modifier =
                                                            Modifier.size(
                                                                            if (isRecording) 15.dp
                                                                            else 13.dp
                                                                    )
                                                                    .clip(
                                                                            if (isRecording)
                                                                                    RoundedCornerShape(
                                                                                            3.dp
                                                                                    )
                                                                            else CircleShape
                                                                    )
                                                                    .background(
                                                                            if (isRecording)
                                                                                    RecordingCrimson
                                                                            else AmethystPurple
                                                                    )
                                            )
                                            Spacer(modifier = Modifier.height(6.dp))
                                            Text(
                                                    text = if (isRecording) "STOP" else "RECORD",
                                                    style =
                                                            MaterialTheme.typography.labelMedium
                                                                    .copy(letterSpacing = 1.2.sp),
                                                    color = PearlWhite,
                                                    fontWeight = FontWeight.SemiBold
                                            )
                                        }
                                    }
                                    Spacer(modifier = Modifier.height(12.dp))
                                }

                                // Saved Recordings List
                                item {
                                    Text(
                                            text =
                                                    if (pendingDeleteFile != null)
                                                            "TAP ✕ AGAIN TO DELETE"
                                                    else "RECORDINGS (${recordings.size})",
                                            style =
                                                    MaterialTheme.typography.labelSmall.copy(
                                                            letterSpacing = 1.sp
                                                    ),
                                            color =
                                                    if (pendingDeleteFile != null) RecordingCrimson
                                                    else PlatinumGray,
                                            fontWeight = FontWeight.SemiBold
                                    )
                                    Spacer(modifier = Modifier.height(6.dp))
                                }

                                if (recordings.isEmpty()) {
                                    item {
                                        Text(
                                                text = "Tap above after waking",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = PlatinumGray,
                                                textAlign = TextAlign.Center
                                        )
                                    }
                                } else {
                                    items(recordings, key = { it.name }) { file: File ->
                                        val isThisPlaying = playingFile == file.name
                                        val isArmedForDelete = pendingDeleteFile == file

                                        Card(
                                                onClick = {
                                                    if (isThisPlaying) {
                                                        audioManager.stopPlayback()
                                                        playingFile = null
                                                    } else {
                                                        playingFile = file.name
                                                        audioManager.playRecording(file) {
                                                            playingFile = null
                                                        }
                                                    }
                                                },
                                                colors =
                                                        CardDefaults.cardColors(
                                                                containerColor = VelvetGraphite,
                                                                contentColor =
                                                                        if (isThisPlaying)
                                                                                MustardGold
                                                                        else PearlWhite
                                                        ),
                                                border =
                                                        BorderStroke(
                                                                width = 1.dp,
                                                                color =
                                                                        when {
                                                                            isArmedForDelete ->
                                                                                    RecordingCrimson
                                                                            isThisPlaying ->
                                                                                    MustardGold
                                                                            else -> DarkTitanium
                                                                        }
                                                        ),
                                                contentPadding =
                                                        PaddingValues(
                                                                start = 12.dp,
                                                                end = 6.dp,
                                                                top = 0.dp,
                                                                bottom = 0.dp
                                                        ),
                                                modifier = Modifier.fillMaxWidth().height(44.dp)
                                        ) {
                                            Row(
                                                    modifier =
                                                            Modifier.fillMaxWidth().fillMaxHeight(),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.SpaceBetween
                                            ) {
                                                // Play/Stop + Recording Name
                                                Text(
                                                        text =
                                                                (if (isThisPlaying) "⏹ "
                                                                else "▶ ") +
                                                                        file.nameWithoutExtension,
                                                        style = MaterialTheme.typography.bodySmall,
                                                        fontWeight =
                                                                if (isThisPlaying)
                                                                        FontWeight.SemiBold
                                                                else FontWeight.Normal,
                                                        color =
                                                                if (isThisPlaying) MustardGold
                                                                else PearlWhite,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
                                                        modifier =
                                                                Modifier.weight(1f)
                                                                        .padding(end = 6.dp)
                                                )

                                                // Embedded Trash Icon Inside the Card
                                                Box(
                                                        contentAlignment = Alignment.Center,
                                                        modifier =
                                                                Modifier.size(32.dp)
                                                                        .clip(CircleShape)
                                                                        .background(
                                                                                if (isArmedForDelete
                                                                                )
                                                                                        DeepRecordingCrimson
                                                                                else
                                                                                        SatinGraphite
                                                                                                .copy(
                                                                                                        alpha =
                                                                                                                0.6f
                                                                                                )
                                                                        )
                                                                        .clickable {
                                                                            if (isArmedForDelete) {
                                                                                if (isThisPlaying) {
                                                                                    audioManager
                                                                                            .stopPlayback()
                                                                                    playingFile =
                                                                                            null
                                                                                }
                                                                                if (file.delete()) {
                                                                                    recordings =
                                                                                            audioManager
                                                                                                    .listRecordings()
                                                                                    Toast.makeText(
                                                                                                    context,
                                                                                                    "Recording deleted",
                                                                                                    Toast.LENGTH_SHORT
                                                                                            )
                                                                                            .show()
                                                                                }
                                                                                pendingDeleteFile =
                                                                                        null
                                                                            } else {
                                                                                pendingDeleteFile =
                                                                                        file
                                                                            }
                                                                        }
                                                ) {
                                                    Icon(
                                                            imageVector = Icons.Rounded.Delete,
                                                            contentDescription = "Delete recording",
                                                            tint =
                                                                    if (isArmedForDelete)
                                                                            RecordingCrimson
                                                                    else PlatinumGray,
                                                            modifier = Modifier.size(16.dp)
                                                    )
                                                }
                                            }
                                        }
                                        Spacer(modifier = Modifier.height(4.dp))
                                    }
                                }
                            }
                        }
                    }
                }
            }
            // Bottom 3-Dot Page Indicator
            Row(
                    modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                repeat(3) { index ->
                    val isSelected = pagerState.currentPage == index
                    Box(
                            modifier =
                                    Modifier.size(if (isSelected) 6.dp else 4.dp)
                                            .clip(CircleShape)
                                            .background(
                                                    if (isSelected) MustardGold else DarkTitanium
                                            )
                    )
                }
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
