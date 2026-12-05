# Videvo
**Record the vibe.** Native Android 16 camera recorder designed to coexist with music playback and multitasking.

## v0.1.0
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
This first prototype has no viewfinder, HDR controls, FPS control or direct internal playback audio capture. The microphone records ambient sound, including audible speaker music. Internal music capture would require explicit MediaProjection consent, source-app permission and an audio mixing pipeline. Calls, competing camera/microphone apps, thermal limits and manufacturer restrictions can interrupt capture. Real-device testing is required. Record only with appropriate consent.

## References
- https://developer.android.com/develop/background-work/services/fgs/service-types
- https://developer.android.com/media/camera/camerax/video-capture
- https://developer.android.com/media/platform/av-capture
