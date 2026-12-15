package com.roomsweep.app.core

/** A published release that is newer than the installed app. */
data class UpdateInfo(
    val version: String,
    val apkUrl: String,
    val apkName: String,
    val pageUrl: String,
    val notes: String,
    val sizeBytes: Long?,
)

/** Outcome of comparing the latest GitHub release with the installed version. */
enum class UpdateState {
    /** A newer version with a downloadable APK. */
    AVAILABLE,
    /** The installed version is the latest (or newer). */
    UP_TO_DATE,
    /** A newer release exists but its APK is still being built/uploaded. */
    PREPARING,
    /** The response couldn't be understood. */
    UNKNOWN,
}

data class UpdateStatus(val state: UpdateState, val latestVersion: String? = null, val info: UpdateInfo? = null)

/**
 * Reads GitHub's "latest release" API response and decides whether it is an update.
 * Kept dependency-free (no JSON library) so it runs in plain JVM unit tests; it only needs a
 * handful of top-level fields and the APK asset.
 */
object Updates {
    const val OWNER_REPO = "Zeshan495/roomsweep"
    const val LATEST_API = "https://api.github.com/repos/$OWNER_REPO/releases/latest"

    /** Returns the update if [json] describes a release newer than [installedVersion] that has an APK. */
    fun parse(json: String, installedVersion: String): UpdateInfo? {
        if (boolField(json, "draft") == true || boolField(json, "prerelease") == true) return null
        val tag = stringField(json, "tag_name") ?: return null
        val version = tag.trim().removePrefix("v").removePrefix("V")
        if (compare(version, installedVersion) <= 0) return null

        val assets = assetsSection(json) ?: return null
        val apk = Regex("\"browser_download_url\"\\s*:\\s*\"(https://[^\"]+?\\.apk)\"").find(assets) ?: return null
        val url = unescape(apk.groupValues[1])
        // The asset object that holds this URL also holds its size; look for it nearby.
        val objStart = assets.lastIndexOf('{', apk.range.first).coerceAtLeast(0)
        val objEnd = assets.indexOf('}', apk.range.last).let { if (it < 0) assets.length else it }
        val obj = assets.substring(objStart, objEnd)
        val size = Regex("\"size\"\\s*:\\s*(\\d+)").find(obj)?.groupValues?.get(1)?.toLongOrNull()

        return UpdateInfo(
            version = version,
            apkUrl = url,
            apkName = url.substringAfterLast('/'),
            pageUrl = stringField(json, "html_url") ?: "https://github.com/$OWNER_REPO/releases/latest",
            notes = cleanNotes(stringField(json, "body").orEmpty()),
            sizeBytes = size,
        )
    }

    /** Full verdict for a "Check for updates" button: available, up to date, still preparing, or unknown. */
    fun status(json: String, installedVersion: String): UpdateStatus {
        val tag = stringField(json, "tag_name") ?: return UpdateStatus(UpdateState.UNKNOWN)
        val latest = tag.trim().removePrefix("v").removePrefix("V")
        if (boolField(json, "draft") == true || boolField(json, "prerelease") == true || compare(latest, installedVersion) <= 0) {
            return UpdateStatus(UpdateState.UP_TO_DATE, latest)
        }
        val info = parse(json, installedVersion)
        return if (info != null) UpdateStatus(UpdateState.AVAILABLE, latest, info)
        else UpdateStatus(UpdateState.PREPARING, latest)
    }

    /** Compares dotted versions numerically: 1.10.0 > 1.9.2; missing parts count as 0. */
    fun compare(a: String, b: String): Int {
        val pa = numbers(a)
        val pb = numbers(b)
        for (i in 0 until maxOf(pa.size, pb.size)) {
            val x = pa.getOrElse(i) { 0 }
            val y = pb.getOrElse(i) { 0 }
            if (x != y) return x.compareTo(y)
        }
        return 0
    }

    private fun numbers(v: String): List<Int> =
        v.trim().removePrefix("v").substringBefore('-').substringBefore('+')
            .split('.').map { part -> part.takeWhile { it.isDigit() }.toIntOrNull() ?: 0 }

    /** Release notes made readable for a dialog: no markdown noise, no auto-generated footer, max 8 lines. */
    fun cleanNotes(body: String): String =
        body.lines()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("**Full Changelog**") && !it.startsWith("<!--") }
            .map { it.removePrefix("## ").removePrefix("### ").replace("**", "").replace(Regex("^[*-] "), "• ") }
            .take(8)
            .joinToString("\n")

    // --- tiny JSON helpers (top-level fields appear before "assets" in GitHub's response) ---------

    private fun topLevel(json: String): String {
        val i = json.indexOf("\"assets\"")
        return if (i < 0) json else json.substring(0, i) + json.substring(endOfArray(json, i))
    }

    private fun assetsSection(json: String): String? {
        val i = json.indexOf("\"assets\"")
        if (i < 0) return null
        return json.substring(i, endOfArray(json, i))
    }

    /** Index just after the JSON array that starts after [from] (handles nesting and strings). */
    private fun endOfArray(json: String, from: Int): Int {
        val start = json.indexOf('[', from)
        if (start < 0) return json.length
        var depth = 0
        var inString = false
        var i = start
        while (i < json.length) {
            val c = json[i]
            if (inString) {
                if (c == '\\') i++ else if (c == '"') inString = false
            } else when (c) {
                '"' -> inString = true
                '[', '{' -> depth++
                ']', '}' -> { depth--; if (depth == 0) return i + 1 }
            }
            i++
        }
        return json.length
    }

    private fun stringField(json: String, name: String): String? {
        val m = Regex("\"" + Regex.escape(name) + "\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"").find(topLevel(json)) ?: return null
        return unescape(m.groupValues[1])
    }

    private fun boolField(json: String, name: String): Boolean? =
        Regex("\"" + Regex.escape(name) + "\"\\s*:\\s*(true|false)").find(topLevel(json))?.groupValues?.get(1)?.toBoolean()

    private fun unescape(s: String): String {
        val out = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '\\' && i + 1 < s.length) {
                when (val n = s[i + 1]) {
                    'n' -> out.append('\n')
                    'r' -> {}
                    't' -> out.append('\t')
                    'u' -> if (i + 5 < s.length) {
                        s.substring(i + 2, i + 6).toIntOrNull(16)?.let { out.append(it.toChar()) }
                        i += 4
                    }
                    else -> out.append(n)
                }
                i += 2
            } else {
                out.append(c)
                i++
            }
        }
        return out.toString()
    }
}
