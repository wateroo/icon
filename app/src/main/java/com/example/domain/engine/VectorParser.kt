package com.example.domain.engine

import android.graphics.Path
import android.util.Xml
import androidx.core.graphics.PathParser
import com.example.domain.model.CatalogIconItem
import com.example.domain.model.IconSourceType
import com.example.domain.model.ParsedVectorGraphic
import com.example.domain.model.VectorPathElement
import org.xmlpull.v1.XmlPullParser
import java.io.StringReader
import java.security.MessageDigest
import java.util.Locale

object VectorParser {

  fun parse(rawContent: String): Result<ParsedVectorGraphic> = runCatching {
    val trimmed = rawContent.trim()
    require(trimmed.isNotEmpty()) { "矢量文件内容为空" }

    val parser = Xml.newPullParser().apply {
      setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
      setInput(StringReader(trimmed))
    }

    var viewportWidth = 24f
    var viewportHeight = 24f
    var isAndroidVector = false
    val elements = mutableListOf<VectorPathElement>()

    var eventType = parser.eventType
    while (eventType != XmlPullParser.END_DOCUMENT) {
      if (eventType == XmlPullParser.START_TAG) {
        val tag = parser.name.lowercase(Locale.ROOT)
        when (tag) {
          "vector" -> {
            isAndroidVector = true
            viewportWidth = parseFloatAttr(parser, "android:viewportWidth")
              ?: parseFloatAttr(parser, "viewportWidth") ?: 24f
            viewportHeight = parseFloatAttr(parser, "android:viewportHeight")
              ?: parseFloatAttr(parser, "viewportHeight") ?: 24f
          }
          "svg" -> {
            val vb = parser.getAttributeValue(null, "viewBox")
            if (!vb.isNullOrBlank()) {
              val parts = vb.trim().split(Regex("[\\s,]+")).mapNotNull { it.toFloatOrNull() }
              if (parts.size == 4 && parts[2] > 0f && parts[3] > 0f) {
                viewportWidth = parts[2]
                viewportHeight = parts[3]
              }
            } else {
              viewportWidth = parseSvgLength(parser.getAttributeValue(null, "width")) ?: 24f
              viewportHeight = parseSvgLength(parser.getAttributeValue(null, "height")) ?: 24f
            }
          }
          "path" -> {
            val d = if (isAndroidVector) {
              parser.getAttributeValue(null, "android:pathData")
                ?: parser.getAttributeValue(null, "pathData")
            } else {
              parser.getAttributeValue(null, "d")
                ?: parser.getAttributeValue(null, "android:pathData")
            }
            if (!d.isNullOrBlank()) {
              val fill = parseColor(
                parser.getAttributeValue(null, "android:fillColor")
                  ?: parser.getAttributeValue(null, "fill")
                  ?: styleValue(parser, "fill"),
                defaultColor = if (isAndroidVector) null else 0xFF222224L,
              )
              val stroke = parseColor(
                parser.getAttributeValue(null, "android:strokeColor")
                  ?: parser.getAttributeValue(null, "stroke")
                  ?: styleValue(parser, "stroke"),
                defaultColor = null,
              )
              val strokeWidth = parseFloatAttr(parser, "android:strokeWidth")
                ?: parseSvgLength(parser.getAttributeValue(null, "stroke-width"))
                ?: parseSvgLength(styleValue(parser, "stroke-width"))
                ?: 0f
              val fillAlpha = parseFloatAttr(parser, "android:fillAlpha")
                ?: parseFloatAttr(parser, "fill-opacity")
                ?: parseFloatAttr(parser, "opacity")
                ?: 1f

              // Validate path data via PathParser
              val testPath = PathParser.createPathFromPathData(d)
              if (testPath != null) {
                elements += VectorPathElement(
                  pathData = d,
                  fillColorArgb = fill,
                  strokeColorArgb = stroke,
                  strokeWidth = strokeWidth,
                  fillAlpha = fillAlpha.coerceIn(0f, 1f),
                )
              }
            }
          }
          "rect" -> {
            val x = parseSvgLength(parser.getAttributeValue(null, "x")) ?: 0f
            val y = parseSvgLength(parser.getAttributeValue(null, "y")) ?: 0f
            val w = parseSvgLength(parser.getAttributeValue(null, "width")) ?: 0f
            val h = parseSvgLength(parser.getAttributeValue(null, "height")) ?: 0f
            val rx = (parseSvgLength(parser.getAttributeValue(null, "rx"))
              ?: parseSvgLength(parser.getAttributeValue(null, "ry")) ?: 0f)
              .coerceAtMost(minOf(w, h) / 2f)
            if (w > 0f && h > 0f) {
              val d = if (rx > 0f) {
                "M${x + rx},$y H${x + w - rx} A$rx,$rx 0 0 1 ${x + w},${y + rx} " +
                  "V${y + h - rx} A$rx,$rx 0 0 1 ${x + w - rx},${y + h} " +
                  "H${x + rx} A$rx,$rx 0 0 1 $x,${y + h - rx} " +
                  "V${y + rx} A$rx,$rx 0 0 1 ${x + rx},$y Z"
              } else {
                "M$x,$y H${x + w} V${y + h} H$x Z"
              }
              elements += buildSvgShapeElement(parser, d)
            }
          }
          "circle" -> {
            val cx = parseSvgLength(parser.getAttributeValue(null, "cx")) ?: 0f
            val cy = parseSvgLength(parser.getAttributeValue(null, "cy")) ?: 0f
            val r = parseSvgLength(parser.getAttributeValue(null, "r")) ?: 0f
            if (r > 0f) {
              val d = "M${cx - r},$cy A$r,$r 0 1 0 ${cx + r},$cy A$r,$r 0 1 0 ${cx - r},$cy Z"
              elements += buildSvgShapeElement(parser, d)
            }
          }
          "ellipse" -> {
            val cx = parseSvgLength(parser.getAttributeValue(null, "cx")) ?: 0f
            val cy = parseSvgLength(parser.getAttributeValue(null, "cy")) ?: 0f
            val rx = parseSvgLength(parser.getAttributeValue(null, "rx")) ?: 0f
            val ry = parseSvgLength(parser.getAttributeValue(null, "ry")) ?: 0f
            if (rx > 0f && ry > 0f) {
              val d = "M${cx - rx},$cy A$rx,$ry 0 1 0 ${cx + rx},$cy A$rx,$ry 0 1 0 ${cx - rx},$cy Z"
              elements += buildSvgShapeElement(parser, d)
            }
          }
          "polygon", "polyline" -> {
            val pts = parser.getAttributeValue(null, "points")
              ?.trim()
              ?.split(Regex("[\\s,]+"))
              ?.mapNotNull { it.toFloatOrNull() }
              .orEmpty()
            if (pts.size >= 4) {
              val sb = StringBuilder("M${pts[0]},${pts[1]}")
              var idx = 2
              while (idx + 1 < pts.size) {
                sb.append(" L${pts[idx]},${pts[idx + 1]}")
                idx += 2
              }
              if (tag == "polygon") sb.append(" Z")
              elements += buildSvgShapeElement(parser, sb.toString())
            }
          }
          "line" -> {
            val x1 = parseSvgLength(parser.getAttributeValue(null, "x1")) ?: 0f
            val y1 = parseSvgLength(parser.getAttributeValue(null, "y1")) ?: 0f
            val x2 = parseSvgLength(parser.getAttributeValue(null, "x2")) ?: 0f
            val y2 = parseSvgLength(parser.getAttributeValue(null, "y2")) ?: 0f
            val d = "M$x1,$y1 L$x2,$y2"
            elements += buildSvgShapeElement(parser, d, defaultFill = null)
          }
        }
      }
      eventType = parser.next()
    }

    require(elements.isNotEmpty()) { "未在文件中检测到有效矢量路径" }

    ParsedVectorGraphic(
      viewportWidth = viewportWidth.coerceAtLeast(1f),
      viewportHeight = viewportHeight.coerceAtLeast(1f),
      paths = elements,
      sha256 = sha256Hex(trimmed.toByteArray()),
    )
  }

