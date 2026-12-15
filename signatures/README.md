# Over-the-air detection rules

The RoomSweep app downloads `signatures.json` from this folder (branch `main`) every time it opens. It adds the rules to its built-in ones, so new camera hotspot names, maker prefixes and Bluetooth names reach every user **without an app update**. A downloaded file can only add rules; it never removes built-in ones.

## How to add a rule

1. Edit `signatures.json` and add an entry (examples below).
2. **Increase `"version"` by 1.** Phones only replace their cached copy when the version is higher.
3. Commit to `main`. Phones pick it up the next time the app is opened.

```json
{
  "version": 2,
  "ssid": [
    { "pattern": "^newcam[-_]", "level": "HIGH", "why": "setup hotspot of NewCam mini cameras" }
  ],
  "oui": [
    { "prefix": "AABBCC", "vendor": "Example Camera Co.", "category": "CAMERA" }
  ],
  "ble": [ "newcam" ]
}
```

| Field | Meaning |
|---|---|
| `ssid[].pattern` | Case-insensitive regular expression matched against Wi-Fi network names (max 200 characters). |
| `ssid[].level` | `HIGH` (very likely a camera) or `MEDIUM` (worth checking). |
| `ssid[].why` | Short explanation shown to the user. |
| `oui[].prefix` | First 6 hex digits of a MAC address (IEEE OUI). **Only add prefixes verified in the IEEE registry.** |
| `oui[].category` | `CAMERA` (camera maker), `IOT_CHIP` (chip used in cheap cameras) or `GENERIC_MODULE` (weak hint). |
| `ble[]` | Case-insensitive regular expressions matched against Bluetooth device names. |

Invalid entries are skipped, and an invalid file is ignored, so a typo can't break the app. Before committing, check that the file is valid JSON, for example with `python3 -m json.tool signatures.json`.

Found a camera RoomSweep missed? [Open an issue](../../../issues/new?template=camera-signature.md) with the network name, MAC prefix or Bluetooth name and where you saw it.
