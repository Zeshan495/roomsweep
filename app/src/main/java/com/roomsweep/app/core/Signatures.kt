package com.roomsweep.app.core

/**
 * Extra detection rules downloaded from the project's repository (signatures.json), so new
 * camera hotspot names, maker prefixes and Bluetooth names reach users without an app update.
 * Built-in rules always apply; these only add to them. Malformed entries are skipped.
 *
 * Format:
 * {
 *   "version": 3,
 *   "ssid":  [ { "pattern": "regex", "level": "HIGH|MEDIUM", "why": "explanation" } ],
 *   "oui":   [ { "prefix": "AABBCC", "vendor": "Maker", "category": "CAMERA|IOT_CHIP|GENERIC_MODULE" } ],
 *   "ble":   [ "regex", … ]
 * }
 */
class SignatureSet(
    val version: Int,
    val ssidRules: List<SsidRule>,
    val ouis: Map<Int, OuiMatch>,
    val bleName: Regex?,
) {
    val size: Int get() = ssidRules.size + ouis.size + (if (bleName != null) 1 else 0)

    companion object {
        val EMPTY = SignatureSet(0, emptyList(), emptyMap(), null)
        private const val MAX_ITEMS = 500
        private const val MAX_PATTERN = 200

        /** Parses signatures.json; returns null if the file isn't valid at all. */
        fun parse(json: String): SignatureSet? {
            val root = try { MiniJson.parse(json).obj() } catch (e: Exception) { return null }
            if (root.isEmpty()) return null
            val ssid = root["ssid"].arr().take(MAX_ITEMS).mapNotNull { e ->
                val o = e.obj()
                val pattern = o.str("pattern")?.takeIf { it.length in 1..MAX_PATTERN } ?: return@mapNotNull null
                val level = when (o.str("level")?.uppercase()) {
                    "HIGH" -> Level.HIGH
                    "MEDIUM" -> Level.MEDIUM
                    else -> return@mapNotNull null
                }
                try { SsidRule(pattern, level, o.str("why")?.take(160) ?: "matches an updated camera signature") } catch (e: Exception) { null }
            }
            val ouis = HashMap<Int, OuiMatch>()
            root["oui"].arr().take(MAX_ITEMS).forEach { e ->
                val o = e.obj()
                val prefix = o.str("prefix")?.filter { it.isLetterOrDigit() }?.uppercase() ?: return@forEach
                if (prefix.length != 6 || prefix.any { it !in '0'..'9' && it !in 'A'..'F' }) return@forEach
                val cat = runCatching { OuiCategory.valueOf(o.str("category")?.uppercase() ?: "") }.getOrNull() ?: return@forEach
                val vendor = o.str("vendor")?.take(80)?.takeIf { it.isNotBlank() } ?: return@forEach
                ouis[prefix.toInt(16)] = OuiMatch(vendor, cat)
            }
            val ble = root["ble"].arr().take(MAX_ITEMS).mapNotNull { (it as? String)?.takeIf { p -> p.length in 1..MAX_PATTERN } }
                .filter { p -> runCatching { Regex(p) }.isSuccess }
            val bleRx = if (ble.isEmpty()) null else runCatching { Regex(ble.joinToString("|") { "(?:$it)" }, RegexOption.IGNORE_CASE) }.getOrNull()
            return SignatureSet(root.int("version") ?: 0, ssid, ouis, bleRx)
        }
    }
}

/** The extra rules currently in use (set once at startup from the cached / downloaded file). */
object Signatures {
    @Volatile
    var current: SignatureSet = SignatureSet.EMPTY
}
