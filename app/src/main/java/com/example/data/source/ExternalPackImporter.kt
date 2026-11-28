package com.example.data.source

import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import com.example.domain.engine.CraftRenderEngine
import com.example.domain.engine.VectorParser
import com.example.domain.engine.apk.BinaryXmlDecoder
import com.example.domain.model.BaseShape
import com.example.domain.model.CraftStyleRecipe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

data class ImportedPackResult(
  val packId: String,
  val name: String,
  val packageName: String,
  val iconCount: Int,
  val entries: List<ImportedIconEntry>,
)

data class ImportedIconEntry(
  val entryId: String,
  val drawableName: String,
  val safeFileName: String,
  val title: String,
  val category: String,
  val mappedPackages: List<String>,
  val pngBytes: ByteArray?,
  val sha256: String,
)

object ExternalPackImporter {

  private val SYSTEM_DRAWABLE_PREFIXES = listOf(
    "abc_", "mtrl_", "m3_", "design_", "notification_", "common_google_",
    "googleg_", "avd_", "btn_checkbox_", "btn_radio_", "ic_mtrl_",
    "ic_launcher_background", "ic_launcher_foreground", "ic_launcher_monochrome",
  )

  private val PACK_MASK_KEYWORDS = setOf(
    "iconback", "iconupon", "iconmask", "icon_back", "icon_upon", "icon_mask", "shader",
  )

  suspend fun importPackFromUri(context: Context, uri: Uri): Result<ImportedPackResult> = withContext(Dispatchers.IO) {
    val tempFile = File(context.cacheDir, "ext_pack_${UUID.randomUUID()}.apk")
    try {
      runCatching {
        context.contentResolver.openInputStream(uri)?.use { input ->
          tempFile.outputStream().use { out -> input.copyTo(out) }
        } ?: error("无法读取所选图标包文件")

        val displayName = queryDisplayName(context, uri) ?: "imported_pack_${System.currentTimeMillis()}"
        val fileBaseName = displayName.substringBeforeLast('.').ifBlank { "外部导入图标包" }
        val packId = "pack_ext_${UUID.randomUUID().toString().take(8)}"
        val vaultDir = File(context.filesDir, "managed_packs/$packId").apply { mkdirs() }

        var detectedPkg: String? = null
        var detectedLabel: String? = null

        // Try Android PackageManager archive parser first to resolve @string app_name from resources.arsc
        runCatching {
          val pm = context.packageManager
          val archiveInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageArchiveInfo(tempFile.absolutePath, PackageManager.PackageInfoFlags.of(0L))
          } else {
            @Suppress("DEPRECATION")
            pm.getPackageArchiveInfo(tempFile.absolutePath, 0)
          }
          if (archiveInfo != null) {
            detectedPkg = archiveInfo.packageName
            archiveInfo.applicationInfo?.let { ai ->
              ai.sourceDir = tempFile.absolutePath
              ai.publicSourceDir = tempFile.absolutePath
              val label = runCatching { ai.loadLabel(pm)?.toString()?.trim() }.getOrNull()
              if (!label.isNullOrBlank() && label != archiveInfo.packageName) {
                detectedLabel = label
              }
            }
          }
        }

        val appFilterMappings = LinkedHashMap<String, MutableList<String>>() // drawableName -> targetPackages
        val drawableXmlNames = LinkedHashSet<String>()
        val bestRasterCandidate = HashMap<String, Pair<Int, ZipEntry>>() // drawableName -> (priority, ZipEntry)
        val bestVectorCandidate = HashMap<String, Pair<Int, ZipEntry>>() // drawableName -> (priority, ZipEntry)

        ZipFile(tempFile).use { zip ->
          val enumEntries = zip.entries()
          while (enumEntries.hasMoreElements()) {
            val ze = enumEntries.nextElement()
            if (ze.isDirectory) continue
            val entryPath = ze.name
            val lower = entryPath.lowercase(Locale.ROOT)

            when {
              lower == "androidmanifest.xml" -> {
                val bytes = zip.getInputStream(ze).use { it.readBytes() }
                val (mPkg, mLabel) = BinaryXmlDecoder.parseManifestInfo(bytes)
                if (detectedPkg.isNullOrBlank() && !mPkg.isNullOrBlank()) detectedPkg = mPkg
                if (detectedLabel.isNullOrBlank() && !mLabel.isNullOrBlank()) detectedLabel = mLabel
              }
              isAppFilterPath(lower) -> {
                val bytes = zip.getInputStream(ze).use { it.readBytes() }
                val pairs = BinaryXmlDecoder.parseAppFilter(bytes)
                for ((component, drawable) in pairs) {
                  val targetPkg = extractTargetPackage(component)
                  if (targetPkg.isNotEmpty()) {
                    val cleanDrawable = stripDrawableRef(drawable)
                    val key = cleanDrawable.lowercase(Locale.ROOT)
                    if (key.isNotEmpty()) {
                      appFilterMappings.getOrPut(key) { mutableListOf() }.let { list ->
                        if (!list.contains(targetPkg)) list.add(targetPkg)
                      }
                    }
                  }
                }
              }
              isDrawableXmlPath(lower) -> {
                val bytes = zip.getInputStream(ze).use { it.readBytes() }
                for (d in BinaryXmlDecoder.parseDrawableNames(bytes)) {
                  val key = stripDrawableRef(d).lowercase(Locale.ROOT)
                  if (key.isNotEmpty()) drawableXmlNames += key
                }
              }
              isDrawableRasterAsset(lower) -> {
                val baseName = File(entryPath).nameWithoutExtension
                val key = baseName.lowercase(Locale.ROOT)
                if (key.isNotBlank()) {
                  val prio = densityPriority(lower)
                  val prev = bestRasterCandidate[key]
                  if (prev == null || prio > prev.first) {
                    bestRasterCandidate[key] = prio to ze
                  }
                }
              }
              isDrawableVectorXml(lower) -> {
                val baseName = File(entryPath).nameWithoutExtension
                val key = baseName.lowercase(Locale.ROOT)
                if (key.isNotBlank()) {
                  val prio = densityPriority(lower)
                  val prev = bestVectorCandidate[key]
                  if (prev == null || prio > prev.first) {
                    bestVectorCandidate[key] = prio to ze
                  }
                }
              }
            }
          }

          val finalName = detectedLabel?.ifBlank { null } ?: fileBaseName
          val finalPkg = detectedPkg?.ifBlank { null }
            ?: "com.crafticon.ext.${finalName.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9]"), "").ifEmpty { "pack" }}".take(42)

