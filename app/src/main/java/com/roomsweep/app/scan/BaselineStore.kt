package com.roomsweep.app.scan

import android.content.Context
import com.roomsweep.app.core.Baseline
import com.roomsweep.app.core.baselineFromJson
import com.roomsweep.app.core.toJson
import java.io.File

/** The room's check-in snapshot (what was around at the first full scan), kept on the phone. */
class BaselineStore(context: Context) {
    private val file = File(context.applicationContext.filesDir, "baseline.json")

    fun load(): Baseline? = runCatching { file.takeIf { it.exists() }?.readText() }.getOrNull()?.let(::baselineFromJson)

    fun save(b: Baseline) {
        runCatching { file.writeText(b.toJson()) }
    }

    fun clear() {
        file.delete()
    }
}
