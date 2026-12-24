package com.aliothmoon.maafw.ui.components

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import java.util.Locale

/** Match the active system glyphs, not the advertised device model or installed font list. */
internal enum class RecognitionFont { NOTO, OTHER, UNKNOWN }

internal fun detectRecognitionFont(): RecognitionFont = runCatching {
    // The Simplified Chinese face in Android's Noto Sans CJK collection is index 2.
    val reference = Typeface.Builder("/system/fonts/NotoSansCJK-Regular.ttc")
        .setTtcIndex(2).build() ?: return RecognitionFont.UNKNOWN
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 40f
        textLocale = Locale.SIMPLIFIED_CHINESE
    }
    fun render(font: Typeface): Bitmap {
        paint.typeface = font
        return Bitmap.createBitmap(256, 56, Bitmap.Config.ALPHA_8).also {
            Canvas(it).drawText("出击确认取消", 2f, 44f, paint)
        }
    }
    if (render(Typeface.DEFAULT).sameAs(render(reference))) RecognitionFont.NOTO else RecognitionFont.OTHER
}.getOrDefault(RecognitionFont.UNKNOWN)
