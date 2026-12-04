# Claude NightShift (Android starter project)

A minimal Kotlin Android Studio project for a one-time scheduled Claude prompt.

## Important behavior and limitations

- The user configures a Claude conversation URL, local time, and prompt.
- An exact Android alarm marks the task pending and posts a notification.
- If the phone is locked, it waits; the app does not unlock the phone or bypass the lock screen.
- An enabled Accessibility Service can observe unlock and *attempt* to open the configured URL in Chrome.
- Android background-activity launch restrictions, Chrome behavior, Claude's web UI, and accessibility-tree changes can prevent this from working unattended.
- This starter intentionally enters text only when it finds an editable node. It does **not** auto-click Send, because reliably identifying Claude's Send button requires device testing and can otherwise submit to the wrong control.
- Shared `claude.ai/share/...` URLs are generally read-only. Use an authenticated original conversation URL such as `https://claude.ai/chat/...`.
- You must already be signed in to Claude in Chrome.
- This does not circumvent Claude usage limits or provide extra quota. It only schedules a user-authorized prompt submission.

## Build

1. Install Android Studio (current stable) and Android SDK Platform 35.
2. Open this folder in Android Studio.
3. Let Gradle sync.
4. Connect your Pixel with USB debugging enabled, or use an emulator.
5. Build > Build Bundle(s) / APK(s) > Build APK(s).

The APK will be created at:
`app/build/outputs/apk/debug/app-debug.apk`

## Setup on the phone

1. Install and open Claude NightShift.
2. Grant notification permission.
3. Allow exact alarms when Android requests it.
4. In the app, tap **Open Android permissions** and enable Claude NightShift under Accessibility.
5. Sign in to Claude in Chrome.
6. Configure the original chat URL, schedule time, and prompt; tap Schedule automation.
7. Keep the phone powered and connected. Do not disable your screen lock.

## Security

Accessibility access is powerful. Enable it only for this app if you trust the source code. Do not enter Claude passwords or session tokens into this app.
