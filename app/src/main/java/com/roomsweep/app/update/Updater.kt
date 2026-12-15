package com.roomsweep.app.update

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.roomsweep.app.core.UpdateInfo
import com.roomsweep.app.core.UpdateState
import com.roomsweep.app.core.UpdateStatus
import com.roomsweep.app.core.Updates
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlin.coroutines.coroutineContext

sealed class CheckResult {
    data class Done(val status: UpdateStatus) : CheckResult()
    data class Failed(val message: String) : CheckResult()
}

/**
 * Checks GitHub Releases for a newer RoomSweep, downloads the APK and hands it to Android's
 * installer. Android never lets a normal app install silently: the user confirms one system
 * screen, and the very first time allows "Install unknown apps" for RoomSweep.
 */
class Updater(context: Context) {
    private val app = context.applicationContext
    private val dir = File(app.filesDir, "updates")

    fun installedVersion(): String = try {
        app.packageManager.getPackageInfo(app.packageName, 0).versionName ?: "0"
    } catch (e: Exception) {
        "0"
    }

    /** The newer release, or null if up to date, offline, or GitHub couldn't be reached. */
    suspend fun check(): UpdateInfo? = (checkStatus() as? CheckResult.Done)?.status?.info

    /** Detailed check for the "Check for updates" button. */
    suspend fun checkStatus(): CheckResult = withContext(Dispatchers.IO) {
        try {
            val conn = (URL(Updates.LATEST_API).openConnection() as HttpURLConnection).apply {
                connectTimeout = 8_000
                readTimeout = 8_000
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "RoomSweep-Android")
            }
            try {
                when (val code = conn.responseCode) {
                    200 -> {
                        val text = conn.inputStream.use { s -> s.readBytes().toString(Charsets.UTF_8) }
                        val status = Updates.status(text, installedVersion())
                        if (status.state == UpdateState.UNKNOWN) CheckResult.Failed("GitHub sent an unexpected answer. Try again later.")
                        else CheckResult.Done(status)
                    }
                    404 -> CheckResult.Done(UpdateStatus(UpdateState.UP_TO_DATE, installedVersion())) // no releases yet
                    403, 429 -> CheckResult.Failed("GitHub is limiting requests right now. Try again in a few minutes.")
                    else -> CheckResult.Failed("GitHub answered $code. Try again later.")
                }
            } finally {
                conn.disconnect()
            }
        } catch (e: Exception) {
            CheckResult.Failed("Couldn't reach GitHub. Check your internet connection (hotel Wi-Fi may need you to log in first).")
        }
    }

    /** Downloads the APK, reporting progress 0..1 (null while the size is unknown). */
    suspend fun download(u: UpdateInfo, onProgress: (Float?) -> Unit): File = withContext(Dispatchers.IO) {
        dir.mkdirs()
        dir.listFiles()?.forEach { it.delete() } // remove older downloads
        val part = File(dir, "${u.apkName}.part")
        val out = File(dir, u.apkName)
        val conn = (URL(u.apkUrl).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 30_000
            instanceFollowRedirects = true // GitHub redirects to its download CDN (https -> https)
            setRequestProperty("User-Agent", "RoomSweep-Android")
        }
        try {
            if (conn.responseCode !in 200..299) throw IOException("Server answered ${conn.responseCode}")
            val total = conn.contentLengthLong.takeIf { it > 0 } ?: u.sizeBytes
            var done = 0L
            var lastReport = -1
            conn.inputStream.use { input ->
                part.outputStream().use { output ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        coroutineContext.ensureActive()
                        val n = input.read(buf)
                        if (n < 0) break
                        output.write(buf, 0, n)
                        done += n
                        if (total != null) {
                            val pct = (done * 100 / total).toInt()
                            if (pct != lastReport) {
                                lastReport = pct
                                onProgress((done.toFloat() / total).coerceIn(0f, 1f))
                            }
                        } else {
                            onProgress(null)
                        }
                    }
                }
            }
            if (total != null && done != total) throw IOException("Download incomplete — check your connection")
            if (!part.renameTo(out)) throw IOException("Couldn't save the update")
            out
        } catch (e: Exception) {
            part.delete()
            throw e
        } finally {
            conn.disconnect()
        }
    }

    /** Android 8+ asks the user once to let this app install updates. */
    fun canInstall(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.O || app.packageManager.canRequestPackageInstalls()

    fun installPermissionIntent(): Intent =
        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${app.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /**
     * Android refuses to install an update signed with a different key than the installed app.
     * Returns true when that is certain (so we can explain instead of showing Android's vague
     * "App not installed"); false when the keys match or can't be read.
     */
    fun signedDifferently(apk: File): Boolean = try {
        val installed = certHashes(installedInfo())
        val archive = certHashes(archiveInfo(apk))
        installed.isNotEmpty() && archive.isNotEmpty() && installed.intersect(archive).isEmpty()
    } catch (e: Exception) {
        false
    }

    /** True when the file is a RoomSweep APK (guards against a broken or wrong download). */
    fun isValidApk(apk: File): Boolean = try {
        archiveInfo(apk)?.packageName == app.packageName
    } catch (e: Exception) {
        false
    }

    fun install(context: Context, apk: File) {
        val uri = FileProvider.getUriForFile(app, "${app.packageName}.fileprovider", apk)
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }

    fun uninstallIntent(): Intent =
        Intent(Intent.ACTION_DELETE, Uri.parse("package:${app.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    // ---- signing certificates ------------------------------------------------------------

    @Suppress("DEPRECATION")
    private fun flags(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) PackageManager.GET_SIGNING_CERTIFICATES
        else PackageManager.GET_SIGNATURES

    private fun installedInfo(): PackageInfo? = app.packageManager.getPackageInfo(app.packageName, flags())

    private fun archiveInfo(apk: File): PackageInfo? = app.packageManager.getPackageArchiveInfo(apk.path, flags())

    @SuppressLint("PackageManagerGetSignatures")
    @Suppress("DEPRECATION")
    private fun certHashes(info: PackageInfo?): Set<String> {
        if (info == null) return emptySet()
        val sigs = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val si = info.signingInfo ?: return emptySet()
            if (si.hasMultipleSigners()) si.apkContentsSigners else si.signingCertificateHistory
        } else {
            info.signatures
        } ?: return emptySet()
        val md = MessageDigest.getInstance("SHA-256")
        return sigs.map { s -> md.digest(s.toByteArray()).joinToString("") { "%02x".format(it) } }.toSet()
    }
}
