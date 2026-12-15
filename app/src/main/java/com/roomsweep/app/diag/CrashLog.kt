package com.roomsweep.app.diag

import android.app.Application
import android.content.Context
import android.os.Build
import com.roomsweep.app.core.Diagnostics
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Writes a crash report to the app's private storage when RoomSweep crashes. Nothing is sent
 * anywhere: on the next launch the user is asked whether to share it.
 */
object CrashLog {
    private const val FILE = "last_crash.txt"

    fun install(app: Application) {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try {
                File(app.filesDir, FILE).writeText(
                    Diagnostics.crashReport(
                        error,
                        appVersion(app),
                        deviceName(),
                        Build.VERSION.RELEASE ?: "?",
                        SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date()),
                    )
                )
            } catch (_: Throwable) {
            }
            previous?.uncaughtException(thread, error)
        }
    }

    fun pending(context: Context): String? =
        File(context.filesDir, FILE).takeIf { it.exists() }?.let { runCatching { it.readText() }.getOrNull() }

    fun clear(context: Context) {
        File(context.filesDir, FILE).delete()
    }

    fun appVersion(context: Context): String = try {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "?"
    } catch (e: Exception) {
        "?"
    }

    fun deviceName(): String {
        val maker = Build.MANUFACTURER.orEmpty().replaceFirstChar { it.uppercase() }
        val model = Build.MODEL.orEmpty()
        return if (model.startsWith(maker, ignoreCase = true)) model else "$maker $model"
    }
}
