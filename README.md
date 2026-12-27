<h1>
  <img src="app/src/main/res/mipmap-hdpi/ic_launcher_round.png" alt="LucidWatch Icon" width="38" align="top" />
  LucidWatch
</h1>

**A standalone lucid-dream journal, wake-anchored reality-check scheduler, and biometric REM cue app for Wear OS.** Capture dreams immediately upon waking, customize your daytime reality-check frequency anchored to your real wake-up time, and receive overnight vibration cues triggered by real-time heart rate and stillness detection—all directly on your watch.

> **Made for the Samsung Galaxy Watch7.** LucidWatch runs standalone on the watch itself and requires no companion phone app or internet connection.

## What it does

### 🎙️ Dream voice journal
- Tap **Record a dream** to capture a voice note right after waking.
- Tap again to stop and save the recording locally on the watch.
- Browse saved recordings in **Dream journal** and tap any entry to play or stop playback.
- All audio files are stored privately inside the app's local storage.

### ☀️ Wake-anchored daytime reality checks
- Enable **Reality Checks** to automatically schedule reminders across your **16-hour waking window** starting from the exact timestamp Health Services detects you woke up (with a 20-minute initial buffer).
- Adjust your daily reminder frequency anytime from **1 to 24 checks per waking day** (default: **5**) using the **− / +** stepper controls.
- Reminders are stratified into equal time slices across your waking day with randomized jitter so they never cluster or feel predictable.
- Each reminder delivers a short two-pulse vibration (second pulse stronger) and automatically skips if you are charging or taking a daytime nap.
- The daytime summary card displays all remaining reality-check times scheduled for today.

### 🌌 Biometric overnight REM cues
- Enable **Overnight REM cues** to combine passive sleep-onset detection with low-power biometric sampling.
- Once nighttime sleep begins (`20:00–05:00`), LucidWatch wakes every **5 minutes** via exact alarms to briefly sample:
  - **Heart Rate (`Sensor.TYPE_HEART_RATE`)** — detects surges of **≥ +4 BPM** above your rolling 45-minute baseline minimum.
  - **Wrist Stillness (`Sensor.TYPE_ACCELEROMETER` & `Sensor.TYPE_STEP_COUNTER`)** — verifies muscle atonia (`movement std < 0.08` and `steps delta ≤ 5`).
- After **90 minutes** of sleep and **2 consecutive 5-minute confirmations**, LucidWatch delivers a progressively stronger three-pulse vibration cue (with a **45-minute cooldown** between cycles so you aren't woken repeatedly during the same REM period).
- **Last night REM cards** on the main screen display your sleep onset time alongside individual cards for every REM cue triggered overnight.
- Biometric sampling stops automatically when the watch detects you are awake.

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

5. Open **LucidWatch** on the watch and toggle **Reality Checks** and **Overnight REM cues** on.

## Build from source

### Requirements

- Android Studio or a compatible Gradle setup
- JDK 17 or newer (built with JDK 21)
- Android SDK Platform 35+ (compiled with `compileSdk = 35`, `minSdk = 30`, `targetSdk = 35`)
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
