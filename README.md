<div align="center">

<img src=".github/social-preview.png" alt="RoomSweep – hidden camera detector for Android" width="720">

# RoomSweep: free hidden camera detector app for Android

**Find spy cameras in hotel rooms, Airbnbs and rentals with your phone. Open source, no ads, no tracking.**

[![Latest release](https://img.shields.io/github/v/release/Zeshan495/roomsweep?label=download%20APK&color=39FF88)](https://github.com/Zeshan495/roomsweep/releases/latest)
[![Build](https://github.com/Zeshan495/roomsweep/actions/workflows/build.yml/badge.svg)](https://github.com/Zeshan495/roomsweep/actions/workflows/build.yml)
[![Android 8.0+](https://img.shields.io/badge/Android-8.0%2B-3DDC84?logo=android&logoColor=white)](#install)
[![Kotlin](https://img.shields.io/badge/Kotlin-Jetpack%20Compose-7F52FF?logo=kotlin&logoColor=white)](#tech)
[![License: MIT](https://img.shields.io/badge/license-MIT-blue)](LICENSE)

[**Download the APK**](https://github.com/Zeshan495/roomsweep/releases/latest) · [Website](https://zeshan495.github.io/roomsweep/) · [How it works](#step-1-full-room-scan) · [FAQ](#faq)

</div>

---

RoomSweep is a **hidden camera detector** and **spy camera finder** for Android. It helps travellers check a hotel room or Airbnb in about 10 minutes. It scans **nearby Wi-Fi hotspots** and **devices on the room's Wi-Fi** (ONVIF, RTSP, UPnP, mDNS) and **Bluetooth**. It also uses the flashlight to spot **camera lens reflections** and the phone camera to see **infrared night-vision LEDs**, then walks you through a physical checklist. Using several methods together catches far more cameras than any one detector app trick.

## Step 1: Full room scan

RoomSweep helps travellers check a hotel room or rental for hidden cameras. It runs entirely on the phone. There are no accounts, no analytics and no uploads.

**20–60 seconds.** Three automatic checks run at once and produce one risk report:

| Check | What it looks for | Why it works |
|---|---|---|
| **Nearby Wi-Fi networks** | Hotspot names used by camera apps (`IPC-…`, `HDWiFiCam`, `MV12345…` for V380, `GW_AP…` for Yoosee, `LookCam`, `ycc365`, `…-Cam`, and others). Also checks the maker of each radio, using the first half of its MAC address, against an **offline list of 930+ IEEE-registered prefixes**: camera makers (Hikvision, Dahua, EZVIZ, Imou, Uniview, Reolink, Wyze, Arlo, Ring, Blink, TVT, Raysharp and more) and the Wi-Fi chips used by cheap spy cams (AltoBeam, iComm, Beken, Espressif, Tuya, Bouffalo, Ingenic, SigmaStar, Goke). | Many cheap cameras create their own hotspot so the owner can watch them directly. A camera's radio broadcasts its MAC address to every phone nearby, even when the hotel isolates guests on Wi-Fi. A spy cam with a disguised hotspot name such as `TPLink-1234` is still flagged if its radio is a camera chip. |
| **Devices on this Wi-Fi** | **ONVIF WS-Discovery** (the IP-camera standard), **UPnP/SSDP** device descriptions, **mDNS/Bonjour** (`_rtsp`, `_axis-video`, HomeKit camera category), and the **XMEye/Xiongmai** and **Dahua** broadcast search protocols used by most cheap cameras and DVRs. It then runs a TCP sweep of the subnet (up to a /22) on camera ports: RTSP 554/8554, ONVIF 8899, Dahua 37777, XMEye 34567, Hikvision 8000, RTMP 1935, Reolink 9000, Tuya 6668, and web 80/81/8080/5000. It performs a real **RTSP handshake** and reads web-panel banners and titles. | Cameras on the same network answer these protocols. Android 10+ hides the ARP table, so presence is inferred from TCP replies (a refused connection also proves a host). The scan is bound to the Wi-Fi network even when Android prefers mobile data, which happens before you log in to a captive portal. |
| **Bluetooth** | Camera names. Also flags manufacturer IDs and service UUIDs of camera-module makers from the Bluetooth SIG lists: Tuya, Espressif, Wyze, and Imilab (the maker of Xiaomi cameras). | Many cheap cameras use a BLE chip for setup. This is a supporting check. |

The report shows each finding with its evidence, can be **shared as text** (to send to the property, the platform or the police), and shows approximate distance (from signal strength), checks that could not run and how to fix them (location off, Bluetooth off, not on Wi-Fi, and so on), and what to do next.

## New since check-in

The first Full room scan in a room is saved on the phone as a **check-in snapshot** of nearby Wi-Fi networks and devices on the room's Wi-Fi. Scan again later, for example at night or after housekeeping, and anything that wasn't there at check-in is flagged as **"New since check-in"**, even if it looks harmless on its own. A camera switched on after you arrived stands out this way.

* To avoid noise from scans that miss weak signals, harmless-looking networks only count when they are close by.
* Snapshots expire after 14 days. You can also tap *"I'm in a different room now"* to start fresh.

## Find it: locate a suspicious device

Tap **◎ Find it** on any flagged result:

* **Wi-Fi hotspot or Bluetooth device.** You get a live signal meter with Geiger-counter beeps that speed up as you get closer. It shows ▲ getting closer / ▼ moving away arrows, the strongest reading so far, and a plain-language distance ("within about 1 m"). Readings are median-filtered so single noisy samples don't fool you. Turn slowly in a circle (your body blocks the signal), walk toward the strongest direction, then search everything within arm's reach.
  * Android normally allows only 4 Wi-Fi scans every 2 minutes. For a live Wi-Fi meter, turn off **Developer options → Wi-Fi scan throttling** during the sweep. The app explains how and links straight to it.
* **Device on the hotel Wi-Fi.** The phone can't measure that device's signal, so RoomSweep runs the **unplug test**. It checks every 1.5 s whether the device still answers, shows ONLINE / OFFLINE, and logs the exact time it drops off. Unplug items one at a time; the one that makes it go offline is the camera. Battery-powered cameras won't drop off, so use the lens finder for those.

## Detection rules that update themselves

Besides its built-in lists, the app downloads [`signatures/signatures.json`](signatures/) from this repository each time it opens. New camera hotspot names, MAC prefixes and Bluetooth names added there reach every user without an app update ([how to add rules](signatures/README.md)). Found a camera RoomSweep missed? [Report it](../../issues/new?template=camera-signature.md).

## Phone check and problem reports

*Home → "Phone check & report a problem"* shows everything on your phone that affects detection: flashlight, gyroscope, location, Wi-Fi scan throttling, permissions and more, each with what it means. It also includes a 1-minute lens-finder self-test. One tap opens a pre-filled GitHub issue, or lets you share or copy the report.

If the app ever crashes, the next launch offers to report it. The report contains only technical details, and nothing is sent unless you choose to send it.

## Steps 2–4: Guided manual sweep

* **Lens finder.** Uses the back camera with the flashlight **blinking**. The flash sits right next to the camera lens, so a hidden lens bounces it straight back. Three checks separate real lenses from everything else that shines:
  1. **Flash difference.** Each flash-on frame is compared with the most recent flash-off frame. A lens is bright only with the flash (red circle); lamps, LEDs and lit glossy surfaces are bright in both (amber, never red). The comparison follows the scene with the gyroscope, so it still works while you pan.
  2. **Motion tracking.** The gyroscope keeps each point's identity while you move. Frames taken while turning fast, which are blurred, are skipped, and the app tells you to hold steady.
  3. **Viewpoint check.** A camera lens keeps reflecting over a range of angles, while a shiny screw or glossy surface glints only at one exact angle. A point that blinks with the flash in 3+ cycles **and** keeps reflecting after you step sideways (4°+ change in viewing angle) becomes a solid **LENS?** marker, with a vibration and a beep.

  Exposure is lowered so only retro-reflections stay saturated, and size, contrast and shape filters reject glossy areas and streaks. Extra controls: **zoom up to 8×** for objects across the room, **tap to focus**, a "turn the lights off" warning in bright rooms, and **Save photo (evidence)**. That saves the current view with the markers and a timestamp to *Pictures/RoomSweep* (Android 10+).
* **Night-vision IR finder.** Detects small bright points in a dark room. Points with a **purple tint** or arranged as a **ring of several dots** (typical night-vision LED arrays) get a purple **IR** marker. It includes a TV-remote test first, because most modern phones filter infrared.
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

### Automatic updates

Every time RoomSweep opens, it checks GitHub for a newer release. If there is one, a popup shows the new version and what changed:

* **Update** downloads it inside the app with a progress bar and opens Android's installer. Tap **Update** there, and RoomSweep restarts on the new version.
* **Later** hides the popup until the next time you open the app.
* At the bottom of the home screen (and in *Phone check*) you'll see the installed **version** and a **Check for updates** button that checks on demand. It says "You're up to date" or offers **Update to x.y.z** right there.
* The first time, Android asks you to allow RoomSweep to install apps. The popup takes you straight to that switch.
* Android never lets an ordinary app update itself silently, so the one confirmation tap is required by Android.

RoomSweep makes only two internet requests, both when it opens: the update check (`api.github.com`) and the detection-rules download (`raw.githubusercontent.com`). Neither sends any personal data.

> **Coming from 1.3.0 or older?** Those versions don't have the updater and were signed with a temporary key. Uninstall the old version once, then install the latest APK from Releases. From 1.4.0 on, every release is signed with the same permanent key and updates install from the in-app popup.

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

Kotlin · Jetpack Compose · Material 3 · CameraX · Coroutines. CI signs releases with a permanent key stored in the repository's GitHub Secrets (`ROOMSWEEP_KEYSTORE_B64`, `ROOMSWEEP_KEYSTORE_PASSWORD`, `ROOMSWEEP_KEY_ALIAS`, `ROOMSWEEP_KEY_PASSWORD`), so each version installs as an update. Local builds without the key use the debug key.

## FAQ

**Can my phone detect hidden cameras?**
Partly. A phone can find many cameras that use Wi-Fi or Bluetooth, spot a lens reflection with the flashlight, and sometimes see infrared night-vision light. A well-hidden camera that records to an SD card and has no radio needs a careful visual search. RoomSweep's checklist guides you through it.

**How do I check a hotel room or Airbnb for hidden cameras?**
1. Run the Full room scan on arrival.
2. Turn the lights off and use the lens finder, then the infrared finder.
3. Go through the checklist: smoke detectors, clocks, USB chargers, TVs, vents, frames and mirrors.

**Does it work when hotel Wi-Fi isolates guests?**
Yes. The nearby-hotspot check doesn't join any network, so isolation doesn't affect it. The local-network check only sees the router in that case, and the app says so.

**Is RoomSweep free? Does it collect data?**
It's free and MIT-licensed. There are no ads, accounts or analytics, it never uploads anything, and it never reads your location.

**Is it on Google Play?**
Not yet. Install the APK from [Releases](https://github.com/Zeshan495/roomsweep/releases/latest).

**What should I do if I find a camera?**
Don't touch or remove it. Photograph it and the direction it points, then leave or cover it. Ask for another room, and report it to the property or platform and to local police.

## Keywords

hidden camera detector · spy camera detector · hidden camera finder · spy cam detector app · detect hidden cameras with phone · hotel room camera check · Airbnb hidden camera · Wi-Fi camera scanner · IP camera finder · ONVIF / RTSP scanner · anti-spy app · travel privacy and safety

## Contributing

Found a camera hotspot name, MAC prefix or Bluetooth ID that RoomSweep misses? [Open an issue](https://github.com/Zeshan495/roomsweep/issues) with the evidence. Pull requests are welcome. If RoomSweep helped you, please ⭐ star the repo so other travellers can find it.

## License

MIT
