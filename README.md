

<div align="center">
  <img src="app/src/main/res/mipmap-hdpi/ic_launcher_round.png" alt="LucidWatch Icon" width="150" />
  <h1>LucidWatch</h1>
  <p><strong>Standalone Lucid Dreaming, Reality Checks &amp; Biometric REM Cues for Wear OS</strong></p>
  <p>
    <img src="https://shields.io" alt="Wear OS" />
    <img src="https://shields.io" alt="Galaxy Watch7" />
    <img src="https://shields.io" alt="Compose M3" />
  </p>
</div>


**A standalone lucid-dream journal, wake-anchored reality-check scheduler, and biometric REM cue app for Wear OS.** Capture dreams immediately upon waking, customize your daytime reality-check frequency anchored to your real wake-up time, and receive overnight vibration cues triggered by real-time heart rate and stillness detection—all directly on your watch.

> **Made for the Samsung Galaxy Watch7.** LucidWatch runs standalone on the watch itself and requires no companion phone app or internet connection.

## Preview

<div align="center">
  [<video src="https://github.com/user-attachments/assets/b034f68b-e5fc-451e-97f5-b4e5e7ff2225
" controls width="240">
    Your browser does not support the video tag. <a href="docs/lucidwatch.mp4">Watch demo video</a>.
  </video>]
</div>

<br/>

<table>
  <tr>
    <td align="center" width="33%">
      <strong>Tab 1 · Reality Checks</strong><br/>
      <img src="docs/tab1.png" width="200" alt="Reality Checks Tab" /><br/>
      <sub>Toggle daytime checks and adjust frequency (1–24/day) with semicircular + / − controls.</sub>
    </td>
    <td align="center" width="33%">
      <strong>Tab 2 · Overnight REM</strong><br/>
      <img src="docs/tab2.png" width="200" alt="Overnight REM Tab" /><br/>
      <sub>Enable biometric REM cues and view last night's sleep onset and triggered REM timestamps.</sub>
    </td>
    <td align="center" width="33%">
      <strong>Tab 3 · Dream Recorder</strong><br/>
      <img src="docs/tab3.png" width="200" alt="Dream Recorder Tab" /><br/>
      <sub>One-tap voice capture upon waking, playback controls, and two-tap safe deletion.</sub>
    </td>
  </tr>
</table>

## What it does

LucidWatch is organized into **three horizontal swipeable tabs** designed in a low-glare **Night Horology** dark palette (`#0B0B0D` Obsidian Black, `#16161A` Velvet Graphite, `#9D4EDD` Amethyst Purple, and `#D4A324` Mustard Gold):

### ☀️ Tab 1: Wake-anchored daytime reality checks
- Toggle **Reality Checks** on or off using the central pill switch to automatically schedule reminders across your **16-hour waking window**, starting from the exact timestamp Health Services detects you woke up (with a 20-minute initial buffer).
- Adjust your daily reminder frequency anytime from **1 to 24 checks per waking day** (default: **5**) using the semicircular **+ / −** controls above and below the main switch.
- Reminders are stratified into equal time slices across your waking day with randomized jitter so they never cluster or feel predictable.
- Each reminder delivers a short two-pulse vibration (second pulse stronger) and automatically skips if you are charging or taking a daytime nap.

### 🌌 Tab 2: Biometric overnight REM cues
- Toggle **Overnight REM** to combine passive sleep-onset detection with low-power biometric sampling.
- Once nighttime sleep begins (`20:00–05:00`), LucidWatch wakes every **5 minutes** via exact alarms to briefly sample:
  - **Heart Rate (`Sensor.TYPE_HEART_RATE`)** — detects surges of **≥ +4 BPM** above your rolling 45-minute baseline minimum.
  - **Wrist Stillness (`Sensor.TYPE_ACCELEROMETER` & `Sensor.TYPE_STEP_COUNTER`)** — verifies muscle atonia (`movement std < 0.08` and `steps delta ≤ 5`).
