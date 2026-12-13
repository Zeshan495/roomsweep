# RoomSweep: hidden camera detector for Android

RoomSweep helps travelers check a hotel room or rental for hidden cameras. It takes about 10 minutes when you arrive. It combines six checks, because each one catches different kinds of camera:

| # | Check | How it works |
|---|-------|--------------|
| 1 | **Wi-Fi camera scan** | Sweeps the local network for devices with video-stream ports (RTSP 554/8554, Dahua 37777, XMEye 34567, ONVIF 8000/8899, RTMP 1935). Performs a real RTSP handshake, reads web-panel banners and titles, and queries UPnP/SSDP device descriptions. Matches results against known camera brands and firmware signatures, then ranks each device **High / Check / Low**. |
| 2 | **Lens glint finder** | Turns on the flashlight and analyzes the camera feed live. A camera lens reflects light straight back as a tiny, sharp glint. The detector finds small, high-contrast bright points that persist across frames and circles them. |
| 3 | **Night-vision IR finder** | Many hidden cameras light the room with infrared LEDs you can't see. Phone cameras (often the front one) can see them. It uses the same automatic spot detection and includes a TV-remote self-test. |
| 4 | **Magnetic sweep** | Uses the magnetometer like a metal detector. It calibrates to the room, then beeps faster near powered electronics. |
| 5 | **Bluetooth sweep** | Lists nearby BLE devices with signal strength and flags names used by spy or IP cameras. |
| 6 | **Physical checklist** | Covers the places where cameras are actually found, the mirror test, and what to do if you find one. |

**Privacy:** everything runs on the phone. There are no accounts, analytics or uploads, and the network scan only talks to devices on your local network.

## Install

1. Open the **[Releases](../../releases)** page and download `RoomSweep-v1.0.0.apk` on your Android phone.
2. Open it and allow "Install unknown apps" for your browser when asked.
3. Requires Android 8.0+.

Every push to `main` also builds an APK. You'll find it under **Actions → latest run → Artifacts**.

## Build it yourself

Open the folder in Android Studio (Koala or newer) and press Run. You can also build from the command line with Gradle 8.9+ and JDK 17:

```bash
gradle assembleRelease
# → app/build/outputs/apk/release/app-release.apk
```

To publish a new version, bump `versionName` in `app/build.gradle.kts`, then:

```bash
git tag v1.1.0 && git push origin v1.1.0
```

## Limitations (read this)

No app can prove a room is camera-free.
- Hotels often isolate guests on Wi-Fi, so the network scan may only see the router. A camera can also use its own hotspot, mobile data, or record to an SD card.
- Some phones filter infrared on both cameras.
- The magnetometer also reacts to speakers, chargers, metal and wiring.

Use all the checks together, and trust your eyes.

## Tech

Kotlin · Jetpack Compose · Material 3 · CameraX · Coroutines. Release builds are signed with the debug key so they install directly. Use your own keystore before publishing to Google Play.

## License

MIT
