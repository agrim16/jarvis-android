# JARVIS for Android

A fresh Kotlin/Jetpack Compose Android assistant project. This repository is independent of Arthur.

## Foundation
- Dark navy/cyan assistant UI.
- User-started microphone foreground service with persistent notification.
- Repeated Android SpeechRecognizer sessions, wake phrase handling, local app launching and arithmetic.
- SMS composer handoff for review; no silent message sending.

## Android limitations
Android restricts always-on microphone use and background activity launches. Start voice mode while the app is visible, grant microphone permission, and keep the foreground notification enabled. Samsung battery management can affect reliability. On wake, JARVIS attempts to foreground its screen and posts a notification fallback. Screen-off/locked behavior is not guaranteed.

Recognition depends on the device speech service; offline availability varies. This is a working starter foundation, not a custom low-power DSP hotword engine.

## Build
Use Android Studio or the included GitHub Actions workflow. Successful builds upload a debug APK artifact.