          val referencedSet = HashSet<String>().apply {
            addAll(appFilterMappings.keys)
            addAll(drawableXmlNames)
          }

          val allCandidateNames = LinkedHashSet<String>().apply {
            addAll(appFilterMappings.keys)
            addAll(drawableXmlNames)
            addAll(bestRasterCandidate.keys)
            addAll(bestVectorCandidate.keys)
          }

          val entries = mutableListOf<ImportedIconEntry>()
          for (drawableName in allCandidateNames) {
            val isExplicitlyReferenced = referencedSet.contains(drawableName)
            if (!isExplicitlyReferenced && isLikelySystemOrHelperDrawable(drawableName)) {
              continue
            }

            val rasterZe = bestRasterCandidate[drawableName]?.second
            val vectorZe = bestVectorCandidate[drawableName]?.second
            var normalizedPng: ByteArray? = null

            if (rasterZe != null) {
              val rawBytes = zip.getInputStream(rasterZe).use { it.readBytes() }
              normalizedPng = normalizeRasterToPng(rawBytes)
            } else if (vectorZe != null) {
              val rawBytes = zip.getInputStream(vectorZe).use { it.readBytes() }
              val parsed = if (BinaryXmlDecoder.isBinaryXml(rawBytes)) {
                BinaryXmlDecoder.decodeVectorGraphic(rawBytes)
              } else {
                val text = String(rawBytes, StandardCharsets.UTF_8)
                VectorParser.parse(text).getOrNull()
              }
              if (parsed != null) {
                val bmp = CraftRenderEngine.renderIcon(
                  sizePx = 256,
                  recipe = CraftStyleRecipe(
                    baseShape = BaseShape.FRAMELESS,
                    foregroundScale = 0.88f,
                    foregroundShadow = 0f,
                    outerShadowStrength = 0f,
                  ),
                  foregroundVector = parsed,
                  bakeOuterShadow = false,
                )
                normalizedPng = ByteArrayOutputStream().use { out ->
                  bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
                  bmp.recycle()
                  out.toByteArray()
                }
              }
            }

            if (normalizedPng == null || normalizedPng.isEmpty()) continue

            val safeFile = sanitizeFileStem(drawableName)
            val imgFile = File(vaultDir, "$safeFile.png")
            imgFile.writeBytes(normalizedPng)
            val sha = sha256Bytes(normalizedPng)

            val targetPkgs = appFilterMappings[drawableName] ?: emptyList()
            val display = drawableName.replace('_', ' ').replaceFirstChar { it.uppercase() }
            entries += ImportedIconEntry(
              entryId = "${packId}_$safeFile",
              drawableName = drawableName,
              safeFileName = "$safeFile.png",
              title = display,
              category = finalName,
              mappedPackages = targetPkgs,
              pngBytes = normalizedPng,
              sha256 = sha,
            )
          }

