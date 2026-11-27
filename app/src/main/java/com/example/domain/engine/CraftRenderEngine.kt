package com.example.domain.engine

import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.createBitmap
import com.example.domain.model.BadgeAccent
import com.example.domain.model.BaseShape
import com.example.domain.model.CraftStyleRecipe
import com.example.domain.model.ForegroundFinish
import com.example.domain.model.ParsedVectorGraphic
import com.example.domain.model.SurfaceMaterial
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/**
 * Shared Smartisan-inspired tactile skeuomorphic render engine.
 * Used identically for live Compose previews, thumbnail caches, and high-res APK/PNG export.
 */
object CraftRenderEngine {

  fun renderIcon(
    sizePx: Int,
    recipe: CraftStyleRecipe,
    foregroundBitmap: Bitmap? = null,
    foregroundVector: ParsedVectorGraphic? = null,
    bakeOuterShadow: Boolean = true,
  ): Bitmap {
    val safeSize = sizePx.coerceIn(48, 1024)
    val output = createBitmap(safeSize, safeSize, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(output)
    val s = safeSize.toFloat()

    // Leave breathing inset so baked ambient shadow never clips against edges
    val padding = if (recipe.baseShape == BaseShape.FRAMELESS) s * 0.08f else s * 0.09f
    val plateRect = RectF(padding, padding, s - padding, s - padding)
    val platePath = buildShapePath(recipe.baseShape, plateRect, recipe.cornerRadiusRatio)

    if (recipe.baseShape != BaseShape.FRAMELESS) {
      if (bakeOuterShadow && recipe.outerShadowStrength > 0.02f) {
        drawOuterContactShadow(canvas, platePath, s, recipe.outerShadowStrength)
      }
      drawPlateSurface(canvas, platePath, plateRect, recipe)
    }

    // Clip foreground inside base plate (unless frameless)
    val fgSave = canvas.save()
    if (recipe.baseShape != BaseShape.FRAMELESS) {
      canvas.clipPath(platePath)
    }

    drawForegroundContent(
      canvas = canvas,
      plateRect = plateRect,
      canvasSize = s,
      recipe = recipe,
      foregroundBitmap = foregroundBitmap,
      foregroundVector = foregroundVector,
      bakeOuterShadow = bakeOuterShadow,
    )

    if (recipe.baseShape != BaseShape.FRAMELESS) {
      drawBevelAndInnerRim(canvas, platePath, plateRect, s, recipe)
      drawBadgeAccent(canvas, plateRect, s, recipe.badgeAccent)
    }

    canvas.restoreToCount(fgSave)
    return output
  }

  private fun buildShapePath(
    shape: BaseShape,
    rect: RectF,
    cornerRadiusRatio: Float,
  ): Path {
    val path = Path()
    val w = rect.width()
    val h = rect.height()
    val cx = rect.centerX()
    val cy = rect.centerY()
    when (shape) {
      BaseShape.SQUIRCLE -> {
        // Superellipse n=4.6 gives classic tactile Smartisan/hardware squircle curve
        val rx = w / 2f
        val ry = h / 2f
        val n = 4.6
        val steps = 96
        for (i in 0 until steps) {
          val t = (2.0 * Math.PI * i) / steps
          val cosT = cos(t)
          val sinT = sin(t)
          val x = (cx + rx * kotlin.math.sign(cosT) * kotlin.math.abs(cosT).pow(2.0 / n)).toFloat()
          val y = (cy + ry * kotlin.math.sign(sinT) * kotlin.math.abs(sinT).pow(2.0 / n)).toFloat()
          if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        path.close()
      }
      BaseShape.CIRCLE -> {
        path.addCircle(cx, cy, min(w, h) / 2f, Path.Direction.CW)
      }
      BaseShape.STAMP -> {
        val r = min(w, h) * 0.14f
        path.addRoundRect(rect, r, r, Path.Direction.CW)
      }
      BaseShape.CHAMFER -> {
        val c = min(w, h) * 0.19f
        path.moveTo(rect.left + c, rect.top)
        path.lineTo(rect.right - c, rect.top)
        path.lineTo(rect.right, rect.top + c)
        path.lineTo(rect.right, rect.bottom - c)
        path.lineTo(rect.right - c, rect.bottom)
        path.lineTo(rect.left + c, rect.bottom)
        path.lineTo(rect.left, rect.bottom - c)
        path.lineTo(rect.left, rect.top + c)
        path.close()
      }
      BaseShape.FRAMELESS -> {
        val r = min(w, h) * cornerRadiusRatio.coerceIn(0.05f, 0.45f)
        path.addRoundRect(rect, r, r, Path.Direction.CW)
      }
    }
    return path
  }

  private fun drawOuterContactShadow(
    canvas: Canvas,
    platePath: Path,
    size: Float,
    strength: Float,
  ) {
    val ambientPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
      color = Color.argb((72 * strength).toInt().coerceIn(0, 120), 18, 16, 14)
      maskFilter = BlurMaskFilter((size * 0.045f).coerceAtLeast(2f), BlurMaskFilter.Blur.NORMAL)
    }
    canvas.save()
    canvas.translate(0f, size * 0.026f)
    canvas.drawPath(platePath, ambientPaint)
    canvas.restore()

    val contactPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
      color = Color.argb((46 * strength).toInt().coerceIn(0, 90), 10, 10, 10)
      maskFilter = BlurMaskFilter((size * 0.015f).coerceAtLeast(1.5f), BlurMaskFilter.Blur.NORMAL)
    }
    canvas.save()
    canvas.translate(0f, size * 0.010f)
    canvas.drawPath(platePath, contactPaint)
    canvas.restore()
  }

