package com.roomsweep.app.core

/** The steps of a guided room sweep, in order. */
enum class SweepStep(val label: String, val weight: Int) {
    AUTO_SCAN("Automatic scan", 35),
    LENS("Lens finder", 35),
    INFRARED("Night-vision finder", 10),
    CHECKLIST("Physical checklist", 20),
}

/** A finding as stored in history (without live tracking targets). */
data class SavedFinding(
    val source: Source,
    val level: Level,
    val title: String,
    val subtitle: String,
    val reasons: List<String>,
) {
    companion object {
        fun of(f: Finding) = SavedFinding(f.source, f.level, f.title, f.subtitle, f.reasons)
    }
}

/** What was in and around the room at check-in, to spot devices that appear later. */
data class Baseline(
    val takenAt: Long,
    /** BSSID -> network name. */
    val wifi: Map<String, String>,
    /** IP -> device label. */
    val lan: Map<String, String>,
    val lanIsolated: Boolean,
) {
    companion object {
        fun of(aps: List<ApAssessment>?, lan: LanResult?, now: Long) = Baseline(
            takenAt = now,
            wifi = aps.orEmpty().associate { it.ap.bssid.uppercase() to it.displayName },
            lan = lan?.devices.orEmpty().associate { it.ip to it.label },
            lanIsolated = lan?.looksIsolated ?: true,
        )
    }
}

/** One later re-scan of a saved room. */
data class Recheck(val atMs: Long, val newItems: List<String>)

enum class VerdictLevel { CAMERA_LIKELY, CHECK, LOOKS_CLEAN, INCOMPLETE }

data class Verdict(
    val level: VerdictLevel,
    val title: String,
    val detail: String,
    /** How much of the sweep was done, 0–100. */
    val coverage: Int,
)

