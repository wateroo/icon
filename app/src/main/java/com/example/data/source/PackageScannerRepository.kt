package com.example.data.source

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.util.Xml
import androidx.core.content.res.ResourcesCompat
import androidx.core.graphics.createBitmap
import com.example.domain.engine.PinyinSearchUtil
import com.example.domain.model.CatalogIconItem
import com.example.domain.model.IconSourceType
import com.example.domain.model.InstalledIconPackInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.xmlpull.v1.XmlPullParser
import java.io.InputStreamReader
import java.util.Locale

data class InstalledLauncherApp(
  val packageName: String,
  val activityName: String,
  val label: String,
  val pinyinKey: String,
)

data class PackAppFilterEntry(
  val packPackageName: String,
  val packLabel: String,
  val componentInfo: String, // ComponentInfo{pkg/cls}
  val targetPackage: String,
  val drawableName: String,
)

/**
 * Abstract IconSource contract inspired by local-first IconCatalog design.
 * Keeps local installed packs, user vectors, and future remote mirrors cleanly decoupled.
 */
interface IconSource {
  val sourceId: String
  val sourceName: String
  suspend fun loadCatalogItems(): List<CatalogIconItem>
}

class PackageScannerRepository(private val context: Context) {

  private val pm: PackageManager = context.packageManager

  private val iconPackActions = listOf(
    "org.adw.launcher.THEMES",
    "com.novalauncher.THEME",
    "com.gau.go.launcherex.theme",
    "com.anddoes.launcher.THEME",
    "com.teslacoilsw.launcher.THEME",
    "ginlemon.smartlauncher.THEMES",
    "org.adw.launcher.icons.ACTION_PICK_ICON",
    "com.sonymobile.home.ICON_PACK",
    "com.dlto.atom.launcher.THEME",
    "com.lge.launcher2.THEME",
  )

  suspend fun scanInstalledLauncherApps(): List<InstalledLauncherApp> = withContext(Dispatchers.IO) {
    val mainIntent = Intent(Intent.ACTION_MAIN).apply {
      addCategory(Intent.CATEGORY_LAUNCHER)
    }
    val resolved = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      pm.queryIntentActivities(mainIntent, PackageManager.ResolveInfoFlags.of(0L))
    } else {
      @Suppress("DEPRECATION")
      pm.queryIntentActivities(mainIntent, 0)
    }

