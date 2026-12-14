# RoomSweep: hidden camera detector for Android

RoomSweep helps travellers check a hotel room or rental for hidden cameras. It runs entirely on the phone. There are no accounts, no analytics and no uploads.

**Step 1: Full room scan (20–60 seconds).** Three automatic checks run at once and produce one risk report:

| Check | What it looks for | Why it works |
|---|---|---|
| **Nearby Wi-Fi networks** | Hotspot names used by camera apps (`IPC-…`, `HDWiFiCam`, `MV12345…` for V380, `GW_AP…` for Yoosee, `LookCam`, `ycc365`, `…-Cam`, and others). Also checks the maker of each radio, using the first half of its MAC address, against an **offline list of 930+ IEEE-registered prefixes**: camera makers (Hikvision, Dahua, EZVIZ, Imou, Uniview, Reolink, Wyze, Arlo, Ring, Blink, TVT, Raysharp and more) and the Wi-Fi chips used by cheap spy cams (AltoBeam, iComm, Beken, Espressif, Tuya, Bouffalo, Ingenic, SigmaStar, Goke). | Many cheap cameras create their own hotspot so the owner can watch them directly. A camera's radio broadcasts its MAC address to every phone nearby, even when the hotel isolates guests on Wi-Fi. A spy cam with a disguised hotspot name such as `TPLink-1234` is still flagged if its radio is a camera chip. |
| **Devices on this Wi-Fi** | **ONVIF WS-Discovery** (the IP-camera standard), **UPnP/SSDP** device descriptions, **mDNS/Bonjour** (`_rtsp`, `_axis-video`, HomeKit camera category), and the **XMEye/Xiongmai** and **Dahua** broadcast search protocols used by most cheap cameras and DVRs. It then runs a TCP sweep of the subnet (up to a /22) on camera ports: RTSP 554/8554, ONVIF 8899, Dahua 37777, XMEye 34567, Hikvision 8000, RTMP 1935, Reolink 9000, Tuya 6668, and web 80/81/8080/5000. It performs a real **RTSP handshake** and reads web-panel banners and titles. | Cameras on the same network answer these protocols. Android 10+ hides the ARP table, so presence is inferred from TCP replies (a refused connection also proves a host). The scan is bound to the Wi-Fi network even when Android prefers mobile data, which happens before you log in to a captive portal. |
| **Bluetooth** | Camera names. Also flags manufacturer IDs and service UUIDs of camera-module makers from the Bluetooth SIG lists: Tuya, Espressif, Wyze, and Imilab (the maker of Xiaomi cameras). | Many cheap cameras use a BLE chip for setup. This is a supporting check. |

The report shows each finding with its evidence, approximate distance (from signal strength), checks that could not run and how to fix them (location off, Bluetooth off, not on Wi-Fi, and so on), and what to do next.

**Steps 2–4: Guided manual sweep**

* **Lens finder.** Uses the back camera with the flashlight **blinking**. A hidden lens bounces the flash straight back to the phone, because the flash sits right next to the phone's camera. A point that appears with the flash and disappears without it is circled red. Lamps and LEDs stay on in both phases and are circled amber, which removes the main source of false alarms. Exposure is lowered so only retro-reflections stay saturated. Small size, contrast against the surroundings, shape and persistence filters reject glossy surfaces.
* **Night-vision IR finder.** Detects small bright points in a dark room. It includes a TV-remote test first, because most modern phones filter infrared.
* **Physical checklist.** Covers the places cameras are actually found, the mirror test, and what to do if you find one.
* Optional **magnetic sweep**. A close-range magnetometer reading. It calibrates with a median baseline, is insensitive to rotation, pauses when you leave the screen, and shows honest limits.

## Limitations (read this)

No app can prove a room is camera-free.

* A camera that records to an SD card, uses mobile data, or sits on a network you can't join emits nothing the network checks can see. For those, the lens finder and your eyes are the only tools.
* Hotels often isolate guests on Wi-Fi. Then only the router is visible, and the report says so.
* MAC prefixes identify the chip maker, not the product. Espressif or Tuya chips are also in smart plugs and bulbs, so these are rated "check", not "likely camera". Devices with randomized MAC addresses can't be looked up.
* Android allows only 4 Wi-Fi scans every 2 minutes, and listing nearby networks needs the precise Location permission with location turned on. RoomSweep never reads your location.
* Lens detection with a phone is limited. Researchers testing the time-of-flight based LAPD system found that people searching by eye found only 46% of hidden cameras. Phone apps built on the same reflection idea work best from 1–3 m away, aimed straight at the object. Shiny screws and glass also glint, so inspect every red circle yourself.
* The magnetometer reacts to speakers, chargers, metal and wiring. A tiny camera board barely registers.

## Install

1. Open the **[Releases](../../releases)** page and download the latest `RoomSweep-v*.apk` on your Android phone.
2. Open it and allow "Install unknown apps" for your browser when asked. Android 8.0 or newer is required.

Every push to `main` also builds an APK. You'll find it under **Actions → latest run → Artifacts**.

## Build it yourself

Use JDK 17 and Gradle 8.9 or newer. You can also open the folder in Android Studio (Koala or newer):

```bash
gradle assembleRelease          # → app/build/outputs/apk/release/app-release.apk
gradle testReleaseUnitTest      # JVM tests for all detection logic
```

To publish a new version, bump `versionCode`/`versionName` in `app/build.gradle.kts` and push a `v*` tag. CI builds the APK and attaches it to a GitHub Release.

## Code layout

* `core/` contains all detection logic in plain Kotlin with no Android imports: OUI database (`OuiData.kt`, generated from the IEEE MA-L registry), Wi-Fi AP analysis, ONVIF/SSDP/mDNS/XMEye/Dahua/RTSP/HTTP protocol code, LAN scanner, evidence scoring, BLE rules, glint detector, magnetometer filter, and the combined report. It is covered by JUnit tests in `app/src/test`.
* `net/`, `wifi/`, `bluetooth/`, `camera/` and `sensors/` hold thin Android glue and the Compose screens.
* `scan/` contains the full-room-scan screen and view model.

## Sources

* Android Wi-Fi scanning rules (permissions and the 4-scans-per-2-minutes throttle): <https://developer.android.com/develop/connectivity/wifi/wifi-scan>
* LAPD (SenSys 2021). It reports that participants found only 46% of hidden cameras by eye. Summary: <https://www.kaspersky.com/blog/finding-spy-cameras-with-smartphone/43391/>
* SANS ISC, "How to Find Hidden Cameras in your AirBNB". Covers network surveys, port scans and the Wi-Fi survey: <https://isc.sans.edu/diary/How+to+Find+Hidden+Cameras+in+your+AirBNB/24834>
* How to detect IP cameras (MAC/OUI matching, RTSP/ONVIF ports, vendor discovery): <https://miloserdov.org/?p=5534>
* XMEye and Dahua discovery packet formats: python-dvr `DeviceManager.py`, <https://github.com/OpenIPC/python-dvr>
* IEEE OUI registry (via the `oui-data` npm package, December 2026) and Bluetooth SIG assigned numbers (via `bluetooth-numbers`).

## Tech

Kotlin · Jetpack Compose · Material 3 · CameraX · Coroutines. Release builds are signed with the debug key so they install directly. Use your own keystore before publishing to Google Play.

## License

MIT
