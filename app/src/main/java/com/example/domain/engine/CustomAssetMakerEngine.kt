package com.example.domain.engine

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import androidx.core.graphics.createBitmap
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.util.Locale

object CustomAssetMakerEngine {

  fun generateTextBadgePng(
    text: String,
    bgColorArgb: Long = 0xFF284866L,
    textColorArgb: Long = 0xFFFFFFFFL,
    sizePx: Int = 256,
  ): ByteArray {
    val bmp = createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bmp)

    val bgPaint = Paint().apply {
      isAntiAlias = true
      color = bgColorArgb.toInt()
    }
    val radius = sizePx * 0.24f
    canvas.drawRoundRect(0f, 0f, sizePx.toFloat(), sizePx.toFloat(), radius, radius, bgPaint)

    val textPaint = Paint().apply {
      isAntiAlias = true
      color = textColorArgb.toInt()
      textAlign = Paint.Align.CENTER
      typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
      textSize = sizePx * 0.42f
    }

    val sampleText = text.take(2).uppercase(Locale.ROOT)
    val bounds = Rect()
    textPaint.getTextBounds(sampleText, 0, sampleText.length, bounds)
    val x = sizePx / 2f
    val y = (sizePx / 2f) + (bounds.height() / 2f) - bounds.bottom

    canvas.drawText(sampleText, x, y, textPaint)

    val out = ByteArrayOutputStream()
    bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
    bmp.recycle()
    return out.toByteArray()
  }

  fun processPhotoBitmap(source: Bitmap, sizePx: Int = 256): ByteArray {
    val bmp = createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bmp)

    val srcWidth = source.width
    val srcHeight = source.height
    val scale = minOf(sizePx.toFloat() / srcWidth, sizePx.toFloat() / srcHeight) * 0.82f
    val targetW = (srcWidth * scale).toInt()
    val targetH = (srcHeight * scale).toInt()
    val left = (sizePx - targetW) / 2f
    val top = (sizePx - targetH) / 2f

    val paint = Paint().apply {
      isAntiAlias = true
      isFilterBitmap = true
    }
    canvas.drawBitmap(source, null, android.graphics.RectF(left, top, left + targetW, top + targetH), paint)

    val out = ByteArrayOutputStream()
    bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
    bmp.recycle()
    return out.toByteArray()
  }

  private val HEX_CHARS = "0123456789abcdef".toCharArray()

  fun sha256Bytes(bytes: ByteArray): String {
    return runCatching {
      val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
      val hex = CharArray(digest.size * 2)
      for (i in digest.indices) {
        val v = digest[i].toInt() and 0xFF
        hex[i * 2] = HEX_CHARS[v ushr 4]
        hex[i * 2 + 1] = HEX_CHARS[v and 0x0F]
      }
      String(hex)
    }.getOrDefault("")
  }
}
