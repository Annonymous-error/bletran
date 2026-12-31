# Woofer BT Receiver (`com.bletran.receiver`)

Turns a rooted Android 7.1 (LineageOS 14.1 / Resurrection Remix) phone — verified on **Samsung Galaxy On7 (`SM-G600FY`)** — into a **Bluetooth A2DP Sink** audio receiver so other phones can pair and stream audio to its **3.5 mm headphone/woofer jack**.

## How it works
1. Embeds `assets/a2dp_sink_overlay.apk` (`com.bletran.a2dpsink.overlay`), an OMS/RRO resource overlay targeting `com.android.bluetooth` to enable `profile_supported_a2dp_sink` and `profile_supported_avrcp_controller`.
2. Uses root (`su`) to:
   - Install/enable the overlay (`OverlayManagerService`),
   - Enable `A2dpSinkService`, `AvrcpControllerService`, and `A2dpMediaBrowserService` components,
   - Set `persist.service.bt.a2dp.sink=true`,
   - Refresh OMS and restart Bluetooth so `bluetooth.default.so` starts in A2DP Sink mode and outputs decoded audio via `AudioTrack` to the 3.5 mm jack.
3. Runs `ReceiverService` as a foreground service with an optional partial wake lock and persistent discoverability.

## Build
```powershell
gradle -p e:\bletran assembleDebug
```
Output APK: `e:\bletran\app\build\outputs\apk\debug\app-debug.apk`.