    val seenPackages = HashSet<String>(resolved.size)
    val apps = ArrayList<InstalledLauncherApp>(resolved.size)
    for (ri in resolved) {
      val ai = ri.activityInfo ?: continue
      val pkg = ai.packageName ?: continue
      if (pkg == context.packageName) continue
      if (!seenPackages.add(pkg)) continue
      val label = ri.loadLabel(pm)?.toString()?.trim()?.ifEmpty { pkg } ?: pkg
      apps += InstalledLauncherApp(
        packageName = pkg,
        activityName = ai.name ?: "",
        label = label,
        pinyinKey = PinyinSearchUtil.buildSearchKey(label, pkg),
      )
    }
    apps.sortedBy { it.label.lowercase(Locale.ROOT) }
  }

  suspend fun scanInstalledLauncherPackageSet(): Set<String> = withContext(Dispatchers.IO) {
    val mainIntent = Intent(Intent.ACTION_MAIN).apply {
      addCategory(Intent.CATEGORY_LAUNCHER)
    }
    val resolved = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      pm.queryIntentActivities(mainIntent, PackageManager.ResolveInfoFlags.of(0L))
    } else {
      @Suppress("DEPRECATION")
      pm.queryIntentActivities(mainIntent, 0)
    }
    val packages = HashSet<String>(resolved.size)
    for (ri in resolved) {
      val pkg = ri.activityInfo?.packageName ?: continue
      if (pkg != context.packageName) packages.add(pkg)
    }
    packages
  }

  suspend fun scanInstalledIconPacks(): List<InstalledIconPackInfo> = withContext(Dispatchers.IO) {
    val packPackages = linkedMapOf<String, String>()
    for (action in iconPackActions) {
      val intent = Intent(action)
      val list = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0L))
      } else {
        @Suppress("DEPRECATION")
        pm.queryIntentActivities(intent, 0)
      }
      for (ri in list) {
        val ai = ri.activityInfo ?: continue
        val pkg = ai.packageName ?: continue
        if (pkg == context.packageName) continue
        if (!packPackages.containsKey(pkg)) {
          val appLabel = ai.applicationInfo?.let {
            runCatching { pm.getApplicationLabel(it)?.toString()?.trim() }.getOrNull()
          }
          val label = appLabel?.ifEmpty { null }
            ?: ri.loadLabel(pm)?.toString()?.trim()?.ifEmpty { pkg }
            ?: pkg
          packPackages[pkg] = label
        }
      }
    }

    packPackages.map { (pkg, label) ->
      val parsed = parsePackAppFilter(pkg, label)
      val drawables = if (parsed.isEmpty()) parsePackDrawableXml(pkg) else emptyList()
      InstalledIconPackInfo(
        packageName = pkg,
        label = label,
        iconCount = maxOf(parsed.distinctBy { it.drawableName }.size, drawables.size),
        hasAppFilter = parsed.isNotEmpty(),
      )
    }
  }

  suspend fun loadAppFilterMappings(
    packPackageName: String,
    packLabel: String,
  ): List<PackAppFilterEntry> = withContext(Dispatchers.IO) {
    parsePackAppFilter(packPackageName, packLabel)
  }

  suspend fun loadPackCatalogIcons(
    packPackageName: String,
    packLabel: String,
  ): List<CatalogIconItem> = withContext(Dispatchers.IO) {
    val filterEntries = parsePackAppFilter(packPackageName, packLabel)
    val grouped = filterEntries.groupBy { it.drawableName }
    val items = mutableListOf<CatalogIconItem>()

    if (grouped.isNotEmpty()) {
      for ((drawableName, entries) in grouped) {
        val display = drawableName.replace('_', ' ').replaceFirstChar { it.uppercase() }
        items += CatalogIconItem(
          id = "pack_${packPackageName}_$drawableName",
          name = display,
          category = packLabel,
          pinyinKey = PinyinSearchUtil.buildSearchKey(display, drawableName),
          sourceType = IconSourceType.INSTALLED_PACK,
          sourceRef = "$packPackageName/$drawableName",
          packPackageName = packPackageName,
          drawableName = drawableName,
          mappedPackages = entries.map { it.targetPackage }.distinct(),
        )
      }
    } else {
      for (drawableName in parsePackDrawableXml(packPackageName)) {
        val display = drawableName.replace('_', ' ').replaceFirstChar { it.uppercase() }
        items += CatalogIconItem(
          id = "pack_${packPackageName}_$drawableName",
          name = display,
          category = packLabel,
          pinyinKey = PinyinSearchUtil.buildSearchKey(display, drawableName),
          sourceType = IconSourceType.INSTALLED_PACK,
          sourceRef = "$packPackageName/$drawableName",
          packPackageName = packPackageName,
          drawableName = drawableName,
        )
      }
    }
    items
  }

  suspend fun loadAppOriginalBitmap(
    packageName: String,
    sizePx: Int = 192,
  ): Bitmap? = withContext(Dispatchers.IO) {
    runCatching {
      val drawable = pm.getApplicationIcon(packageName)
      drawableToBitmap(drawable, sizePx)
    }.getOrNull()
  }

  suspend fun loadPackDrawableBitmap(
    packPackageName: String,
    drawableName: String,
    sizePx: Int = 192,
  ): Bitmap? = withContext(Dispatchers.IO) {
    runCatching {
      val res = pm.getResourcesForApplication(packPackageName)
      val resId = res.getIdentifier(drawableName, "drawable", packPackageName)
      if (resId == 0) return@runCatching null
      val drawable = ResourcesCompat.getDrawable(res, resId, null) ?: return@runCatching null
      drawableToBitmap(drawable, sizePx)
    }.getOrNull()
  }

  private fun parsePackAppFilter(
    packPackageName: String,
    packLabel: String,
  ): List<PackAppFilterEntry> {
    val entries = mutableListOf<PackAppFilterEntry>()
    runCatching {
      val res = pm.getResourcesForApplication(packPackageName)
      val xmlId = res.getIdentifier("appfilter", "xml", packPackageName)
      if (xmlId != 0) {
        val parser = res.getXml(xmlId)
        readAppFilterParser(parser, packPackageName, packLabel, entries)
        parser.close()
      } else {
        val rawId = res.getIdentifier("appfilter", "raw", packPackageName)
        if (rawId != 0) {
          res.openRawResource(rawId).use { input ->
            val parser = Xml.newPullParser().apply {
              setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
              setInput(InputStreamReader(input))
            }
            readAppFilterParser(parser, packPackageName, packLabel, entries)
          }
        } else {
          res.assets.open("appfilter.xml").use { input ->
            val parser = Xml.newPullParser().apply {
              setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
              setInput(InputStreamReader(input))
            }
            readAppFilterParser(parser, packPackageName, packLabel, entries)
          }
        }
      }
    }
    return entries
  }

  private fun readAppFilterParser(
    parser: XmlPullParser,
    packPackageName: String,
    packLabel: String,
    out: MutableList<PackAppFilterEntry>,
  ) {
    var event = parser.eventType
    while (event != XmlPullParser.END_DOCUMENT) {
      if (event == XmlPullParser.START_TAG && parser.name == "item") {
        val component = parser.getAttributeValue(null, "component").orEmpty()
        val drawable = parser.getAttributeValue(null, "drawable").orEmpty()
        if (component.startsWith("ComponentInfo{") && drawable.isNotBlank()) {
          val inner = component.removePrefix("ComponentInfo{").removeSuffix("}")
          val targetPkg = inner.substringBefore('/').trim()
          if (targetPkg.isNotEmpty()) {
            out += PackAppFilterEntry(
              packPackageName = packPackageName,
              packLabel = packLabel,
              componentInfo = component,
              targetPackage = targetPkg,
              drawableName = drawable,
            )
          }
        }
      }
      event = parser.next()
    }
  }

  private fun parsePackDrawableXml(packPackageName: String): List<String> {
    val names = linkedSetOf<String>()
    runCatching {
      val res: Resources = pm.getResourcesForApplication(packPackageName)
      val xmlId = res.getIdentifier("drawable", "xml", packPackageName)
      if (xmlId != 0) {
        val parser = res.getXml(xmlId)
        readDrawableXmlParser(parser, names)
        parser.close()
      } else {
        res.assets.open("drawable.xml").use { input ->
          val parser = Xml.newPullParser().apply {
            setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
            setInput(InputStreamReader(input))
          }
          readDrawableXmlParser(parser, names)
        }
      }
    }
    return names.toList()
  }

  private fun readDrawableXmlParser(parser: XmlPullParser, out: MutableSet<String>) {
    var event = parser.eventType
    while (event != XmlPullParser.END_DOCUMENT) {
      if (event == XmlPullParser.START_TAG && parser.name == "item") {
        val d = parser.getAttributeValue(null, "drawable")
        if (!d.isNullOrBlank()) out += d
      }
      event = parser.next()
    }
  }

  fun drawableToBitmap(drawable: Drawable, sizePx: Int): Bitmap {
    if (drawable is BitmapDrawable && drawable.bitmap != null) {
      val bmp = drawable.bitmap
      if (bmp.width == sizePx && bmp.height == sizePx) {
        return bmp.copy(Bitmap.Config.ARGB_8888, false)
      }
      return Bitmap.createScaledBitmap(bmp, sizePx, sizePx, true)
    }
    val out = createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(out)
    drawable.setBounds(0, 0, sizePx, sizePx)
    drawable.draw(canvas)
    return out
  }
}
