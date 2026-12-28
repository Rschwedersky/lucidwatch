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
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Remove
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
        var showLogViewer by remember { mutableStateOf(false) }
        var sensorLogs by remember { mutableStateOf<List<SensorLogRow>>(emptyList()) }
        var csvSizeKb by remember { mutableLongStateOf(0L) }

        fun refreshSummary() {
                sleepSummary = RealityCheckScheduler.getLastSleepSummary(context)
                lastNightOnset = RealityCheckScheduler.getLastSleepOnsetTime(context)
                lastNightRemCues = RealityCheckScheduler.getLastNightRemCues(context)
        }

        val micPermissionLauncher =
                rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
                        granted ->
                        if (granted) {
                                audioManager.startRecording()
                                isRecording = true
                        } else {
                                handlePermissionDenied(
                                        context = context,
                                        permission = Manifest.permission.RECORD_AUDIO,
                                        wasPreviouslyRequested =
                                                micPermissionWasPreviouslyRequested,
                                        permissionLabel = "microphone"
                                )
                        }
                }

        val bgHrPermissionLauncher =
                rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
                        granted ->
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
                                ContextCompat.checkSelfPermission(
                                        context,
                                        Manifest.permission.BODY_SENSORS
                                ) == PackageManager.PERMISSION_GRANTED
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
                                scope.launch {
                                        SleepStateService.registerPassiveSleepListener(context)
                                }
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
        }

        AppScaffold(timeText = { TimeText() }, modifier = Modifier.background(ObsidianBlack)) {
                Box(modifier = Modifier.fillMaxSize().background(ObsidianBlack)) {
                        HorizontalPager(state = pagerState, modifier = Modifier.fillMaxSize()) {
                                page ->
                                when (page) {
                                        // ==========================================
                                        // TAB 1: CENTERED REALITY CHECKS DIAL
                                        // ==========================================
                                        0 -> {
                                                Column(
                                                        modifier =
                                                                Modifier.fillMaxSize()
                                                                        .background(ObsidianBlack)
                                                                        .padding(
                                                                                horizontal = 16.dp,
                                                                                vertical = 14.dp
                                                                        ),
                                                        horizontalAlignment =
                                                                Alignment.CenterHorizontally,
                                                        verticalArrangement = Arrangement.Center
                                                ) {
                                                        // Top Header (compact inline icon + title
                                                        // to save vertical height)
                                                        Row(
                                                                verticalAlignment =
                                                                        Alignment.CenterVertically,
                                                                horizontalArrangement =
                                                                        Arrangement.spacedBy(5.dp),
                                                                modifier =
                                                                        Modifier.padding(
                                                                                top = 6.dp,
                                                                                bottom = 8.dp
                                                                        )
                                                        ) {
                                                                Icon(
                                                                        imageVector =
                                                                                Icons.Rounded
                                                                                        .Visibility,
                                                                        contentDescription =
                                                                                "Reality Checks",
                                                                        tint =
                                                                                if (rcEnabled)
                                                                                        AmethystPurple
                                                                                else PlatinumGray,
                                                                        modifier =
                                                                                Modifier.size(16.dp)
                                                                )
                                                                Text(
                                                                        text = "Reality Checks",
                                                                        style =
                                                                                MaterialTheme
                                                                                        .typography
                                                                                        .labelMedium,
                                                                        color = PearlWhite,
                                                                        fontWeight =
                                                                                FontWeight.SemiBold
                                                                )
                                                        }

                                                        // UP: Semicircle Rounded (+) Pill
                                                        val canIncrement = dailyCheckCount < 24
                                                        val topSemicircle =
                                                                RoundedCornerShape(
                                                                        topStart = 24.dp,
                                                                        topEnd = 24.dp,
                                                                        bottomStart = 6.dp,
                                                                        bottomEnd = 6.dp
                                                                )

                                                        val bottomSemicircle =
                                                                RoundedCornerShape(
                                                                        topStart = 6.dp,
                                                                        topEnd = 6.dp,
                                                                        bottomStart = 24.dp,
                                                                        bottomEnd = 24.dp
                                                                )

                                                        Box(
                                                                contentAlignment = Alignment.Center,
                                                                modifier =
                                                                        Modifier.fillMaxWidth(0.54f)
                                                                                .requiredHeight(
                                                                                        32.dp
                                                                                )
                                                                                .clip(topSemicircle)
                                                                                .background(
                                                                                        if (canIncrement
                                                                                        )
                                                                                                VelvetGraphite
                                                                                        else
                                                                                                VelvetGraphite
                                                                                                        .copy(
                                                                                                                alpha =
                                                                                                                        0.4f
                                                                                                        )
                                                                                )
                                                                                .border(
                                                                                        width =
                                                                                                1.dp,
                                                                                        color =
                                                                                                if (canIncrement
                                                                                                )
                                                                                                        DarkTitanium
                                                                                                else
                                                                                                        DarkTitanium
                                                                                                                .copy(
                                                                                                                        alpha =
                                                                                                                                0.4f
                                                                                                                ),
                                                                                        shape =
                                                                                                topSemicircle
                                                                                )
                                                                                .clickable(
                                                                                        enabled =
                                                                                                canIncrement
                                                                                ) {
                                                                                        if (rcEnabled &&
                                                                                                        !ensureExactAlarmPermission(
                                                                                                                context
                                                                                                        )
                                                                                        )
                                                                                                return@clickable
                                                                                        val updated =
                                                                                                dailyCheckCount +
                                                                                                        1
                                                                                        dailyCheckCount =
                                                                                                updated
                                                                                        RealityCheckScheduler
                                                                                                .setDailyCheckCount(
                                                                                                        context,
                                                                                                        updated
                                                                                                )
                                                                                        refreshSummary()
                                                                                }
                                                        ) {
                                                                Icon(
                                                                        imageVector =
                                                                                Icons.Rounded.Add,
                                                                        contentDescription =
                                                                                "Increase checks",
                                                                        tint =
                                                                                if (canIncrement)
                                                                                        PearlWhite
                                                                                else DarkTitanium,
                                                                        modifier =
                                                                                Modifier.size(18.dp)
                                                                )
                                                        }

                                                        Spacer(modifier = Modifier.height(6.dp))

                                                        // MIDDLE: Hero Toggle Pill (Gray when off,
                                                        // Amethyst Purple when on)
                                                        SwitchButton(
                                                                checked = rcEnabled,
                                                                onCheckedChange = { checked ->
                                                                        if (checked &&
                                                                                        !ensureExactAlarmPermission(
                                                                                                context
                                                                                        )
                                                                        )
                                                                                return@SwitchButton
                                                                        rcEnabled = checked
                                                                        RealityCheckScheduler
                                                                                .setRealityCheckEnabled(
                                                                                        context,
                                                                                        checked
                                                                                )
                                                                        syncPassiveListener(
                                                                                checked,
                                                                                autoRemEnabled
                                                                        )
                                                                        refreshSummary()
                                                                },
                                                                label = {
                                                                        Text(
                                                                                text =
                                                                                        "$dailyCheckCount checks",
                                                                                style =
                                                                                        MaterialTheme
                                                                                                .typography
                                                                                                .titleMedium,
                                                                                fontWeight =
                                                                                        FontWeight
                                                                                                .Bold
                                                                        )
                                                                },
                                                                secondaryLabel = {
                                                                        Text(
                                                                                text =
                                                                                        if (rcEnabled
                                                                                        )
                                                                                                "Active • per day"
                                                                                        else
                                                                                                "Disabled • per day",
                                                                                style =
                                                                                        MaterialTheme
                                                                                                .typography
                                                                                                .labelSmall
                                                                        )
                                                                },
                                                                colors =
                                                                        SwitchButtonDefaults
                                                                                .switchButtonColors(
                                                                                        checkedContainerColor =
                                                                                                AmethystPurple,
                                                                                        checkedContentColor =
                                                                                                ObsidianBlack,
                                                                                        checkedSecondaryContentColor =
                                                                                                ObsidianBlack
                                                                                                        .copy(
                                                                                                                alpha =
                                                                                                                        0.8f
                                                                                                        ),
                                                                                        checkedThumbColor =
                                                                                                PearlWhite,
                                                                                        checkedTrackColor =
                                                                                                DeepAmethyst,
                                                                                        uncheckedContainerColor =
                                                                                                VelvetGraphite,
                                                                                        uncheckedContentColor =
                                                                                                PearlWhite,
                                                                                        uncheckedSecondaryContentColor =
                                                                                                PlatinumGray,
                                                                                        uncheckedThumbColor =
                                                                                                PlatinumGray,
                                                                                        uncheckedTrackColor =
                                                                                                SatinGraphite
                                                                                ),
                                                                shape = CircleShape,
                                                                modifier =
                                                                        Modifier.fillMaxWidth()
                                                                                .requiredHeight(
                                                                                        56.dp
                                                                                )
                                                                                .border(
                                                                                        width =
                                                                                                1.dp,
                                                                                        color =
                                                                                                if (rcEnabled
                                                                                                )
                                                                                                        SoftAmethystText
                                                                                                                .copy(
                                                                                                                        alpha =
                                                                                                                                0.5f
                                                                                                                )
                                                                                                else
                                                                                                        DarkTitanium,
                                                                                        shape =
                                                                                                CircleShape
                                                                                )
                                                        )

                                                        Spacer(modifier = Modifier.height(6.dp))

                                                        // DOWN: Semicircle Rounded (−) Pill
                                                        val canDecrement = dailyCheckCount > 1
                                                        Box(
                                                                contentAlignment = Alignment.Center,
                                                                modifier =
                                                                        Modifier.fillMaxWidth(0.54f)
                                                                                .requiredHeight(
                                                                                        32.dp
                                                                                )
                                                                                .clip(
                                                                                        bottomSemicircle
                                                                                )
                                                                                .background(
                                                                                        if (canDecrement
                                                                                        )
                                                                                                VelvetGraphite
                                                                                        else
                                                                                                VelvetGraphite
                                                                                                        .copy(
                                                                                                                alpha =
                                                                                                                        0.4f
                                                                                                        )
                                                                                )
                                                                                .border(
                                                                                        width =
                                                                                                1.dp,
                                                                                        color =
                                                                                                if (canDecrement
                                                                                                )
                                                                                                        DarkTitanium
                                                                                                else
                                                                                                        DarkTitanium
                                                                                                                .copy(
                                                                                                                        alpha =
                                                                                                                                0.4f
                                                                                                                ),
                                                                                        shape =
                                                                                                bottomSemicircle
                                                                                )
                                                                                .clickable(
                                                                                        enabled =
                                                                                                canDecrement
                                                                                ) {
                                                                                        if (rcEnabled &&
                                                                                                        !ensureExactAlarmPermission(
                                                                                                                context
                                                                                                        )
                                                                                        )
                                                                                                return@clickable
                                                                                        val updated =
                                                                                                dailyCheckCount -
                                                                                                        1
                                                                                        dailyCheckCount =
                                                                                                updated
                                                                                        RealityCheckScheduler
                                                                                                .setDailyCheckCount(
                                                                                                        context,
                                                                                                        updated
                                                                                                )
                                                                                        refreshSummary()
                                                                                }
                                                        ) {
                                                                Icon(
                                                                        imageVector =
                                                                                Icons.Rounded
                                                                                        .Remove,
                                                                        contentDescription =
                                                                                "Decrease checks",
                                                                        tint =
                                                                                if (canDecrement)
                                                                                        PearlWhite
                                                                                else DarkTitanium,
                                                                        modifier =
                                                                                Modifier.size(18.dp)
                                                                )
                                                        }
                                                }
                                        }

                                        // ==========================================
                                        // TAB 2: OVERNIGHT REM CUES & LAST NIGHT LOG
                                        // ==========================================
                                        1 -> {
                                                val remListState = rememberScalingLazyListState()
                                                ScreenScaffold(
                                                        scrollState = remListState,
                                                        contentPadding =
                                                                PaddingValues(
                                                                        top = 24.dp,
                                                                        bottom = 36.dp,
                                                                        start = 14.dp,
                                                                        end = 14.dp
                                                                )
                                                ) { contentPadding ->
                                                        ScalingLazyColumn(
                                                                state = remListState,
                                                                modifier =
                                                                        Modifier.fillMaxSize()
                                                                                .background(
                                                                                        ObsidianBlack
                                                                                ),
                                                                horizontalAlignment =
                                                                        Alignment
                                                                                .CenterHorizontally,
                                                                contentPadding = contentPadding
                                                        ) {
                                                                // Top Header
                                                                item {
                                                                        Row(
                                                                                verticalAlignment =
                                                                                        Alignment
                                                                                                .CenterVertically,
                                                                                horizontalArrangement =
                                                                                        Arrangement
                                                                                                .spacedBy(
                                                                                                        5.dp
                                                                                                ),
                                                                                modifier =
                                                                                        Modifier.padding(
                                                                                                bottom =
                                                                                                        8.dp
                                                                                        )
                                                                        ) {
                                                                                Icon(
                                                                                        imageVector =
                                                                                                Icons.Rounded
                                                                                                        .Bedtime,
                                                                                        contentDescription =
                                                                                                "Overnight REM",
                                                                                        tint =
                                                                                                if (autoRemEnabled
                                                                                                )
                                                                                                        AmethystPurple
                                                                                                else
                                                                                                        PlatinumGray,
                                                                                        modifier =
                                                                                                Modifier.size(
                                                                                                        16.dp
                                                                                                )
                                                                                )
                                                                                Text(
                                                                                        text =
                                                                                                "Overnight REM",
                                                                                        style =
                                                                                                MaterialTheme
                                                                                                        .typography
                                                                                                        .labelMedium,
                                                                                        color =
                                                                                                PearlWhite,
                                                                                        fontWeight =
                                                                                                FontWeight
                                                                                                        .SemiBold
                                                                                )
                                                                        }
                                                                }

                                                                // Hero Toggle Pill (Gray when off,
                                                                // Amethyst Purple when on)
                                                                item {
                                                                        SwitchButton(
                                                                                checked =
                                                                                        autoRemEnabled,
                                                                                onCheckedChange = {
                                                                                        active ->
                                                                                        if (active &&
                                                                                                        !ensureExactAlarmPermission(
                                                                                                                context
                                                                                                        )
                                                                                        )
                                                                                                return@SwitchButton
                                                                                        autoRemEnabled =
                                                                                                active
                                                                                        RealityCheckScheduler
                                                                                                .setAutoRemEnabled(
                                                                                                        context,
                                                                                                        active
                                                                                                )
                                                                                        syncPassiveListener(
                                                                                                rcEnabled,
                                                                                                active
                                                                                        )
                                                                                        refreshSummary()
                                                                                        if (active
                                                                                        ) {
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
                                                                                                text =
                                                                                                        if (autoRemEnabled
                                                                                                        )
                                                                                                                "REM Active"
                                                                                                        else
                                                                                                                "REM Off",
                                                                                                style =
                                                                                                        MaterialTheme
                                                                                                                .typography
                                                                                                                .titleMedium,
                                                                                                fontWeight =
                                                                                                        FontWeight
                                                                                                                .Bold
                                                                                        )
                                                                                },
                                                                                secondaryLabel = {
                                                                                        Text(
                                                                                                text =
                                                                                                        "Biometric HR + stillness",
                                                                                                style =
                                                                                                        MaterialTheme
                                                                                                                .typography
                                                                                                                .labelSmall
                                                                                        )
                                                                                },
                                                                                colors =
                                                                                        SwitchButtonDefaults
                                                                                                .switchButtonColors(
                                                                                                        checkedContainerColor =
                                                                                                                AmethystPurple,
                                                                                                        checkedContentColor =
                                                                                                                ObsidianBlack,
                                                                                                        checkedSecondaryContentColor =
                                                                                                                ObsidianBlack
                                                                                                                        .copy(
                                                                                                                                alpha =
                                                                                                                                        0.8f
                                                                                                                        ),
                                                                                                        checkedThumbColor =
                                                                                                                PearlWhite,
                                                                                                        checkedTrackColor =
                                                                                                                DeepAmethyst,
                                                                                                        uncheckedContainerColor =
                                                                                                                VelvetGraphite,
                                                                                                        uncheckedContentColor =
                                                                                                                PearlWhite,
                                                                                                        uncheckedSecondaryContentColor =
                                                                                                                PlatinumGray,
                                                                                                        uncheckedThumbColor =
                                                                                                                PlatinumGray,
                                                                                                        uncheckedTrackColor =
                                                                                                                SatinGraphite
                                                                                                ),
                                                                                shape = CircleShape,
                                                                                modifier =
                                                                                        Modifier.fillMaxWidth()
                                                                                                .requiredHeight(
                                                                                                        62.dp
                                                                                                )
                                                                                                .border(
                                                                                                        width =
                                                                                                                1.dp,
                                                                                                        color =
                                                                                                                if (autoRemEnabled
                                                                                                                )
                                                                                                                        SoftAmethystText
                                                                                                                                .copy(
                                                                                                                                        alpha =
                                                                                                                                                0.5f
                                                                                                                                )
                                                                                                                else
                                                                                                                        DarkTitanium,
                                                                                                        shape =
                                                                                                                CircleShape
                                                                                                )
                                                                        )
                                                                        Spacer(
                                                                                modifier =
                                                                                        Modifier.height(
                                                                                                8.dp
                                                                                        )
                                                                        )
                                                                }

                                                                // Last Night REM Cues Card with
                                                                // Book Icon
                                                                item {
                                                                        Card(
                                                                                onClick = {
                                                                                        refreshSummary()
                                                                                        sensorLogs =
                                                                                                LucidLogger
                                                                                                        .readRecent(
                                                                                                                context
                                                                                                        )
                                                                                        csvSizeKb =
                                                                                                LucidLogger
                                                                                                        .getFileSizeKb(
                                                                                                                context
                                                                                                        )
                                                                                        showLogViewer =
                                                                                                true
                                                                                },
                                                                                colors =
                                                                                        CardDefaults
                                                                                                .cardColors(
                                                                                                        containerColor =
                                                                                                                VelvetGraphite
                                                                                                ),
                                                                                border =
                                                                                        BorderStroke(
                                                                                                1.dp,
                                                                                                if (autoRemEnabled ||
                                                                                                                lastNightRemCues
                                                                                                                        .isNotEmpty()
                                                                                                )
                                                                                                        AmethystPurple
                                                                                                                .copy(
                                                                                                                        alpha =
                                                                                                                                0.35f
                                                                                                                )
                                                                                                else
                                                                                                        DarkTitanium
                                                                                        ),
                                                                                modifier =
                                                                                        Modifier.fillMaxWidth()
                                                                        ) {
                                                                                Column(
                                                                                        modifier =
                                                                                                Modifier.fillMaxWidth(),
                                                                                        horizontalAlignment =
                                                                                                Alignment
                                                                                                        .CenterHorizontally,
                                                                                        verticalArrangement =
                                                                                                Arrangement
                                                                                                        .spacedBy(
                                                                                                                6.dp
                                                                                                        )
                                                                                ) {
                                                                                        Row(
                                                                                                verticalAlignment =
                                                                                                        Alignment
                                                                                                                .CenterVertically,
                                                                                                horizontalArrangement =
                                                                                                        Arrangement
                                                                                                                .spacedBy(
                                                                                                                        5.dp
                                                                                                                )
                                                                                        ) {
                                                                                                Icon(
                                                                                                        imageVector =
                                                                                                                Icons.AutoMirrored
                                                                                                                        .Rounded
                                                                                                                        .MenuBook,
                                                                                                        contentDescription =
                                                                                                                "Last Night REM Log",
                                                                                                        tint =
                                                                                                                MustardGold,
                                                                                                        modifier =
                                                                                                                Modifier.size(
                                                                                                                        15.dp
                                                                                                                )
                                                                                                )
                                                                                                Text(
                                                                                                        text =
                                                                                                                if (lastNightOnset !=
                                                                                                                                null
                                                                                                                )
                                                                                                                        "SLEEP $lastNightOnset"
                                                                                                                else
                                                                                                                        "LAST NIGHT REM",
                                                                                                        style =
                                                                                                                MaterialTheme
                                                                                                                        .typography
                                                                                                                        .labelSmall
                                                                                                                        .copy(
                                                                                                                                letterSpacing =
                                                                                                                                        0.8.sp
                                                                                                                        ),
                                                                                                        color =
                                                                                                                MustardGold,
                                                                                                        fontWeight =
                                                                                                                FontWeight
                                                                                                                        .SemiBold
                                                                                                )
                                                                                        }

                                                                                        Text(
                                                                                                text =
                                                                                                        when {
                                                                                                                lastNightRemCues
                                                                                                                        .isNotEmpty() ->
                                                                                                                        "REM Cues (${lastNightRemCues.size}): ${lastNightRemCues.joinToString(" • ")}"
                                                                                                                lastNightOnset ==
                                                                                                                        null ->
                                                                                                                        "No sleep recorded yet"
                                                                                                                else ->
                                                                                                                        "0 REM cues triggered"
                                                                                                        },
                                                                                                style =
                                                                                                        MaterialTheme
                                                                                                                .typography
                                                                                                                .bodySmall,
                                                                                                color =
                                                                                                        if (lastNightRemCues
                                                                                                                        .isNotEmpty()
                                                                                                        )
                                                                                                                PearlWhite
                                                                                                        else
                                                                                                                PlatinumGray,
                                                                                                textAlign =
                                                                                                        TextAlign
                                                                                                                .Center,
                                                                                                modifier =
                                                                                                        Modifier.fillMaxWidth()
                                                                                        )
                                                                                }
                                                                        }
                                                                }
                                                        }
                                                }
                                        }

                                        // ==========================================
                                        // TAB 3: DREAM RECORDER & JOURNAL
                                        // ==========================================
                                        2 -> {
                                                val journalListState =
                                                        rememberScalingLazyListState()
                                                ScreenScaffold(
                                                        scrollState = journalListState,
                                                        contentPadding =
                                                                PaddingValues(
                                                                        top = 24.dp,
                                                                        bottom = 36.dp,
                                                                        start = 14.dp,
                                                                        end = 14.dp
                                                                )
                                                ) { contentPadding ->
                                                        ScalingLazyColumn(
                                                                state = journalListState,
                                                                modifier =
                                                                        Modifier.fillMaxSize()
                                                                                .background(
                                                                                        ObsidianBlack
                                                                                ),
                                                                horizontalAlignment =
                                                                        Alignment
                                                                                .CenterHorizontally,
                                                                contentPadding = contentPadding
                                                        ) {
                                                                // Top Header (matches Tabs 1 & 2
                                                                // inline icon + label)
                                                                item {
                                                                        Row(
                                                                                verticalAlignment =
                                                                                        Alignment
                                                                                                .CenterVertically,
                                                                                horizontalArrangement =
                                                                                        Arrangement
                                                                                                .spacedBy(
                                                                                                        5.dp
                                                                                                ),
                                                                                modifier =
                                                                                        Modifier.padding(
                                                                                                bottom =
                                                                                                        8.dp
                                                                                        )
                                                                        ) {
                                                                                Icon(
                                                                                        imageVector =
                                                                                                Icons.Rounded
                                                                                                        .Mic,
                                                                                        contentDescription =
                                                                                                "Dream Recorder",
                                                                                        tint =
                                                                                                when {
                                                                                                        isRecording ->
                                                                                                                RecordingCrimson
                                                                                                        recordings
                                                                                                                .isNotEmpty() ->
                                                                                                                AmethystPurple
                                                                                                        else ->
                                                                                                                PlatinumGray
                                                                                                },
                                                                                        modifier =
                                                                                                Modifier.size(
                                                                                                        16.dp
                                                                                                )
                                                                                )
                                                                                Text(
                                                                                        text =
                                                                                                "Dream Recorder",
                                                                                        style =
                                                                                                MaterialTheme
                                                                                                        .typography
                                                                                                        .labelMedium,
                                                                                        color =
                                                                                                PearlWhite,
                                                                                        fontWeight =
                                                                                                FontWeight
                                                                                                        .SemiBold
                                                                                )
                                                                        }
                                                                }

                                                                // Minimalist Record Medallion
                                                                item {
                                                                        Box(
                                                                                contentAlignment =
                                                                                        Alignment
                                                                                                .Center,
                                                                                modifier =
                                                                                        Modifier.size(
                                                                                                        86.dp
                                                                                                )
                                                                                                .clip(
                                                                                                        CircleShape
                                                                                                )
                                                                                                .background(
                                                                                                        VelvetGraphite
                                                                                                )
                                                                                                .border(
                                                                                                        width =
                                                                                                                1.5.dp,
                                                                                                        color =
                                                                                                                if (isRecording
                                                                                                                )
                                                                                                                        RecordingCrimson
                                                                                                                else
                                                                                                                        AmethystPurple,
                                                                                                        shape =
                                                                                                                CircleShape
                                                                                                )
                                                                                                .clickable {
                                                                                                        toggleRecording()
                                                                                                }
                                                                        ) {
                                                                                Column(
                                                                                        horizontalAlignment =
                                                                                                Alignment
                                                                                                        .CenterHorizontally
                                                                                ) {
                                                                                        Box(
                                                                                                modifier =
                                                                                                        Modifier.size(
                                                                                                                        if (isRecording
                                                                                                                        )
                                                                                                                                15.dp
                                                                                                                        else
                                                                                                                                13.dp
                                                                                                                )
                                                                                                                .clip(
                                                                                                                        if (isRecording
                                                                                                                        )
                                                                                                                                RoundedCornerShape(
                                                                                                                                        3.dp
                                                                                                                                )
                                                                                                                        else
                                                                                                                                CircleShape
                                                                                                                )
                                                                                                                .background(
                                                                                                                        if (isRecording
                                                                                                                        )
                                                                                                                                RecordingCrimson
                                                                                                                        else
                                                                                                                                AmethystPurple
                                                                                                                )
                                                                                        )
                                                                                        Spacer(
                                                                                                modifier =
                                                                                                        Modifier.height(
                                                                                                                6.dp
                                                                                                        )
                                                                                        )
                                                                                        Text(
                                                                                                text =
                                                                                                        if (isRecording
                                                                                                        )
                                                                                                                "STOP"
                                                                                                        else
                                                                                                                "RECORD",
                                                                                                style =
                                                                                                        MaterialTheme
                                                                                                                .typography
                                                                                                                .labelMedium
                                                                                                                .copy(
                                                                                                                        letterSpacing =
                                                                                                                                1.2.sp
                                                                                                                ),
                                                                                                color =
                                                                                                        PearlWhite,
                                                                                                fontWeight =
                                                                                                        FontWeight
                                                                                                                .SemiBold
                                                                                        )
                                                                                }
                                                                        }
                                                                        Spacer(
                                                                                modifier =
                                                                                        Modifier.height(
                                                                                                10.dp
                                                                                        )
                                                                        )
                                                                }

                                                                // Saved Recordings List Header
                                                                item {
                                                                        Text(
                                                                                text =
                                                                                        if (pendingDeleteFile !=
                                                                                                        null
                                                                                        )
                                                                                                "TAP TRASH AGAIN TO DELETE"
                                                                                        else
                                                                                                "RECORDINGS (${recordings.size})",
                                                                                style =
                                                                                        MaterialTheme
                                                                                                .typography
                                                                                                .labelSmall
                                                                                                .copy(
                                                                                                        letterSpacing =
                                                                                                                0.8.sp
                                                                                                ),
                                                                                color =
                                                                                        if (pendingDeleteFile !=
                                                                                                        null
                                                                                        )
                                                                                                RecordingCrimson
                                                                                        else
                                                                                                PlatinumGray,
                                                                                fontWeight =
                                                                                        FontWeight
                                                                                                .SemiBold
                                                                        )
                                                                        Spacer(
                                                                                modifier =
                                                                                        Modifier.height(
                                                                                                6.dp
                                                                                        )
                                                                        )
                                                                }

                                                                if (recordings.isEmpty()) {
                                                                        item {
                                                                                Text(
                                                                                        text =
                                                                                                "Tap above after waking",
                                                                                        style =
                                                                                                MaterialTheme
                                                                                                        .typography
                                                                                                        .bodySmall,
                                                                                        color =
                                                                                                PlatinumGray,
                                                                                        textAlign =
                                                                                                TextAlign
                                                                                                        .Center
                                                                                )
                                                                        }
                                                                } else {
                                                                        items(
                                                                                recordings,
                                                                                key = { it.name }
                                                                        ) { file: File ->
                                                                                val isThisPlaying =
                                                                                        playingFile ==
                                                                                                file.name
                                                                                val isArmedForDelete =
                                                                                        pendingDeleteFile ==
                                                                                                file

                                                                                Card(
                                                                                        onClick = {
                                                                                                if (isThisPlaying
                                                                                                ) {
                                                                                                        audioManager
                                                                                                                .stopPlayback()
                                                                                                        playingFile =
                                                                                                                null
                                                                                                } else {
                                                                                                        playingFile =
                                                                                                                file.name
                                                                                                        audioManager
                                                                                                                .playRecording(
                                                                                                                        file
                                                                                                                ) {
                                                                                                                        playingFile =
                                                                                                                                null
                                                                                                                }
                                                                                                }
                                                                                        },
                                                                                        colors =
                                                                                                CardDefaults
                                                                                                        .cardColors(
                                                                                                                containerColor =
                                                                                                                        VelvetGraphite,
                                                                                                                contentColor =
                                                                                                                        if (isThisPlaying
                                                                                                                        )
                                                                                                                                MustardGold
                                                                                                                        else
                                                                                                                                PearlWhite
                                                                                                        ),
                                                                                        border =
                                                                                                BorderStroke(
                                                                                                        width =
                                                                                                                1.dp,
                                                                                                        color =
                                                                                                                when {
                                                                                                                        isArmedForDelete ->
                                                                                                                                RecordingCrimson
                                                                                                                        isThisPlaying ->
                                                                                                                                MustardGold
                                                                                                                        else ->
                                                                                                                                DarkTitanium
                                                                                                                }
                                                                                                ),
                                                                                        contentPadding =
                                                                                                PaddingValues(
                                                                                                        start =
                                                                                                                12.dp,
                                                                                                        end =
                                                                                                                6.dp,
                                                                                                        top =
                                                                                                                0.dp,
                                                                                                        bottom =
                                                                                                                0.dp
                                                                                                ),
                                                                                        modifier =
                                                                                                Modifier.fillMaxWidth()
                                                                                                        .height(
                                                                                                                44.dp
                                                                                                        )
                                                                                ) {
                                                                                        Row(
                                                                                                modifier =
                                                                                                        Modifier.fillMaxWidth()
                                                                                                                .fillMaxHeight(),
                                                                                                verticalAlignment =
                                                                                                        Alignment
                                                                                                                .CenterVertically,
                                                                                                horizontalArrangement =
                                                                                                        Arrangement
                                                                                                                .SpaceBetween
                                                                                        ) {
                                                                                                // Play/Stop + Recording Name
                                                                                                Text(
                                                                                                        text =
                                                                                                                (if (isThisPlaying
                                                                                                                )
                                                                                                                        "⏹ "
                                                                                                                else
                                                                                                                        "▶ ") +
                                                                                                                        file.nameWithoutExtension,
                                                                                                        style =
                                                                                                                MaterialTheme
                                                                                                                        .typography
                                                                                                                        .bodySmall,
                                                                                                        fontWeight =
                                                                                                                if (isThisPlaying
                                                                                                                )
                                                                                                                        FontWeight
                                                                                                                                .SemiBold
                                                                                                                else
                                                                                                                        FontWeight
                                                                                                                                .Normal,
                                                                                                        color =
                                                                                                                if (isThisPlaying
                                                                                                                )
                                                                                                                        MustardGold
                                                                                                                else
                                                                                                                        PearlWhite,
                                                                                                        maxLines =
                                                                                                                1,
                                                                                                        overflow =
                                                                                                                TextOverflow
                                                                                                                        .Ellipsis,
                                                                                                        modifier =
                                                                                                                Modifier.weight(
                                                                                                                                1f
                                                                                                                        )
                                                                                                                        .padding(
                                                                                                                                end =
                                                                                                                                        6.dp
                                                                                                                        )
                                                                                                )
                                                                                                // Embedded Trash Icon Inside the Card
                                                                                                Box(
                                                                                                        contentAlignment =
                                                                                                                Alignment
                                                                                                                        .Center,
                                                                                                        modifier =
                                                                                                                Modifier.size(
                                                                                                                                32.dp
                                                                                                                        )
                                                                                                                        .clip(
                                                                                                                                CircleShape
                                                                                                                        )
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
                                                                                                                                if (isArmedForDelete
                                                                                                                                ) {
                                                                                                                                        if (isThisPlaying
                                                                                                                                        ) {
                                                                                                                                                audioManager
                                                                                                                                                        .stopPlayback()
                                                                                                                                                playingFile =
                                                                                                                                                        null
                                                                                                                                        }
                                                                                                                                        if (file.delete()
                                                                                                                                        ) {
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
                                                                                                                imageVector =
                                                                                                                        Icons.Rounded
                                                                                                                                .Delete,
                                                                                                                contentDescription =
                                                                                                                        "Delete recording",
                                                                                                                tint =
                                                                                                                        if (isArmedForDelete
                                                                                                                        )
                                                                                                                                RecordingCrimson
                                                                                                                        else
                                                                                                                                PlatinumGray,
                                                                                                                modifier =
                                                                                                                        Modifier.size(
                                                                                                                                16.dp
                                                                                                                        )
                                                                                                        )
                                                                                                }
                                                                                        }
                                                                                }
                                                                                Spacer(
                                                                                        modifier =
                                                                                                Modifier.height(
                                                                                                        4.dp
                                                                                                )
                                                                                )
                                                                        }
                                                                }
                                                        }
                                                }
                                        }
                                }
                        }
                        // Bottom 3-Dot Page Indicator
                        Row(
                                modifier =
                                        Modifier.align(Alignment.BottomCenter)
                                                .padding(bottom = 8.dp),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                                repeat(3) { index ->
                                        val isSelected = pagerState.currentPage == index
                                        Box(
                                                modifier =
                                                        Modifier.size(
                                                                        if (isSelected) 6.dp
                                                                        else 4.dp
                                                                )
                                                                .clip(CircleShape)
                                                                .background(
                                                                        if (isSelected) MustardGold
                                                                        else DarkTitanium
                                                                )
                                        )
                                }
                        }
                        if (showLogViewer) {
                                val logListState = rememberScalingLazyListState()
                                Box(modifier = Modifier.fillMaxSize().background(ObsidianBlack)) {
                                        ScreenScaffold(
                                                scrollState = logListState,
                                                contentPadding =
                                                        PaddingValues(
                                                                top = 24.dp,
                                                                bottom = 36.dp,
                                                                start = 12.dp,
                                                                end = 12.dp
                                                        )
                                        ) { contentPadding ->
                                                ScalingLazyColumn(
                                                        state = logListState,
                                                        modifier = Modifier.fillMaxSize(),
                                                        horizontalAlignment =
                                                                Alignment.CenterHorizontally,
                                                        contentPadding = contentPadding
                                                ) {
                                                        item {
                                                                Row(
                                                                        modifier =
                                                                                Modifier.fillMaxWidth(),
                                                                        horizontalArrangement =
                                                                                Arrangement
                                                                                        .SpaceBetween,
                                                                        verticalAlignment =
                                                                                Alignment
                                                                                        .CenterVertically
                                                                ) {
                                                                        Column {
                                                                                Text(
                                                                                        text =
                                                                                                "SENSOR CSV LOG",
                                                                                        style =
                                                                                                MaterialTheme
                                                                                                        .typography
                                                                                                        .labelSmall
                                                                                                        .copy(
                                                                                                                letterSpacing =
                                                                                                                        0.9.sp
                                                                                                        ),
                                                                                        color =
                                                                                                MustardGold,
                                                                                        fontWeight =
                                                                                                FontWeight
                                                                                                        .Bold
                                                                                )
                                                                                Text(
                                                                                        text =
                                                                                                "CSV: ${csvSizeKb} KB • ${sensorLogs.size} recent",
                                                                                        style =
                                                                                                MaterialTheme
                                                                                                        .typography
                                                                                                        .labelSmall,
                                                                                        color =
                                                                                                PlatinumGray
                                                                                )
                                                                        }
                                                                        CompactButton(
                                                                                onClick = {
                                                                                        showLogViewer =
                                                                                                false
                                                                                },
                                                                                colors =
                                                                                        ButtonDefaults
                                                                                                .buttonColors(
                                                                                                        containerColor =
                                                                                                                VelvetGraphite,
                                                                                                        contentColor =
                                                                                                                PearlWhite
                                                                                                )
                                                                        ) {
                                                                                Text(
                                                                                        "✕",
                                                                                        style =
                                                                                                MaterialTheme
                                                                                                        .typography
                                                                                                        .labelSmall
                                                                                )
                                                                        }
                                                                }
                                                                Spacer(
                                                                        modifier =
                                                                                Modifier.height(
                                                                                        6.dp
                                                                                )
                                                                )
                                                        }

                                                        if (sensorLogs.isEmpty()) {
                                                                item {
                                                                        Text(
                                                                                text =
                                                                                        "No sensor rows logged yet",
                                                                                style =
                                                                                        MaterialTheme
                                                                                                .typography
                                                                                                .bodySmall,
                                                                                color =
                                                                                        PlatinumGray,
                                                                                textAlign =
                                                                                        TextAlign
                                                                                                .Center,
                                                                                modifier =
                                                                                        Modifier.padding(
                                                                                                top =
                                                                                                        16.dp
                                                                                        )
                                                                        )
                                                                }
                                                        } else {
                                                                items(sensorLogs) { row ->
                                                                        val metricColor =
                                                                                when (row.metric) {
                                                                                        "REM_CUE" ->
                                                                                                MustardGold
                                                                                        "STATE_CHANGE" ->
                                                                                                SoftAmethystText
                                                                                        "HEART_RATE" ->
                                                                                                PearlWhite
                                                                                        else ->
                                                                                                PlatinumGray
                                                                                }
                                                                        Card(
                                                                                onClick = {},
                                                                                enabled = false,
                                                                                colors =
                                                                                        CardDefaults
                                                                                                .cardColors(
                                                                                                        containerColor =
                                                                                                                VelvetGraphite
                                                                                                ),
                                                                                border =
                                                                                        BorderStroke(
                                                                                                1.dp,
                                                                                                DarkTitanium
                                                                                        ),
                                                                                contentPadding =
                                                                                        PaddingValues(
                                                                                                horizontal =
                                                                                                        10.dp,
                                                                                                vertical =
                                                                                                        6.dp
                                                                                        ),
                                                                                modifier =
                                                                                        Modifier.fillMaxWidth()
                                                                        ) {
                                                                                Row(
                                                                                        modifier =
                                                                                                Modifier.fillMaxWidth(),
                                                                                        horizontalArrangement =
                                                                                                Arrangement
                                                                                                        .SpaceBetween,
                                                                                        verticalAlignment =
                                                                                                Alignment
                                                                                                        .CenterVertically
                                                                                ) {
                                                                                        Column(
                                                                                                modifier =
                                                                                                        Modifier.weight(
                                                                                                                1f
                                                                                                        )
                                                                                        ) {
                                                                                                Text(
                                                                                                        text =
                                                                                                                "${row.metric}: ${row.value}",
                                                                                                        style =
                                                                                                                MaterialTheme
                                                                                                                        .typography
                                                                                                                        .labelSmall,
                                                                                                        color =
                                                                                                                metricColor,
                                                                                                        fontWeight =
                                                                                                                FontWeight
                                                                                                                        .SemiBold,
                                                                                                        maxLines =
                                                                                                                1,
                                                                                                        overflow =
                                                                                                                TextOverflow
                                                                                                                        .Ellipsis
                                                                                                )
                                                                                                Text(
                                                                                                        text =
                                                                                                                "${row.sleepState} • ${row.powerMode}",
                                                                                                        style =
                                                                                                                MaterialTheme
                                                                                                                        .typography
                                                                                                                        .labelSmall,
                                                                                                        color =
                                                                                                                PlatinumGray
                                                                                                )
                                                                                        }
                                                                                        Text(
                                                                                                text =
                                                                                                        row.shortTime,
                                                                                                style =
                                                                                                        MaterialTheme
                                                                                                                .typography
                                                                                                                .labelSmall,
                                                                                                color =
                                                                                                        PlatinumGray
                                                                                        )
                                                                                }
                                                                        }
                                                                        Spacer(
                                                                                modifier =
                                                                                        Modifier.height(
                                                                                                4.dp
                                                                                        )
                                                                        )
                                                                }

                                                                item {
                                                                        Spacer(
                                                                                modifier =
                                                                                        Modifier.height(
                                                                                                6.dp
                                                                                        )
                                                                        )
                                                                        FilledTonalButton(
                                                                                onClick = {
                                                                                        LucidLogger
                                                                                                .clear(
                                                                                                        context
                                                                                                )
                                                                                        sensorLogs =
                                                                                                emptyList()
                                                                                        csvSizeKb =
                                                                                                LucidLogger
                                                                                                        .getFileSizeKb(
                                                                                                                context
                                                                                                        )
                                                                                },
                                                                                colors =
                                                                                        ButtonDefaults
                                                                                                .filledTonalButtonColors(
                                                                                                        containerColor =
                                                                                                                DeepRecordingCrimson,
                                                                                                        contentColor =
                                                                                                                RecordingCrimson
                                                                                                ),
                                                                                modifier =
                                                                                        Modifier.fillMaxWidth(
                                                                                                0.72f
                                                                                        )
                                                                        ) { Text("Clear CSV") }
                                                                }
                                                        }
                                                }
                                        }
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
                Toast.makeText(
                                context,
                                "Enable Alarms and reminders for LucidWatch",
                                Toast.LENGTH_LONG
                        )
                        .show()
                context.startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM))
                return false
        }
        return true
}