  fun toAndroidPaths(graphic: ParsedVectorGraphic): List<Pair<VectorPathElement, Path>> {
    return graphic.paths.mapNotNull { element ->
      runCatching { PathParser.createPathFromPathData(element.pathData) }
        .getOrNull()
        ?.let { element to it }
    }
  }

  private fun buildSvgShapeElement(
    parser: XmlPullParser,
    pathData: String,
    defaultFill: Long? = 0xFF222224L,
  ): VectorPathElement {
    val fill = parseColor(
      parser.getAttributeValue(null, "fill") ?: styleValue(parser, "fill"),
      defaultColor = defaultFill,
    )
    val stroke = parseColor(
      parser.getAttributeValue(null, "stroke") ?: styleValue(parser, "stroke"),
      defaultColor = null,
    )
    val strokeWidth = parseSvgLength(parser.getAttributeValue(null, "stroke-width"))
      ?: parseSvgLength(styleValue(parser, "stroke-width"))
      ?: if (stroke != null && fill == null) 2f else 0f
    val opacity = parseFloatAttr(parser, "fill-opacity") ?: parseFloatAttr(parser, "opacity") ?: 1f
    return VectorPathElement(
      pathData = pathData,
      fillColorArgb = fill,
      strokeColorArgb = stroke,
      strokeWidth = strokeWidth,
      fillAlpha = opacity.coerceIn(0f, 1f),
    )
  }

