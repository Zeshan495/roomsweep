package com.roomsweep.app.camera

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import com.roomsweep.app.core.Spot
import com.roomsweep.app.core.SpotKind
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Saves what the camera sees, with the detected points circled and a timestamp, to
 * Pictures/RoomSweep so you can show the front desk or police later.
 * Needs Android 10+ (no storage permission required there). Returns null on failure.
 */
object Evidence {
    fun save(context: Context, frame: Bitmap, spots: List<Spot>): Uri? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        val bmp = frame.copy(Bitmap.Config.ARGB_8888, true) ?: return null
        val c = Canvas(bmp)
        val scale = bmp.width / 400f
        val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 3f * scale }
        val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 13f * scale; isFakeBoldText = true }
        for (s in spots) {
            val color = when {
                s.infrared -> Color.rgb(199, 125, 255)
                s.kind == SpotKind.LIGHT -> Color.rgb(255, 176, 32)
                else -> Color.rgb(255, 77, 94)
            }
            ring.color = color
            text.color = color
            val x = s.x * bmp.width
            val y = s.y * bmp.height
            c.drawCircle(x, y, 18f * scale, ring)
            val label = when {
                s.confirmed -> "LENS?"
                s.infrared -> "IR"
                s.kind == SpotKind.LIGHT -> "light"
                else -> ""
            }
            if (label.isNotEmpty()) c.drawText(label, x + 20f * scale, y - 12f * scale, text)
        }
        val stamp = "RoomSweep · " + SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date())
        val band = Paint().apply { color = Color.argb(170, 0, 0, 0) }
        c.drawRect(0f, bmp.height - 26f * scale, bmp.width.toFloat(), bmp.height.toFloat(), band)
        text.color = Color.WHITE
        c.drawText(stamp, 8f * scale, bmp.height - 9f * scale, text)

        val name = "RoomSweep_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date()) + ".jpg"
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, name)
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/RoomSweep")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val resolver = context.contentResolver
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return null
        return try {
            resolver.openOutputStream(uri)?.use { out -> bmp.compress(Bitmap.CompressFormat.JPEG, 92, out) }
                ?: throw IllegalStateException("no stream")
            values.clear()
            values.put(MediaStore.Images.Media.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            uri
        } catch (e: Exception) {
            runCatching { resolver.delete(uri, null, null) }
            null
        } finally {
            bmp.recycle()
        }
    }
}
