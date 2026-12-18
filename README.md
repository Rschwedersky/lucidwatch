<h1>
  <img src="app/src/main/res/mipmap-hdpi/ic_launcher_round.png" alt="LucidWatch Icon" width="38" align="center" />
  LucidWatch
</h1>

**A standalone lucid-dream journal and gentle reminder app for Wear OS.** Capture a dream as soon as you wake, build a daytime reality-check habit, and optionally try scheduled vibration cues during the night—all from your watch.

> **Made for the Samsung Galaxy Watch7.** LucidWatch runs on the watch itself and does not require a companion phone app.

## What it does

### 🎙️ Dream voice journal
- Tap **Record a dream** to record a voice note after waking.
- Tap again to stop and save the recording on the watch.
- Browse saved recordings in **Dream journal** and tap one to play or stop playback.
- Recordings are stored privately in the app's local storage.

### ☀️ Daytime reality checks
- Enable **Reality Checks** to schedule a gentle reminder while you're awake.
- Reminders are randomly spaced about **45–105 minutes** apart, within the app's **08:00–23:00** daytime window.
- Each reminder is a short two-pulse vibration; the second pulse is stronger.
- When the watch reports that you are asleep, the reminder receiver skips the vibration.

### 🌌 Optional overnight vibration cues
- Enable **Overnight cues** to use the watch's Health Services sleep/activity events.
- For a detected nighttime sleep start, the app schedules up to three cues at **5 hours**, **6 hours 15 minutes**, and **7 hours 15 minutes** after sleep begins.
- Each cue is a three-pulse vibration that becomes progressively stronger.
- Cues are cancelled when the watch reports that you are awake.
- The sleep card shows the latest recorded sleep start, planned cue times, and the next daytime reminder (when enabled).

> **A note on sleep detection:** The watch must provide the relevant Health Services user-activity state, and LucidWatch needs **Activity recognition** permission. Sleep detection is event-based, not a medical sleep-stage monitor; cue timing is estimated from sleep start and does not confirm that you are in REM sleep. If the device does not support the sleep state or does not deliver an update, automatic cues might not be scheduled or daytime suppression may use an outdated sleep state.

## Battery and alarm behavior

LucidWatch does not continuously poll for sleep or keep recording in the background. It uses passive Health Services updates and scheduled alarms. Daytime and nighttime reminders use Android's exact-while-idle alarm API, and the app checks **Alarms and reminders** access before enabling them.

On first launch, LucidWatch offers an optional Android battery-optimization exemption request. If you skip it, a **Background settings** chip remains available in the app until you grant the exemption. Accepting it may improve scheduled reminder delivery and can increase battery use. Android and Samsung may still enforce other Battery Saver restrictions; no app can guarantee alarm or Health Services delivery in every power mode. Android also limits exact-while-idle alarm frequency while idle, so the daytime interval is intentionally no shorter than 45 minutes. Test the behavior on your watch before relying on it.

## Permissions

LucidWatch asks for permissions only when you turn on the related feature:

- **Microphone** — recording a dream voice note.
- **Activity recognition** — registering for passive sleep/activity updates.
- **Alarms and reminders** — scheduling exact daytime and overnight cues.
- **Vibration** — delivering reminders and cues.

If a runtime permission is denied permanently, the app directs you to LucidWatch's app settings rather than repeatedly prompting. You can change permissions later in the watch's Settings app.

The optional battery-optimization exemption is separate from runtime permissions and is only requested after tapping **Allow background** in the first-launch explanation or **Background settings** in the app. Android/Google Play limits which app categories may request this exemption; review current Play policy before publishing.

## Install on your watch

### Install the debug APK

1. Build the APK using the steps below.
2. Enable **Developer options** and **Wireless debugging** on the Galaxy Watch7.
3. Pair your computer with the watch using the pairing address and pairing code shown on the watch. Then connect using the separate wireless debugging address and port.
4. Install `app/build/outputs/apk/debug/app-debug.apk` with Android Debug Bridge (ADB), or transfer the APK to the watch using your preferred sideloading method.
5. Open **LucidWatch** on the watch and grant permissions when enabling recording or reminders.

Wireless debugging pairing and connection use different watch-reported ports; use the values currently shown in the watch's Wireless debugging screen. Never share its pairing code publicly.

## Build from source

### Requirements

- Android Studio or a compatible Gradle setup
- JDK 17 or newer (the project has been built with JDK 21)
- Android SDK Platform 36 and Build Tools 36.0.0
- Internet access for the first Gradle dependency resolution

The project uses Android Gradle Plugin **9.1.1**, Gradle **9.3.1**, Kotlin **2.2.10**, and Wear Compose Material **1.5.0**.

### Windows

From the repository root, build a debug APK with:

```powershell
.\gradlew.bat :app:assembleDebug
```

The APK is created at:

```text
app/build/outputs/apk/debug/app-debug.apk
```

The Android app namespace and application ID are `com.lucidwatch`. The manifest identifies this as a standalone Wear OS app.

## Privacy

Dream recordings and app preferences are stored locally on the watch by this app. The app does not include a phone companion or cloud-sync feature.

## Current limitations

- The overnight cues are time-after-sleep estimates, **not actual REM-stage detection**.
- Passive sleep/activity detection depends on Watch7 Health Services support, permission, and event delivery.
- Battery Saver or vendor power-management settings may delay or suppress background behavior.
- A debug APK is for personal testing. Public distribution requires a release signing key and appropriate Play Store preparation.