  private fun drawPlateSurface(
    canvas: Canvas,
    platePath: Path,
    rect: RectF,
    recipe: CraftStyleRecipe,
  ) {
    val base = recipe.baseColorArgb.toInt()
    val topLight = ColorUtils.blendARGB(base, Color.WHITE, 0.14f)
    val bottomDark = ColorUtils.blendARGB(base, Color.BLACK, 0.14f)

    val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
      shader = when (recipe.material) {
        SurfaceMaterial.CERAMIC, SurfaceMaterial.FROSTED_GLASS -> LinearGradient(
          rect.left, rect.top, rect.left, rect.bottom,
          intArrayOf(topLight, base, bottomDark),
          floatArrayOf(0f, 0.48f, 1f),
          Shader.TileMode.CLAMP,
        )
        SurfaceMaterial.BRUSHED_TITANIUM, SurfaceMaterial.ANODIZED_COPPER -> LinearGradient(
          rect.left, rect.top, rect.right, rect.bottom,
          intArrayOf(
            ColorUtils.blendARGB(base, Color.WHITE, 0.22f),
            base,
            ColorUtils.blendARGB(base, Color.BLACK, 0.16f),
            ColorUtils.blendARGB(base, Color.WHITE, 0.10f),
          ),
          floatArrayOf(0f, 0.38f, 0.72f, 1f),
          Shader.TileMode.CLAMP,
        )
        SurfaceMaterial.OBSIDIAN_MATTE, SurfaceMaterial.WARM_LEATHER -> RadialGradient(
          rect.centerX(), rect.top + rect.height() * 0.25f, rect.width() * 0.9f,
          intArrayOf(
            ColorUtils.blendARGB(base, Color.WHITE, 0.12f),
            base,
            ColorUtils.blendARGB(base, Color.BLACK, 0.20f),
          ),
          floatArrayOf(0f, 0.55f, 1f),
          Shader.TileMode.CLAMP,
        )
      }
    }
    canvas.drawPath(platePath, fillPaint)

