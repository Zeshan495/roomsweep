package com.roomsweep.app.core

import java.net.URLEncoder

/** Facts about the phone that decide which checks can work — gathered by the app, formatted here. */
data class DeviceFacts(
    val appVersion: String,
    val device: String,
    val android: String,
    val sdk: Int,
    val hasBackCamera: Boolean,
    val hasFrontCamera: Boolean,
    val hasFlash: Boolean,
    val hasGyroscope: Boolean,
    val hasMagnetometer: Boolean,
    val hasBle: Boolean,
    val hasWifi: Boolean,
    val wifiOn: Boolean,
    val locationOn: Boolean,
    /** null = couldn't read the setting. */
    val wifiScanThrottled: Boolean?,
    val permissions: Map<String, Boolean>,
    val signaturesVersion: Int,
    val signatureRules: Int,
    val baselineTakenAt: Long?,
)

data class FactCheck(val label: String, val ok: Boolean, val detail: String)

object Diagnostics {
    /** One line per thing that affects detection, with what it means for the user. */
    fun checks(f: DeviceFacts): List<FactCheck> = buildList {
        add(FactCheck("Back camera + flashlight", f.hasBackCamera && f.hasFlash,
            if (f.hasBackCamera && f.hasFlash) "Lens finder works" else "Lens finder can't blink a flashlight on this phone"))
        add(FactCheck("Gyroscope", f.hasGyroscope,
            if (f.hasGyroscope) "Points are tracked while you pan; lenses can be confirmed from several angles"
            else "No gyroscope: lens finder works, but can't confirm lenses from several angles"))
        add(FactCheck("Front camera", f.hasFrontCamera, if (f.hasFrontCamera) "Can try the night-vision finder" else "No front camera"))
        add(FactCheck("Wi-Fi", f.hasWifi && f.wifiOn, when {
            !f.hasWifi -> "No Wi-Fi hardware"
            !f.wifiOn -> "Wi-Fi is off — the Wi-Fi checks need it on"
            else -> "On"
        }))
        add(FactCheck("Location services", f.locationOn,
            if (f.locationOn) "On (Android requires it to list nearby Wi-Fi networks)" else "Off — nearby Wi-Fi networks can't be listed"))
        f.wifiScanThrottled?.let { t ->
            add(FactCheck("Wi-Fi scan throttling", !t,
                if (t) "On — Find it updates Wi-Fi signal only about every 30 s (turn off in Developer options for a live meter)"
                else "Off — live Wi-Fi signal meter works"))
        }
        add(FactCheck("Bluetooth LE", f.hasBle, if (f.hasBle) "Supported" else "Not supported — Bluetooth sweep unavailable"))
        add(FactCheck("Magnetometer", f.hasMagnetometer, if (f.hasMagnetometer) "Magnetic sweep works" else "No magnetometer"))
        val missing = f.permissions.filterValues { !it }.keys
        add(FactCheck("Permissions", missing.isEmpty(),
            if (missing.isEmpty()) "All granted" else "Not granted: ${missing.joinToString()}"))
    }

    fun report(f: DeviceFacts, formatTime: (Long) -> String): String = buildString {
        appendLine("RoomSweep ${f.appVersion} — phone check")
        appendLine("Device: ${f.device} · Android ${f.android} (SDK ${f.sdk})")
        appendLine()
        for (c in checks(f)) appendLine("${if (c.ok) "OK " else "!! "} ${c.label}: ${c.detail}")
        appendLine()
        appendLine("Detection rules: built-in + ${f.signatureRules} downloaded (version ${f.signaturesVersion})")
        appendLine("Check-in snapshot: " + (f.baselineTakenAt?.let { formatTime(it) } ?: "none"))
    }

    /** Text saved when the app crashes, shown and shared (by the user's choice) on the next launch. */
    fun crashReport(error: Throwable, appVersion: String, device: String, android: String, at: String): String = buildString {
        appendLine("RoomSweep $appVersion crashed — $at")
        appendLine("Device: $device · Android $android")
        appendLine()
        append(error.stackTraceToString().take(MAX_STACK))
    }

    /** A "new issue" link on GitHub with the report prefilled (URLs are limited, so long text is cut). */
    fun githubIssueUrl(title: String, body: String): String {
        val b = if (body.length > MAX_ISSUE_BODY) body.take(MAX_ISSUE_BODY) + "\n… (cut — paste the rest from the shared text)" else body
        fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")
        return "https://github.com/${Updates.OWNER_REPO}/issues/new?title=${enc(title)}&body=${enc(b)}"
    }

    private const val MAX_STACK = 6000
    private const val MAX_ISSUE_BODY = 3500
}