- After **90 minutes** of sleep and **2 consecutive 5-minute confirmations**, LucidWatch delivers a progressively stronger three-pulse vibration cue (with a **45-minute cooldown** between cycles so you aren't woken repeatedly during the same REM period).
- The **Last Night REM log card** displays your sleep onset time alongside all REM cue timestamps triggered overnight.
- Biometric sampling stops automatically when the watch detects you are awake.

### 🎙️ Tab 3: Dream voice recorder & journal
- Tap the circular **RECORD** medallion right after waking to capture a voice note; tap **STOP** to save it locally on the watch.
- Browse saved recordings in the **Recordings** list below the medallion and tap any card to play or stop playback.
- Tap the trash icon inside a recording card twice within 3 seconds to safely delete an entry.
- All audio files are stored privately inside the app's local storage.

> **A note on sleep and REM detection:** LucidWatch uses Wear OS Health Services for passive sleep/wake transitions (`USER_ACTIVITY_ASLEEP`) and hardware sensors (`SensorManager`) for 5-minute heart rate and movement snapshots. While tuned against overnight Galaxy Watch7 biometric data, this is a personal lucid-dreaming tool and not a medical sleep-stage monitor.

## Battery and alarm behavior

LucidWatch is engineered to work even in **Battery Saver (`ECONOMY`)** mode without continuous background polling:

- **Awake:** Zero active sensor polling; the watch's low-power MCU monitors sleep state passively.
- **Asleep:** Wakes briefly every 5 minutes using `setExactAndAllowWhileIdle` with a short partial wake lock (~2–18 seconds) to read heart rate, accelerometer variance, and step counter deltas, then immediately releases the sensors.
- **Charging / Awake:** Automatically cancels overnight sampling and skips vibrations while charging.

## Permissions

LucidWatch requests permissions only when you enable the corresponding feature:

- **Microphone (`RECORD_AUDIO`)** — recording dream voice notes.
- **Physical activity (`ACTIVITY_RECOGNITION`)** — passive sleep/wake detection and step counter snapshots.
- **Heart rate & Body sensors (`READ_HEART_RATE`, `BODY_SENSORS`, `BODY_SENSORS_BACKGROUND`)** — sampling heart rate during sleep to detect REM surges.
- **Alarms and reminders (`SCHEDULE_EXACT_ALARM`)** — scheduling wake-anchored daytime checks and 5-minute overnight biometric intervals.
- **Vibration (`VIBRATE`) & Wake lock (`WAKE_LOCK`)** — delivering tactile cues and completing brief sensor reads while the screen is off.

If a runtime permission is denied permanently, LucidWatch directs you to the watch's app settings screen.

## Install on your watch

### Install the debug APK

1. Build the APK using the steps below.
2. Enable **Developer options** and **Wireless debugging** on the Galaxy Watch7.
3. Pair your computer with the watch (`adb pair <IP>:<PAIRING_PORT> <CODE>`) and connect (`adb connect <IP>:<PORT>`).
4. Install the APK and grant sensor/alarm permissions via ADB:

```powershell
adb install -r "app\build\outputs\apk\debug\app-debug.apk"
adb shell pm grant com.lucidwatch android.permission.BODY_SENSORS
adb shell pm grant com.lucidwatch android.permission.ACTIVITY_RECOGNITION
adb shell pm grant com.lucidwatch android.permission.health.READ_HEART_RATE
adb shell appops set com.lucidwatch SCHEDULE_EXACT_ALARM allow
adb shell dumpsys deviceidle whitelist +com.lucidwatch
adb shell am start -n "com.lucidwatch/.MainActivity"
```

5. Open **LucidWatch** on the watch and toggle **Reality Checks** and **Overnight REM** on.

## Build from source

### Requirements

- Android Studio or a compatible Gradle setup
- JDK 17 or newer (built with JDK 21)
- Android SDK Platform 37 (`compileSdk = 37`, `minSdk = 30`, `targetSdk = 37`) with Jetpack Compose for Wear OS Material 3 (`androidx.wear.compose:compose-material3`)
- Internet access for initial Gradle dependency resolution

### Windows

From the repository root, build a debug APK with:

```powershell
.\gradlew.bat assembleDebug
```

The APK is created at:

```text
app/build/outputs/apk/debug/app-debug.apk
```

The Android app namespace and application ID are `com.lucidwatch`.

## Privacy

Dream voice recordings, biometric baseline history, and sleep schedules are stored strictly locally on the watch in private app storage. LucidWatch contains no analytics, cloud sync, or phone companion telemetry.

## Current limitations

- REM detection relies on heart rate elevation above a rolling 45-minute baseline combined with wrist stillness; individual resting heart rate patterns or loose watch straps can affect trigger sensitivity.
- Passive sleep/wake onset depends on Galaxy Watch7 Health Services event delivery, which may report transitions in batches.
- A debug APK is intended for personal sideloading; public Play Store distribution requires a release signing key and health-permission declaration review.