    // Material texture grain overlay clipped inside plate
    if (recipe.textureGrain > 0.03f) {
      val save = canvas.save()
      canvas.clipPath(platePath)
      drawMaterialTexture(canvas, rect, recipe)
      canvas.restoreToCount(save)
    }
  }

  private fun drawMaterialTexture(canvas: Canvas, rect: RectF, recipe: CraftStyleRecipe) {
    val g = recipe.textureGrain.coerceIn(0f, 1f)
    when (recipe.material) {
      SurfaceMaterial.BRUSHED_TITANIUM, SurfaceMaterial.ANODIZED_COPPER -> {
        val linePaint = Paint().apply { strokeWidth = 1f }
        val step = (rect.height() / 42f).coerceAtLeast(2f)
        var y = rect.top
        var index = 0
        while (y < rect.bottom) {
          val light = index % 2 == 0
          linePaint.color = Color.argb(
            ((if (light) 22 else 16) * g).toInt(),
            if (light) 255 else 0,
            if (light) 255 else 0,
            if (light) 255 else 0,
          )
          canvas.drawLine(rect.left, y, rect.right, y, linePaint)
          y += step
          index++
        }
      }
      SurfaceMaterial.WARM_LEATHER -> {
        // Fine stitched border inside leather stamp
        val stitchInset = rect.width() * 0.065f
        val stitchRect = RectF(
          rect.left + stitchInset,
          rect.top + stitchInset,
          rect.right - stitchInset,
          rect.bottom - stitchInset,
        )
        val stitchPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
          style = Paint.Style.STROKE
          strokeWidth = (rect.width() * 0.012f).coerceAtLeast(1.2f)
          color = Color.argb((120 * g + 45).toInt().coerceAtMost(200), 245, 224, 196)
          pathEffect = android.graphics.DashPathEffect(
            floatArrayOf(rect.width() * 0.04f, rect.width() * 0.025f),
            0f,
          )
        }
        val r = rect.width() * 0.10f
        canvas.drawRoundRect(stitchRect, r, r, stitchPaint)
      }
      else -> {
        // Subtle top-lit soft specular dome
        val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
          shader = RadialGradient(
            rect.centerX(),
            rect.top + rect.height() * 0.15f,
            rect.width() * 0.65f,
            Color.argb((36 * g).toInt(), 255, 255, 255),
            Color.TRANSPARENT,
            Shader.TileMode.CLAMP,
          )
        }
        canvas.drawRect(rect, sheenPaint)
      }
    }
  }

  private fun drawForegroundContent(
    canvas: Canvas,
    plateRect: RectF,
    canvasSize: Float,
    recipe: CraftStyleRecipe,
    foregroundBitmap: Bitmap?,
    foregroundVector: ParsedVectorGraphic?,
    bakeOuterShadow: Boolean,
  ) {
    val targetSide = plateRect.width() * recipe.foregroundScale.coerceIn(0.30f, 1.05f)
    val cx = plateRect.centerX() + recipe.offsetX * plateRect.width() * 0.35f
    val cy = plateRect.centerY() + recipe.offsetY * plateRect.height() * 0.35f

    // Build an offscreen foreground layer so finishes & drop shadows apply uniformly
    val fgSize = targetSide.toInt().coerceAtLeast(16)
    val fgLayer = createBitmap(fgSize, fgSize, Bitmap.Config.ARGB_8888)
    val fgCanvas = Canvas(fgLayer)

    if (foregroundVector != null) {
      drawVectorToCanvas(fgCanvas, foregroundVector, fgSize.toFloat())
    } else if (foregroundBitmap != null) {
      val srcRect = RectF(0f, 0f, foregroundBitmap.width.toFloat(), foregroundBitmap.height.toFloat())
      val dstRect = RectF(0f, 0f, fgSize.toFloat(), fgSize.toFloat())
      val matrix = Matrix().apply { setRectToRect(srcRect, dstRect, Matrix.ScaleToFit.CENTER) }
      val bmpPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
      fgCanvas.drawBitmap(foregroundBitmap, matrix, bmpPaint)
    } else {
      // Clean fallback glyph if neither bitmap nor vector supplied
      drawFallbackMonogram(fgCanvas, fgSize.toFloat(), recipe.tintColorArgb.toInt())
    }

    val styledFg = applyForegroundFinish(fgLayer, recipe)

    val drawShadow = (recipe.baseShape != BaseShape.FRAMELESS && recipe.foregroundShadow > 0.03f) ||
      (recipe.baseShape == BaseShape.FRAMELESS && bakeOuterShadow && recipe.foregroundShadow > 0.03f)

    canvas.save()
    canvas.translate(cx, cy)
    canvas.rotate(recipe.rotationDegrees)

    val half = fgSize / 2f
    if (drawShadow) {
      val alphaBmp = styledFg.extractAlpha()
      val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb((115 * recipe.foregroundShadow).toInt().coerceIn(0, 175), 14, 12, 10)
        maskFilter = BlurMaskFilter(
          (canvasSize * 0.025f * recipe.foregroundShadow + 1f).coerceAtLeast(1.5f),
          BlurMaskFilter.Blur.NORMAL,
        )
      }
      canvas.drawBitmap(alphaBmp, -half, -half + canvasSize * 0.018f, shadowPaint)
      alphaBmp.recycle()
    }

    if (recipe.finish == ForegroundFinish.ENGRAVED_INSET) {
      // Subtle lower white highlight under engraved recess for carved 3D illusion
      val alphaBmp = styledFg.extractAlpha()
      val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(120, 255, 255, 255)
      }
      canvas.drawBitmap(alphaBmp, -half, -half + (canvasSize * 0.008f).coerceAtLeast(1f), rimPaint)
      alphaBmp.recycle()
    }

    val drawPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    canvas.drawBitmap(styledFg, -half, -half, drawPaint)
    canvas.restore()

    if (styledFg !== fgLayer) styledFg.recycle()
    fgLayer.recycle()
  }

  private fun applyForegroundFinish(source: Bitmap, recipe: CraftStyleRecipe): Bitmap {
    return when (recipe.finish) {
      ForegroundFinish.ORIGINAL -> source
      ForegroundFinish.MONO_EMBOSS -> {
        val out = createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
          colorFilter = PorterDuffColorFilter(recipe.tintColorArgb.toInt(), PorterDuff.Mode.SRC_IN)
        }
        c.drawBitmap(source, 0f, 0f, p)
        out
      }
      ForegroundFinish.METALLIC_FOIL -> {
        val out = createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        c.drawBitmap(source, 0f, 0f, null)
        val foilBase = recipe.tintColorArgb.toInt()
        val foilLight = ColorUtils.blendARGB(foilBase, Color.WHITE, 0.42f)
        val foilDark = ColorUtils.blendARGB(foilBase, Color.BLACK, 0.25f)
        val gradPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
          xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)
          shader = LinearGradient(
            0f, 0f, source.width.toFloat(), source.height.toFloat(),
            intArrayOf(foilLight, foilBase, foilDark, foilLight),
            floatArrayOf(0f, 0.4f, 0.75f, 1f),
            Shader.TileMode.CLAMP,
          )
        }
        c.drawRect(0f, 0f, source.width.toFloat(), source.height.toFloat(), gradPaint)
        out
      }
      ForegroundFinish.ENGRAVED_INSET -> {
        val out = createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        val cm = ColorMatrix().apply { setSaturation(0f) }
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
          colorFilter = ColorMatrixColorFilter(cm)
        }
        c.drawBitmap(source, 0f, 0f, p)
        val darkTint = ColorUtils.blendARGB(recipe.baseColorArgb.toInt(), Color.BLACK, 0.55f)
        val tintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
          xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)
          color = ColorUtils.setAlphaComponent(darkTint, 210)
        }
        c.drawRect(0f, 0f, source.width.toFloat(), source.height.toFloat(), tintPaint)
        out
      }
    }
  }

  private fun drawVectorToCanvas(
    canvas: Canvas,
    vector: ParsedVectorGraphic,
    targetSize: Float,
  ) {
    val scaleX = targetSize / vector.viewportWidth
    val scaleY = targetSize / vector.viewportHeight
    val scale = min(scaleX, scaleY)
    val dx = (targetSize - vector.viewportWidth * scale) / 2f
    val dy = (targetSize - vector.viewportHeight * scale) / 2f

    canvas.save()
    canvas.translate(dx, dy)
    canvas.scale(scale, scale)

    val pairs = VectorParser.toAndroidPaths(vector)
    for ((elem, path) in pairs) {
      elem.fillColorArgb?.let { fillArgb ->
        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
          style = Paint.Style.FILL
          color = fillArgb.toInt()
          alpha = (Color.alpha(fillArgb.toInt()) * elem.fillAlpha).toInt().coerceIn(0, 255)
        }
        canvas.drawPath(path, fillPaint)
      }
      if (elem.strokeColorArgb != null && elem.strokeWidth > 0f) {
        val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
          style = Paint.Style.STROKE
          color = elem.strokeColorArgb.toInt()
          strokeWidth = elem.strokeWidth
          strokeCap = Paint.Cap.ROUND
          strokeJoin = Paint.Join.ROUND
        }
        canvas.drawPath(path, strokePaint)
      }
    }
    canvas.restore()
  }

  private fun drawFallbackMonogram(canvas: Canvas, size: Float, tintColor: Int) {
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
      color = tintColor
      style = Paint.Style.STROKE
      strokeWidth = size * 0.10f
      strokeCap = Paint.Cap.ROUND
    }
    val inset = size * 0.24f
    canvas.drawRoundRect(inset, inset, size - inset, size - inset, size * 0.14f, size * 0.14f, paint)
  }

  private fun drawBevelAndInnerRim(
    canvas: Canvas,
    platePath: Path,
    rect: RectF,
    size: Float,
    recipe: CraftStyleRecipe,
  ) {
    if (recipe.bevelIntensity > 0.02f) {
      val topSpec = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = (size * 0.016f).coerceAtLeast(1.4f)
        shader = LinearGradient(
          rect.left, rect.top, rect.left, rect.bottom,
          intArrayOf(
            Color.argb((165 * recipe.bevelIntensity).toInt().coerceIn(0, 220), 255, 255, 255),
            Color.TRANSPARENT,
            Color.argb((95 * recipe.embossDepth).toInt().coerceIn(0, 150), 0, 0, 0),
          ),
          floatArrayOf(0f, 0.35f, 1f),
          Shader.TileMode.CLAMP,
        )
      }
      canvas.drawPath(platePath, topSpec)
    }

    if (recipe.embossDepth > 0.05f) {
      val outline = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = (size * 0.008f).coerceAtLeast(1f)
        color = Color.argb((45 * recipe.embossDepth).toInt().coerceIn(0, 90), 0, 0, 0)
      }
      canvas.drawPath(platePath, outline)
    }
  }

  private fun drawBadgeAccent(
    canvas: Canvas,
    rect: RectF,
    size: Float,
    accent: BadgeAccent,
  ) {
    when (accent) {
      BadgeAccent.NONE -> Unit
      BadgeAccent.CORNER_RIVET -> {
        val r = (size * 0.024f).coerceAtLeast(2f)
        val m = size * 0.09f
        val pts = listOf(
          rect.left + m to rect.top + m,
          rect.right - m to rect.top + m,
          rect.left + m to rect.bottom - m,
          rect.right - m to rect.bottom - m,
        )
        val rivetDark = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(120, 40, 40, 45) }
        val rivetLight = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(200, 245, 245, 248) }
        for ((x, y) in pts) {
          canvas.drawCircle(x, y + 0.8f, r, rivetDark)
          canvas.drawCircle(x, y, r * 0.82f, rivetLight)
        }
      }
      BadgeAccent.VERMILION_SEAL -> {
        val r = size * 0.065f
        val cx = rect.right - size * 0.14f
        val cy = rect.bottom - size * 0.14f
        val sealPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFB8382C.toInt() }
        val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
          style = Paint.Style.STROKE
          strokeWidth = (size * 0.01f).coerceAtLeast(1f)
          color = Color.argb(160, 255, 245, 240)
        }
        canvas.drawCircle(cx, cy, r, sealPaint)
        canvas.drawCircle(cx, cy, r * 0.72f, rimPaint)
      }
      BadgeAccent.BRASS_TAG -> {
        val tagW = size * 0.19f
        val tagH = size * 0.085f
        val tagRect = RectF(
          rect.right - size * 0.07f - tagW,
          rect.top + size * 0.075f,
          rect.right - size * 0.07f,
          rect.top + size * 0.075f + tagH,
        )
        val tagPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
          shader = LinearGradient(
            tagRect.left, tagRect.top, tagRect.right, tagRect.bottom,
            0xFFE7C278.toInt(), 0xFFA6742E.toInt(), Shader.TileMode.CLAMP,
          )
        }
        canvas.drawRoundRect(tagRect, tagH / 2f, tagH / 2f, tagPaint)
      }
    }
  }
}
