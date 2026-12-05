# Videvo
**Record the vibe.** Native Android 16 camera recorder designed to coexist with music playback and multitasking.

## v0.4.0 — reliability hotfix
- Recording service binds only VideoCapture, independent of the Activity and preview. During capture the UI displays actual recording progress, not a live viewfinder.
- Default 1080p SDR, automatic FPS; startup fallback to a safe profile with microphone retained.
- CameraX 1.5.2; audio state diagnostics; video-only fallback is explicitly opt-in.
- Recording is marked confirmed only when bytes and duration advance. Final MP4 is checked for video and duration; last verified video can be opened.
- Local diagnostic log includes camera state, audio state, output metadata and error codes. No upload or audio focus requests.
- Real-device acceptance test: play Deezer, start recording, wait for REC, switch to Deezer, record 20 s, stop from notification, play the last video. Repeat with mic disabled to isolate audio issues. If Deezer SongCatcher or another app uses the microphone, Android may silence Videvo. No app can override Android capture priority.

## v0.3.0
- HLG10 HDR recording on supported cameras; SDR fallback.
- Live zoom, exposure compensation, torch and tap-to-focus in viewfinder and during capture.
- SDK setup action v4 with explicit platform-tools and Ubuntu 24.04 runner.

## v0.2.0
- Live viewfinder before and during recording, dark camera UI, saved preferences.
- Auto / UHD / FHD / HD quality with fallback; automatic / 30 / 60 FPS requests; optional supported stabilization.
- Live microphone level and recorded file size. Device capabilities determine actual recording format.
- Android SDK setup in GitHub Actions.

## Core features
- CameraX, highest supported SDR video resolution, front/rear camera, microphone.
- Explicit user-initiated recording with a camera + microphone foreground service and visible notification with Stop.
- No audio focus requests, no internet permission, no hidden capture.
- MP4 files in Movies/Videvo via MediaStore.

## Build
Open in Android Studio with Android SDK 36, JDK 17 and Gradle 8.13, or run `gradle :app:assembleDebug`. GitHub Actions builds a debug APK and uploads it as an artifact. The Gradle wrapper is not yet included.

## Test on a real device
1. Start music on the phone speaker.
2. Open Videvo and grant the three requested permissions.
3. Tap Start recording again; verify the system privacy indicators and notification.
4. Switch apps and verify music still plays; stop from the notification.
5. Open the saved clip and check image quality, ambient microphone audio, duration and orientation.

## Limitations
Manual HEVC selection and direct internal playback audio capture are not yet implemented. HLG10 requires supported camera/encoder combinations; SDR fallback may occur. Requested FPS is not guaranteed; the camera may fall back to automatic FPS. The microphone records ambient sound, including audible speaker music. Internal music capture would require explicit MediaProjection consent, source-app permission and an audio mixing pipeline. Calls, competing camera/microphone apps, thermal limits and manufacturer restrictions can interrupt capture. Real-device testing is required. Record only with appropriate consent.

## References
- https://developer.android.com/develop/background-work/services/fgs/service-types
- https://developer.android.com/media/camera/camerax/video-capture
- https://developer.android.com/media/platform/av-capture