  private fun styleValue(parser: XmlPullParser, prop: String): String? {
    val style = parser.getAttributeValue(null, "style") ?: return null
    return style.split(';')
      .map { it.trim() }
      .firstOrNull { it.startsWith("$prop:", ignoreCase = true) }
      ?.substringAfter(':')
      ?.trim()
  }

  private fun parseFloatAttr(parser: XmlPullParser, name: String): Float? =
    parser.getAttributeValue(null, name)?.trim()?.toFloatOrNull()

  private fun parseSvgLength(raw: String?): Float? {
    val cleaned = raw?.trim()?.removeSuffix("px")?.removeSuffix("dp")?.removeSuffix("pt") ?: return null
    return cleaned.toFloatOrNull()
  }

  private fun parseColor(raw: String?, defaultColor: Long?): Long? {
    val v = raw?.trim()?.lowercase(Locale.ROOT) ?: return defaultColor
    if (v.isEmpty() || v == "none" || v == "transparent") return null
    if (v.startsWith("url(")) return defaultColor
    val named = namedSvgColors[v]
    if (named != null) return named
    if (v.startsWith("#")) {
      val hex = v.substring(1)
      return when (hex.length) {
        3 -> {
          val r = hex[0].toString().repeat(2)
          val g = hex[1].toString().repeat(2)
          val b = hex[2].toString().repeat(2)
          ("FF$r$g$b").toLongOrNull(16) ?: defaultColor
        }
        6 -> ("FF$hex").toLongOrNull(16) ?: defaultColor
        8 -> hex.toLongOrNull(16) ?: defaultColor
        else -> defaultColor
      }
    }
    return defaultColor
  }

  private val namedSvgColors = mapOf(
    "black" to 0xFF000000L,
    "white" to 0xFFFFFFFFL,
    "red" to 0xFFD9382CL,
    "blue" to 0xFF2D6CE0L,
    "green" to 0xFF2E8B57L,
    "gray" to 0xFF808080L,
    "grey" to 0xFF808080L,
    "orange" to 0xFFE67E22L,
    "gold" to 0xFFC58A3BL,
    "silver" to 0xFFB8BDC4L,
  )

  fun sha256Hex(bytes: ByteArray): String {
    val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
    return digest.joinToString("") { "%02x".format(it) }
  }
}