          require(entries.isNotEmpty()) { "未能从所选文件解包出有效的图标资源" }

          ImportedPackResult(
            packId = packId,
            name = finalName,
            packageName = finalPkg,
            iconCount = entries.size,
            entries = entries,
          )
        }
      }
    } finally {
      runCatching { tempFile.delete() }
    }
  }

  suspend fun importPacksFromFolderUri(context: Context, treeUri: Uri): Result<List<ImportedPackResult>> = withContext(Dispatchers.IO) {
    runCatching {
      val cr = context.contentResolver
      val rootDocId = if (DocumentsContract.isDocumentUri(context, treeUri)) {
        DocumentsContract.getDocumentId(treeUri)
      } else {
        DocumentsContract.getTreeDocumentId(treeUri)
      }

      val rootDocUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, rootDocId)
      val folderName = queryDisplayName(context, treeUri)
        ?: runCatching {
          cr.query(rootDocUri, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
          }
        }.getOrNull()
        ?: "导入图标文件夹"

      val archives = mutableListOf<Pair<String, Uri>>() // (displayName, uri)
      val looseImages = mutableListOf<Pair<String, Uri>>() // (name, uri)
      var appFilterBytes: ByteArray? = null

      fun traverse(docId: String, depth: Int) {
        if (depth > 6) return
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, docId)
        val projection = arrayOf(
          DocumentsContract.Document.COLUMN_DOCUMENT_ID,
          DocumentsContract.Document.COLUMN_DISPLAY_NAME,
          DocumentsContract.Document.COLUMN_MIME_TYPE,
        )
        runCatching {
          cr.query(childrenUri, projection, null, null, null)?.use { cursor ->
            val idCol = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
            val nameCol = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            val mimeCol = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_MIME_TYPE)
            while (cursor.moveToNext()) {
              val childId = cursor.getString(idCol)
              val name = cursor.getString(nameCol) ?: ""
              val mime = cursor.getString(mimeCol) ?: ""
              val lower = name.lowercase(Locale.ROOT)

              if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                traverse(childId, depth + 1)
              } else {
                val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, childId)
                when {
                  lower.endsWith(".apk") || lower.endsWith(".zip") -> {
                    archives.add(name to docUri)
                  }
                  isAppFilterPath(lower) -> {
                    if (appFilterBytes == null) {
                      appFilterBytes = runCatching { cr.openInputStream(docUri)?.use { it.readBytes() } }.getOrNull()
                    }
                  }
                  lower.endsWith(".png") || lower.endsWith(".webp") || lower.endsWith(".jpg") ||
                    lower.endsWith(".jpeg") || lower.endsWith(".svg") || lower.endsWith(".xml") -> {
                    if (!lower.endsWith(".9.png") && !isLikelySystemOrHelperDrawable(name.substringBeforeLast('.'))) {
                      looseImages.add(name to docUri)
                    }
                  }
                }
              }
            }
          }
        }
      }

      traverse(rootDocId, 0)

      val results = mutableListOf<ImportedPackResult>()

      // 1. Process all discovered APK/ZIP archives
      for ((_, archiveUri) in archives) {
        val packResult = runCatching { importPackFromUri(context, archiveUri).getOrThrow() }.getOrNull()
        if (packResult != null) {
          results.add(packResult)
        }
      }

      // 2. If loose image files are present, package them into an imported icon pack
      if (looseImages.isNotEmpty()) {
        val packId = "pack_ext_${UUID.randomUUID().toString().take(8)}"
        val vaultDir = File(context.filesDir, "managed_packs/$packId").apply { mkdirs() }
        val finalName = folderName.trim().ifEmpty { "散装图标文件夹" }
        val finalPkg = "com.crafticon.ext.${finalName.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9]"), "").ifEmpty { "folder" }}".take(42)

        val appFilterMappings = LinkedHashMap<String, MutableList<String>>()
        if (appFilterBytes != null) {
          val pairs = BinaryXmlDecoder.parseAppFilter(appFilterBytes!!)
          for ((component, drawable) in pairs) {
            val targetPkg = extractTargetPackage(component)
            if (targetPkg.isNotEmpty()) {
              val cleanDrawable = stripDrawableRef(drawable).lowercase(Locale.ROOT)
              if (cleanDrawable.isNotEmpty()) {
                appFilterMappings.getOrPut(cleanDrawable) { mutableListOf() }.let { list ->
                  if (!list.contains(targetPkg)) list.add(targetPkg)
                }
              }
            }
          }
        }

        val entries = mutableListOf<ImportedIconEntry>()
        val seenStems = HashSet<String>()

        for ((fileName, fileUri) in looseImages) {
          val rawBytes = runCatching { cr.openInputStream(fileUri)?.use { it.readBytes() } }.getOrNull() ?: continue
          val lowerName = fileName.lowercase(Locale.ROOT)
          val stem = fileName.substringBeforeLast('.')
          val cleanStem = stripDrawableRef(stem)
          val stemLower = cleanStem.lowercase(Locale.ROOT)

          var normalizedPng: ByteArray? = null
          if (lowerName.endsWith(".svg")) {
            val text = String(rawBytes, StandardCharsets.UTF_8)
            val parsed = VectorParser.parse(text).getOrNull()
            if (parsed != null) {
              val bmp = CraftRenderEngine.renderIcon(
                sizePx = 256,
                recipe = CraftStyleRecipe(
                  baseShape = BaseShape.FRAMELESS,
                  foregroundScale = 0.88f,
                  foregroundShadow = 0f,
                  outerShadowStrength = 0f,
                ),
                foregroundVector = parsed,
                bakeOuterShadow = false,
              )
              normalizedPng = ByteArrayOutputStream().use { out ->
                bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
                bmp.recycle()
                out.toByteArray()
              }
            }
          } else if (lowerName.endsWith(".xml")) {
            val parsed = if (BinaryXmlDecoder.isBinaryXml(rawBytes)) {
              BinaryXmlDecoder.decodeVectorGraphic(rawBytes)
            } else {
              val text = String(rawBytes, StandardCharsets.UTF_8)
              VectorParser.parse(text).getOrNull()
            }
            if (parsed != null) {
              val bmp = CraftRenderEngine.renderIcon(
                sizePx = 256,
                recipe = CraftStyleRecipe(
                  baseShape = BaseShape.FRAMELESS,
                  foregroundScale = 0.88f,
                  foregroundShadow = 0f,
                  outerShadowStrength = 0f,
                ),
                foregroundVector = parsed,
                bakeOuterShadow = false,
              )
              normalizedPng = ByteArrayOutputStream().use { out ->
                bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
                bmp.recycle()
                out.toByteArray()
              }
            }
          } else {
            normalizedPng = normalizeRasterToPng(rawBytes)
          }

          if (normalizedPng == null || normalizedPng.isEmpty()) continue

          var safeFile = sanitizeFileStem(cleanStem)
          var suffix = 1
          while (!seenStems.add(safeFile)) {
            safeFile = "${sanitizeFileStem(cleanStem)}_$suffix"
            suffix++
          }

          val imgFile = File(vaultDir, "$safeFile.png")
          imgFile.writeBytes(normalizedPng)
          val sha = sha256Bytes(normalizedPng)

          val targetPkgs = appFilterMappings[stemLower]?.toList() ?: buildList {
            if (cleanStem.contains('.') && cleanStem.length >= 6 && !cleanStem.contains(' ')) {
              add(cleanStem)
            }
          }

          val display = cleanStem.replace('_', ' ').replace('.', ' ').replaceFirstChar { it.uppercase() }
          entries += ImportedIconEntry(
            entryId = "${packId}_$safeFile",
            drawableName = safeFile,
            safeFileName = "$safeFile.png",
            title = display,
            category = finalName,
            mappedPackages = targetPkgs,
            pngBytes = normalizedPng,
            sha256 = sha,
          )
        }

        if (entries.isNotEmpty()) {
          results.add(
            ImportedPackResult(
              packId = packId,
              name = finalName,
              packageName = finalPkg,
              iconCount = entries.size,
              entries = entries,
            ),
          )
        }
      }

      require(results.isNotEmpty()) { "该文件夹内未发现有效的 APK/ZIP 图标包或图标图像文件" }
      results
    }
  }

  internal fun extractTargetPackage(component: String): String {
    val trimmed = component.trim()
    val inner = if (trimmed.startsWith("ComponentInfo{")) {
      trimmed.removePrefix("ComponentInfo{").substringBefore('}')
    } else {
      trimmed
    }
    val pkg = inner.substringBefore('/').trim()
    return if (pkg.contains('.')) pkg else ""
  }

  internal fun stripDrawableRef(raw: String): String {
    val tail = raw.trim().substringAfterLast('/')
    val lower = tail.lowercase(Locale.ROOT)
    return when {
      lower.endsWith(".9.png") -> tail.dropLast(6)
      lower.endsWith(".png") || lower.endsWith(".jpg") || lower.endsWith(".xml") -> tail.dropLast(4)
      lower.endsWith(".webp") || lower.endsWith(".jpeg") -> tail.dropLast(5)
      else -> tail
    }.trim()
  }

  private fun isAppFilterPath(lowerPath: String): Boolean {
    val file = lowerPath.substringAfterLast('/')
    return file == "appfilter.xml" ||
      (file.startsWith("appfilter") && file.endsWith(".xml")) ||
      (lowerPath.contains("raw/") && file.startsWith("appfilter"))
  }

  private fun isDrawableXmlPath(lowerPath: String): Boolean {
    val file = lowerPath.substringAfterLast('/')
    return (lowerPath.contains("xml/") || lowerPath.startsWith("assets/") || !lowerPath.contains('/')) &&
      (file == "drawable.xml" || file == "icon_pack.xml")
  }

  private fun isDrawableRasterAsset(lowerPath: String): Boolean {
    val isImg = lowerPath.endsWith(".png") || lowerPath.endsWith(".webp") || lowerPath.endsWith(".jpg") || lowerPath.endsWith(".jpeg")
    if (!isImg) return false
    if (lowerPath.endsWith(".9.png")) return false
    // Skip mipmap/res/color/anim unless it's a drawable/icons folder or plain zip root
    return lowerPath.contains("drawable") || lowerPath.contains("icons/") || !lowerPath.contains("res/")
  }

  private fun isDrawableVectorXml(lowerPath: String): Boolean {
    return lowerPath.endsWith(".xml") && (lowerPath.contains("drawable") || lowerPath.contains("icons/"))
  }

  private fun densityPriority(lowerPath: String): Int = when {
    lowerPath.contains("xxxhdpi") -> 70
    lowerPath.contains("xxhdpi") -> 60
    lowerPath.contains("xhdpi") -> 50
    lowerPath.contains("nodpi") -> 45
    lowerPath.contains("anydpi") -> 42
    lowerPath.contains("hdpi") -> 30
    lowerPath.contains("mdpi") -> 20
    lowerPath.contains("ldpi") -> 10
    else -> 35
  }

  private fun isLikelySystemOrHelperDrawable(name: String): Boolean {
    val lower = name.lowercase(Locale.ROOT)
    if (PACK_MASK_KEYWORDS.contains(lower)) return true
    return SYSTEM_DRAWABLE_PREFIXES.any { lower.startsWith(it) }
  }

  private fun normalizeRasterToPng(rawBytes: ByteArray): ByteArray? {
    val bmp = BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size) ?: return null
    return try {
      val maxDim = 288
      val finalBmp = if (bmp.width > maxDim || bmp.height > maxDim) {
        val scale = maxDim.toFloat() / maxOf(bmp.width, bmp.height).toFloat()
        val w = (bmp.width * scale).toInt().coerceAtLeast(1)
        val h = (bmp.height * scale).toInt().coerceAtLeast(1)
        Bitmap.createScaledBitmap(bmp, w, h, true)
      } else {
        bmp
      }
      val out = ByteArrayOutputStream()
      finalBmp.compress(Bitmap.CompressFormat.PNG, 100, out)
      if (finalBmp !== bmp) finalBmp.recycle()
      out.toByteArray()
    } finally {
      bmp.recycle()
    }
  }

  internal fun sanitizeFileStem(name: String): String {
    return name.replace(Regex("[^A-Za-z0-9_.-]"), "_").ifBlank { "icon_${System.currentTimeMillis()}" }
  }

  private fun queryDisplayName(context: Context, uri: Uri): String? {
    return runCatching {
      context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
        if (c.moveToFirst()) c.getString(0) else null
      }
    }.getOrNull()
  }

  private fun sha256Bytes(bytes: ByteArray): String {
    return runCatching {
      val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
      digest.joinToString("") { "%02x".format(it) }
    }.getOrDefault("")
  }
}