data class RoomRecord(
    val id: String,
    val createdAt: Long,
    val place: String = "",
    val room: String = "",
    val finishedAt: Long? = null,
    val findings: List<SavedFinding> = emptyList(),
    val autoScanSummary: String? = null,
    val stepsDone: Set<SweepStep> = emptySet(),
    val stepsSkipped: Set<SweepStep> = emptySet(),
    val lensConfirmed: Int = 0,
    val lensPossible: Int = 0,
    val irPoints: Int = 0,
    val checklistDone: Int = 0,
    val checklistTotal: Int = 0,
    val photos: List<String> = emptyList(),
    val baseline: Baseline? = null,
    val rechecks: List<Recheck> = emptyList(),
) {
    val title: String
        get() = listOf(place.trim(), room.trim().let { if (it.isBlank()) "" else "Room $it" })
            .filter { it.isNotBlank() }
            .joinToString(" · ")
            .ifBlank { "Unnamed room" }

    val coverage: Int
        get() {
            var c = 0.0
            for (s in SweepStep.entries) {
                c += when {
                    s == SweepStep.CHECKLIST && s !in stepsSkipped ->
                        if (checklistTotal > 0) s.weight * (checklistDone.toDouble() / checklistTotal).coerceIn(0.0, 1.0)
                        else if (s in stepsDone) s.weight.toDouble() else 0.0
                    s in stepsDone -> s.weight.toDouble()
                    // Skipping the IR step is fine on phones that can't see infrared.
                    s in stepsSkipped && s == SweepStep.INFRARED -> s.weight.toDouble()
                    else -> 0.0
                }
            }
            return c.toInt().coerceIn(0, 100)
        }

    fun verdict(): Verdict {
        val high = findings.count { it.level == Level.HIGH }
        val medium = findings.count { it.level == Level.MEDIUM }
        val newLater = rechecks.sumOf { it.newItems.size }
        val cov = coverage
        return when {
            lensConfirmed > 0 || high > 0 -> Verdict(
                VerdictLevel.CAMERA_LIKELY,
                "Possible hidden camera found",
                buildList {
                    if (high > 0) add("$high strong camera signal${if (high > 1) "s" else ""} from the automatic scan")
                    if (lensConfirmed > 0) add("$lensConfirmed lens-like reflection${if (lensConfirmed > 1) "s" else ""} confirmed from several angles")
                }.joinToString("; ") + ". Don't touch it — photograph it, ask for another room and report it.",
                cov,
            )
            medium > 0 || lensPossible > 0 || irPoints > 0 || newLater > 0 -> Verdict(
                VerdictLevel.CHECK,
                "Some things are worth a closer look",
                buildList {
                    if (medium > 0) add("$medium device${if (medium > 1) "s" else ""} worth checking")
                    if (lensPossible > 0) add("$lensPossible possible lens reflection${if (lensPossible > 1) "s" else ""}")
                    if (irPoints > 0) add("$irPoints infrared-like light${if (irPoints > 1) "s" else ""}")
                    if (newLater > 0) add("$newLater new device${if (newLater > 1) "s" else ""} appeared after check-in")
                }.joinToString("; ") + ". Inspect each one before you relax.",
                cov,
            )
            cov < 70 -> Verdict(
                VerdictLevel.INCOMPLETE,
                "Sweep not finished",
                "Nothing suspicious so far, but only $cov% of the sweep is done. " +
                    SweepStep.entries.filter { it !in stepsDone && it !in stepsSkipped }.joinToString(", ") { it.label } +
                    " still to do.",
                cov,
            )
            else -> Verdict(
                VerdictLevel.LOOKS_CLEAN,
                "No signs of a hidden camera",
                "Every check came back clear ($cov% of the sweep done). No app can prove a room is camera-free, " +
                    "so stay alert to anything that looks out of place.",
                cov,
            )
        }
    }

    fun shareText(formatTime: (Long) -> String): String = buildString {
        val v = verdict()
        appendLine("RoomSweep room record — $title")
        appendLine("Checked: ${formatTime(createdAt)}" + (finishedAt?.let { " (finished ${formatTime(it)})" } ?: ""))
        appendLine()
        appendLine("${v.title.uppercase()}")
        appendLine(v.detail)
        appendLine()
        appendLine("Steps:")
        for (s in SweepStep.entries) {
            val state = when (s) {
                in stepsDone -> "done"
                in stepsSkipped -> "skipped"
                else -> "not done"
            }
            val extra = when (s) {
                SweepStep.AUTO_SCAN -> autoScanSummary
                SweepStep.LENS -> if (s in stepsDone) "$lensConfirmed confirmed / $lensPossible possible reflections" else null
                SweepStep.INFRARED -> if (s in stepsDone) "$irPoints infrared-like lights" else null
                SweepStep.CHECKLIST -> if (checklistTotal > 0) "$checklistDone of $checklistTotal places checked" else null
            }
            appendLine("  - ${s.label}: $state" + (extra?.let { " — $it" } ?: ""))
        }
        if (findings.isNotEmpty()) {
            appendLine()
            appendLine("Findings:")
            for (f in findings) {
                val tag = when (f.level) { Level.HIGH -> "LIKELY CAMERA"; Level.MEDIUM -> "CHECK"; Level.LOW -> "INFO" }
                appendLine("  [$tag] ${f.title} — ${f.source.label}: ${f.subtitle}")
                f.reasons.forEach { appendLine("     · $it") }
            }
        }
        if (rechecks.isNotEmpty()) {
            appendLine()
            appendLine("Later re-checks:")
            for (r in rechecks) {
                appendLine("  ${formatTime(r.atMs)}: " + if (r.newItems.isEmpty()) "nothing new" else r.newItems.joinToString("; "))
            }
        }
        if (photos.isNotEmpty()) {
            appendLine()
            appendLine("${photos.size} evidence photo${if (photos.size > 1) "s" else ""} saved in Pictures/RoomSweep on the phone.")
        }
        appendLine()
        append("Recorded with RoomSweep, a free open-source hidden camera detector for Android. ")
        append("Automatic checks cannot prove a room is camera-free.")
    }

    // ---- storage -----------------------------------------------------------------------------

    fun toJson(): String = MiniJson.stringify(
        linkedMapOf(
            "v" to 1,
            "id" to id,
            "createdAt" to createdAt,
            "place" to place,
            "room" to room,
            "finishedAt" to finishedAt,
            "findings" to findings.map {
                linkedMapOf(
                    "source" to it.source.name, "level" to it.level.name, "title" to it.title,
                    "subtitle" to it.subtitle, "reasons" to it.reasons,
                )
            },
            "autoScanSummary" to autoScanSummary,
            "stepsDone" to stepsDone.map { it.name },
            "stepsSkipped" to stepsSkipped.map { it.name },
            "lensConfirmed" to lensConfirmed,
            "lensPossible" to lensPossible,
            "irPoints" to irPoints,
            "checklistDone" to checklistDone,
            "checklistTotal" to checklistTotal,
            "photos" to photos,
            "baseline" to baseline?.let {
                linkedMapOf("takenAt" to it.takenAt, "wifi" to it.wifi, "lan" to it.lan, "lanIsolated" to it.lanIsolated)
            },
            "rechecks" to rechecks.map { linkedMapOf("atMs" to it.atMs, "newItems" to it.newItems) },
        )
    )

    companion object {
        fun fromJson(json: String): RoomRecord? {
            val o = try { MiniJson.parse(json).obj() } catch (e: Exception) { return null }
            val id = o.str("id") ?: return null
            val createdAt = o.long("createdAt") ?: return null
            return try { parseRecord(o, id, createdAt) } catch (e: Exception) { null }
        }

        private fun parseRecord(o: Map<String, Any?>, id: String, createdAt: Long): RoomRecord =
            RoomRecord(
                id = id,
                createdAt = createdAt,
                place = o.str("place").orEmpty(),
                room = o.str("room").orEmpty(),
                finishedAt = o.long("finishedAt"),
                findings = o["findings"].arr().mapNotNull { e ->
                    val f = e.obj()
                    SavedFinding(
                        source = enumOr(f.str("source"), Source.WIFI_AP),
                        level = enumOr(f.str("level"), Level.LOW),
                        title = f.str("title") ?: return@mapNotNull null,
                        subtitle = f.str("subtitle").orEmpty(),
                        reasons = f["reasons"].arr().filterIsInstance<String>(),
                    )
                },
                autoScanSummary = o.str("autoScanSummary"),
                stepsDone = steps(o["stepsDone"]),
                stepsSkipped = steps(o["stepsSkipped"]),
                lensConfirmed = o.int("lensConfirmed") ?: 0,
                lensPossible = o.int("lensPossible") ?: 0,
                irPoints = o.int("irPoints") ?: 0,
                checklistDone = o.int("checklistDone") ?: 0,
                checklistTotal = o.int("checklistTotal") ?: 0,
                photos = o["photos"].arr().filterIsInstance<String>(),
                baseline = o["baseline"]?.obj()?.takeIf { it.isNotEmpty() }?.let { b ->
                    Baseline(
                        takenAt = b.long("takenAt") ?: 0L,
                        wifi = b["wifi"].obj().mapValues { it.value?.toString().orEmpty() },
                        lan = b["lan"].obj().mapValues { it.value?.toString().orEmpty() },
                        lanIsolated = b["lanIsolated"] as? Boolean ?: true,
                    )
                },
                rechecks = o["rechecks"].arr().map { e ->
                    val r = e.obj()
                    Recheck(r.long("atMs") ?: 0L, r["newItems"].arr().filterIsInstance<String>())
                },
            )

        private fun steps(v: Any?): Set<SweepStep> =
            v.arr().mapNotNull { n -> SweepStep.entries.firstOrNull { it.name == n } }.toSet()

        private inline fun <reified E : Enum<E>> enumOr(name: String?, default: E): E =
            enumValues<E>().firstOrNull { it.name == name } ?: default

        /**
         * Devices that were not there at check-in. A camera someone switches on after you arrive
         * shows up here even if it looks harmless on its own. Only reasonably close Wi-Fi networks
         * count, so neighbours' phones walking past don't flood the list.
         */
        fun newSince(baseline: Baseline, aps: List<ApAssessment>?, lan: LanResult?): List<Finding> {
            val out = mutableListOf<Finding>()
            for (a in aps.orEmpty()) {
                if (a.ap.bssid.uppercase() in baseline.wifi) continue
                // Scans sometimes miss weaker networks, so a harmless-looking network only counts as
                // "new" when it is close (likely in or next to this room).
                if (a.level == Level.LOW && a.ap.rssi < -62) continue
                out += Finding(
                    Source.WIFI_AP,
                    if (a.level == Level.HIGH) Level.HIGH else Level.MEDIUM,
                    "New since check-in: ${a.displayName}",
                    "${a.ap.bssid} · ${a.ap.rssi} dBm · ${proximity(a.ap.rssi)}",
                    listOf("This Wi-Fi network wasn't there when you first scanned the room") + a.reasons,
                    FindTarget(TargetKind.WIFI_AP, a.ap.bssid, a.displayName),
                )
            }
            if (lan != null && !baseline.lanIsolated) {
                for (d in lan.devices) {
                    if (d.isGateway || d.ip in baseline.lan) continue
                    out += Finding(
                        Source.NETWORK,
                        if (d.level == Level.HIGH) Level.HIGH else Level.MEDIUM,
                        "New since check-in: ${d.label}",
                        d.ip + (d.vendor?.let { " · $it" } ?: ""),
                        listOf("This device joined the network after your first scan") + d.evidence,
                        FindTarget(TargetKind.LAN, d.ip, d.label, d.openPorts.map { it.first }),
                    )
                }
            }
            return out.sortedBy { it.level.ordinal }
        }
    }
}

