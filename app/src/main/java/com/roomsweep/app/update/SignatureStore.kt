package com.roomsweep.app.update

import android.content.Context
import com.roomsweep.app.core.SignatureSet
import com.roomsweep.app.core.Signatures
import com.roomsweep.app.core.Updates
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Keeps the extra detection rules (signatures/signatures.json in the GitHub repository) up to
 * date, so newly reported camera hotspot names, maker prefixes and Bluetooth names reach every
 * user without an app update. Only a newer "version" replaces the cached copy.
 */
object SignatureStore {
    const val URL = "https://raw.githubusercontent.com/${Updates.OWNER_REPO}/main/signatures/signatures.json"
    private const val FILE = "signatures.json"
    private const val MAX_BYTES = 512 * 1024

    fun loadCached(context: Context) {
        val text = runCatching { File(context.filesDir, FILE).takeIf { it.exists() }?.readText() }.getOrNull() ?: return
        SignatureSet.parse(text)?.let { Signatures.current = it }
    }

    /** Downloads the rules; returns true when a newer version was installed. */
    suspend fun refresh(context: Context): Boolean = withContext(Dispatchers.IO) {
        try {
            val conn = (URL(URL).openConnection() as HttpURLConnection).apply {
                connectTimeout = 8_000
                readTimeout = 8_000
                setRequestProperty("User-Agent", "RoomSweep-Android")
            }
            try {
                if (conn.responseCode != 200) return@withContext false
                val bytes = conn.inputStream.use { s -> s.readNBytesCompat(MAX_BYTES + 1) }
                if (bytes.size > MAX_BYTES) return@withContext false
                val text = bytes.toString(Charsets.UTF_8)
                val set = SignatureSet.parse(text) ?: return@withContext false
                if (set.version <= Signatures.current.version) return@withContext false
                File(context.filesDir, FILE).writeText(text)
                Signatures.current = set
                true
            } finally {
                conn.disconnect()
            }
        } catch (e: Exception) {
            false
        }
    }

    private fun java.io.InputStream.readNBytesCompat(max: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        while (out.size() < max) {
            val n = read(buf, 0, minOf(buf.size, max - out.size()))
            if (n < 0) break
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }
}