object BuiltinCraftGlyphs {
  val items: List<CatalogIconItem> by lazy {
    listOf(
      glyph("builtin_hammer", "工坊铁锤", "工具", "M14.7,6.3a1,1 0 0,0 0,1.4l1.6,1.6a1,1 0 0,0 1.4,0l3.77,-3.77a6,6 0 0,1 -7.94,7.94l-6.91,6.91a2.12,2.12 0 0,1 -3,-3l6.91,-6.91a6,6 0 0,1 7.94,-7.94l-3.76,3.76z", 0xFFB8382CL),
      glyph("builtin_craft_mallet", "匠心锤徽", "工具", "M2,19 L4.5,21.5 L13.5,12.5 L11,10 Z M10,7 L15,2 L22,9 L19.5,11.5 L17,9 L14,12 L12,10 L14.5,7.5 Z", 0xFFB8863BL),
      glyph("builtin_camera", "精密相机", "影像", "M9,3 L7.17,5 L4,5 C2.9,5 2,5.9 2,7 L2,19 C2,20.1 2.9,21 4,21 L20,21 C21.1,21 22,20.1 22,19 L22,7 C22,5.9 21.1,5 20,5 L16.83,5 L15,3 Z M12,18 C9.24,18 7,15.76 7,13 C7,10.24 9.24,8 12,8 C14.76,8 17,10.24 17,13 C17,15.76 14.76,18 12,18 Z", 0xFF2B6CB0L),
      glyph("builtin_compass", "黄铜罗盘", "导航", "M12,2 A10,10 0 1,0 22,12 A10,10 0 0,0 12,2 Z M14.19,14.19 L6,18 L9.81,9.81 L18,6 Z", 0xFFC58A4BL),
      glyph("builtin_music", "黑胶音符", "影音", "M12,3 L12,13.55 C11.41,13.21 10.73,13 10,13 C7.79,13 6,14.79 6,17 C6,19.21 7.79,21 10,21 C12.21,21 14,19.21 14,17 L14,7 L18,7 L18,3 Z", 0xFFD94A38L),
      glyph("builtin_mail", "火漆信笺", "通讯", "M20,4 L4,4 C2.9,4 2,4.9 2,6 L2,18 C2,19.1 2.9,20 4,20 L20,20 C21.1,20 22,19.1 22,18 L22,6 C22,4.9 21.1,4 20,4 Z M20,8 L12,13 L4,8 L4,6 L12,11 L20,6 Z", 0xFF2E7D5BL),
      glyph("builtin_clock", "机械表盘", "效率", "M12,2 C6.5,2 2,6.5 2,12 C2,17.5 6.5,22 12,22 C17.5,22 22,17.5 22,12 C22,6.5 17.5,2 12,2 Z M16.2,16.2 L11,13 L11,7 L12.5,7 L12.5,12.2 L17,14.9 Z", 0xFF3E4551L),
      glyph("builtin_shield", "锻钢盾牌", "安全", "M12,1 L3,5 L3,11 C3,16.55 6.84,21.74 12,23 C17.16,21.74 21,16.55 21,11 L21,5 Z M10,17 L6,13 L7.41,11.59 L10,14.17 L16.59,7.58 L18,9 Z", 0xFF287259L),
      glyph("builtin_folder", "牛皮卷宗", "系统", "M10,4 L4,4 C2.9,4 2.01,4.9 2.01,6 L2,18 C2,19.1 2.9,20 4,20 L20,20 C21.1,20 22,19.1 22,18 L22,8 C22,6.9 21.1,6 20,6 L12,6 Z", 0xFFB0753EL),
      glyph("builtin_terminal", "极客终端", "开发", "M4,4 L20,4 C21.1,4 22,4.9 22,6 L22,18 C22,19.1 21.1,20 20,20 L4,20 C2.9,20 2,19.1 2,18 L2,6 C2,4.9 2.9,4 4,4 Z M7,15 L10,12 L7,9 L8.4,7.6 L12.8,12 L8.4,16.4 Z M13,15 L17,15 L17,17 L13,17 Z", 0xFF25282EL),
      glyph("builtin_phone", "复古听筒", "通讯", "M6.62,10.79 C8.06,13.62 10.38,15.94 13.21,17.38 L15.41,15.18 C15.69,14.9 16.08,14.82 16.43,14.93 C17.55,15.3 18.75,15.5 20,15.5 C20.55,15.5 21,15.95 21,16.5 L21,20 C21,20.55 20.55,21 20,21 C10.61,21 3,13.39 3,4 C3,3.45 3.45,3 4,3 L7.5,3 C8.05,3 8.5,3.45 8.5,4 C8.5,5.25 8.7,6.45 9.07,7.57 C9.18,7.92 9.1,8.31 8.82,8.59 Z", 0xFF2D8A56L),
      glyph("builtin_settings", "精密齿轮", "系统", "M19.14,12.94 C19.18,12.64 19.2,12.33 19.2,12 C19.2,11.68 19.18,11.36 19.13,11.06 L21.16,9.48 C21.34,9.34 21.39,9.07 21.28,8.87 L19.36,5.55 C19.24,5.33 18.99,5.26 18.77,5.33 L16.38,6.29 C15.88,5.91 15.35,5.59 14.76,5.35 L14.4,2.81 C14.36,2.57 14.16,2.4 13.92,2.4 L10.08,2.4 C9.84,2.4 9.65,2.57 9.61,2.81 L9.25,5.35 C8.66,5.59 8.12,5.92 7.63,6.29 L5.24,5.33 C5.02,5.25 4.77,5.33 4.65,5.55 L2.74,8.87 C2.62,9.08 2.66,9.34 2.86,9.48 L4.89,11.06 C4.84,11.36 4.8,11.69 4.8,12 C4.8,12.31 4.82,12.64 4.87,12.94 L2.84,14.52 C2.66,14.66 2.61,14.93 2.72,15.13 L4.64,18.45 C4.76,18.67 5.01,18.74 5.23,18.67 L7.62,17.71 C8.12,18.09 8.65,18.41 9.24,18.65 L9.6,21.19 C9.65,21.43 9.84,21.6 10.08,21.6 L13.92,21.6 C14.16,21.6 14.36,21.43 14.39,21.19 L14.75,18.65 C15.34,18.41 15.88,18.09 16.37,17.71 L18.76,18.67 C18.98,18.75 19.23,18.67 19.35,18.45 L21.27,15.13 C21.39,14.91 21.34,14.66 21.15,14.52 Z M12,15.6 C10.02,15.6 8.4,13.98 8.4,12 C8.4,10.02 10.02,8.4 12,8.4 C13.98,8.4 15.6,10.02 15.6,12 C15.6,13.98 13.98,15.6 12,15.6 Z", 0xFF565E68L),
      glyph("builtin_globe", "地球经纬", "网络", "M12,2 C6.48,2 2,6.48 2,12 C2,17.52 6.48,22 12,22 C17.52,22 22,17.52 22,12 C22,6.48 17.52,2 12,2 Z M11,19.93 C7.05,19.44 4,16.08 4,12 C4,11.38 4.08,10.79 4.21,10.21 L9,15 L9,16 C9,17.1 9.9,18 11,18 Z M17.9,17.39 C17.64,16.58 16.9,16 16,16 L15,16 L15,13 C15,12.45 14.55,12 14,12 L8,12 L8,10 L10,10 C10.55,10 11,9.55 11,9 L11,7 L13,7 C14.1,7 15,6.1 15,5 L15,4.59 C17.93,5.78 20,8.65 20,12 C20,14.08 19.2,15.97 17.9,17.39 Z", 0xFF2874C8L),
      glyph("builtin_calendar", "日历页签", "效率", "M19,4 L18,4 L18,2 L16,2 L16,4 L8,4 L8,2 L6,2 L6,4 L5,4 C3.89,4 3.01,4.9 3.01,6 L3,20 C3,21.1 3.89,22 5,22 L19,22 C20.1,22 21,21.1 21,20 L21,6 C21,4.9 20.1,4 19,4 Z M19,20 L5,20 L5,10 L19,10 Z M19,8 L5,8 L5,6 L19,6 Z", 0xFFC84332L),
      glyph("builtin_bookmark", "丝带书签", "阅读", "M17,3 L7,3 C5.9,3 5,3.9 5,5 L5,21 L12,18 L19,21 L19,5 C19,3.9 18.1,3 17,3 Z", 0xFF9B3846L),
      glyph("builtin_bolt", "高压闪电", "工具", "M7,2 L17,2 L13.5,9 L18,9 L9,22 L11,13 L7,13 Z", 0xFFD4922AL),
    )
  }

  fun findById(id: String): CatalogIconItem? = items.firstOrNull { it.id == id }

  private fun glyph(
    id: String,
    name: String,
    category: String,
    pathData: String,
    colorArgb: Long,
  ): CatalogIconItem {
    val vector = ParsedVectorGraphic(
      viewportWidth = 24f,
      viewportHeight = 24f,
      paths = listOf(VectorPathElement(pathData = pathData, fillColorArgb = colorArgb)),
      sha256 = VectorParser.sha256Hex(pathData.toByteArray()),
    )
    return CatalogIconItem(
      id = id,
      name = name,
      category = category,
      pinyinKey = PinyinSearchUtil.buildSearchKey(name, id),
      sourceType = IconSourceType.BUILTIN_GLYPH,
      sourceRef = id,
      vectorGraphic = vector,
      sha256 = vector.sha256,
    )
  }
}