// ---- check-in snapshot storage and merging --------------------------------------------------

/** A snapshot older than this belongs to a previous trip, not the current room. */
const val BASELINE_MAX_AGE_MS = 14L * 24 * 60 * 60 * 1000

fun Baseline.isStale(now: Long): Boolean = now - takenAt > BASELINE_MAX_AGE_MS || now < takenAt

fun Baseline.toJson(): String = MiniJson.stringify(
    linkedMapOf("v" to 1, "takenAt" to takenAt, "wifi" to wifi, "lan" to lan, "lanIsolated" to lanIsolated)
)

fun baselineFromJson(json: String): Baseline? = try {
    val b = MiniJson.parse(json).obj()
    val takenAt = b.long("takenAt") ?: throw IllegalArgumentException("no time")
    Baseline(
        takenAt = takenAt,
        wifi = b["wifi"].obj().mapValues { it.value?.toString().orEmpty() },
        lan = b["lan"].obj().mapValues { it.value?.toString().orEmpty() },
        lanIsolated = b["lanIsolated"] as? Boolean ?: true,
    )
} catch (e: Exception) {
    null
}

/**
 * Adds "new since check-in" findings to a report. When a device is both new and flagged by the
 * normal checks, only the "new" version is kept (it carries the same reasons plus the fact that
 * it appeared later), so nothing is listed twice.
 */
fun RoomReport.withNewSince(newFindings: List<Finding>): RoomReport {
    if (newFindings.isEmpty()) return this
    val newIds = newFindings.mapNotNull { it.target?.let { t -> t.kind to t.id.uppercase() } }.toSet()
    val rest = findings.filter { f -> f.target?.let { t -> (t.kind to t.id.uppercase()) !in newIds } ?: true }
    return copy(findings = (newFindings + rest).sortedBy { it.level.ordinal })
}
