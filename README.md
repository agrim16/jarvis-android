# JARVIS for Android

A standalone Kotlin + Jetpack Compose Android assistant. This repository is independent of Arthur.

## Included
- Dark navy/cyan assistant interface with conversation history.
- Foreground microphone service, Hey Jarvis phrase detection and live partial transcript display.
- Android speech recognition with repeated recognition sessions.
- Local command engine: app launch, arithmetic, notes, alarms, timers, web search, maps, date/time, camera, Android settings, dialler and SMS composer handoff.
- Text-to-speech replies.
- Optional OpenAI-compatible chat endpoint; local commands work without an API key.
- API key encrypted with Android Keystore; conversation history stored locally.

## Optional AI setup
Open JARVIS → Settings and provide:
- API base URL, e.g. `https://openrouter.ai/api/v1`
- A model ID supported by your provider
- Your API key

The app calls the OpenAI-compatible `/chat/completions` endpoint. Model availability and provider pricing can change; check your provider before use. No API key is bundled in the APK.

## Voice and Android restrictions
Start voice mode while JARVIS is visible and grant microphone permission. Android requires an ongoing microphone foreground-service notification. Android 10+ restricts apps from launching activities from the background; JARVIS attempts to bring up its UI on wake, can show an optional floating wake panel when the user grants overlay permission, and also posts a notification to open it. Screen-off/locked behavior depends on Android and device settings. Samsung battery optimization may need to be set to Unrestricted.

The Android speech-recognition provider controls recognition quality and offline availability. This version uses the system recognizer; it is not a custom low-power DSP hotword engine. Continuous hotword availability is therefore subject to the provider's session behavior and Android power management.

## Privacy
Voice recognition is handled by the device's configured Android speech service. If AI is configured, the text you send to JARVIS and recent conversation context are sent to the selected AI provider. The API key is encrypted at rest using Android Keystore. Local commands and saved notes remain on-device.

## Build
The GitHub Actions workflow builds a debug APK and uploads it as the `JARVIS-debug` artifact.
