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
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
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
  val visualHash: String = "",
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

  private val HEX_CHARS = "0123456789abcdef".toCharArray()
  private val SANITIZE_REGEX = Regex("[^A-Za-z0-9_.-]")

  private data class ZipIconTask(
    val drawableName: String,
    val safeFile: String,
    val isVector: Boolean,
    val rawBytes: ByteArray,
  )

  private data class LooseImageTask(
    val fileName: String,
    val fileUri: Uri,
    val cleanStem: String,
    val stemLower: String,
    val safeFile: String,
  )

  suspend fun importPackFromUri(
    context: Context,
    uri: Uri,
    onProgress: ((done: Int, total: Int) -> Unit)? = null,
  ): Result<ImportedPackResult> = withContext(Dispatchers.IO) {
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

        importPackFromArchiveFile(
          archiveFile = tempFile,
          vaultDir = vaultDir,
          packId = packId,
          fileBaseName = fileBaseName,
          detectedPkgHint = detectedPkg,
          detectedLabelHint = detectedLabel,
          onProgress = onProgress,
        ).getOrThrow()
      }
    } finally {
      runCatching { tempFile.delete() }
    }
  }

  internal suspend fun importPackFromArchiveFile(
    archiveFile: File,
    vaultDir: File,
    packId: String,
    fileBaseName: String,
    detectedPkgHint: String? = null,
    detectedLabelHint: String? = null,
    onProgress: ((done: Int, total: Int) -> Unit)? = null,
  ): Result<ImportedPackResult> = withContext(Dispatchers.IO) {
    runCatching {
      vaultDir.mkdirs()
      var detectedPkg: String? = detectedPkgHint
      var detectedLabel: String? = detectedLabelHint

      val appFilterMappings = LinkedHashMap<String, MutableList<String>>() // drawableName -> targetPackages
      val drawableXmlNames = LinkedHashSet<String>()
      val bestRasterCandidate = HashMap<String, Pair<Int, ZipEntry>>() // drawableName -> (priority, ZipEntry)
      val bestVectorCandidate = HashMap<String, Pair<Int, ZipEntry>>() // drawableName -> (priority, ZipEntry)

      ZipFile(archiveFile).use { zip ->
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

          val candidateTasks = mutableListOf<Triple<String, String, Pair<Boolean, ZipEntry>>>()
          val seenStems = HashSet<String>(allCandidateNames.size)
          for (drawableName in allCandidateNames) {
            val isExplicitlyReferenced = referencedSet.contains(drawableName)
            if (!isExplicitlyReferenced && isLikelySystemOrHelperDrawable(drawableName)) {
              continue
            }
            val rasterZe = bestRasterCandidate[drawableName]?.second
            val vectorZe = bestVectorCandidate[drawableName]?.second
            val targetEntry = when {
              rasterZe != null -> false to rasterZe
              vectorZe != null -> true to vectorZe
              else -> null
            } ?: continue

            var safeFile = sanitizeFileStem(drawableName)
            var suffix = 1
            while (!seenStems.add(safeFile)) {
              safeFile = "${sanitizeFileStem(drawableName)}_$suffix"
              suffix++
            }
            candidateTasks += Triple(drawableName, safeFile, targetEntry)
          }

          val totalTasks = candidateTasks.size
          require(totalTasks > 0) { "未能从所选文件解包出有效的图标资源" }
          onProgress?.invoke(0, totalTasks)

          val workerCount = Runtime.getRuntime().availableProcessors().coerceIn(4, 8)
          val processedCount = AtomicInteger(0)
          val workerResults = Array(workerCount) { ArrayList<ImportedIconEntry>(totalTasks / workerCount + 16) }

          coroutineScope {
            val channel = Channel<ZipIconTask>(capacity = 128)
            val producer = launch(Dispatchers.IO) {
              try {
                for ((drawableName, safeFile, entryPair) in candidateTasks) {
                  val (isVector, ze) = entryPair
                  val rawBytes = runCatching { zip.getInputStream(ze).use { it.readBytes() } }.getOrNull()
                  if (rawBytes != null && rawBytes.isNotEmpty()) {
                    channel.send(ZipIconTask(drawableName, safeFile, isVector, rawBytes))
                  } else {
                    val done = processedCount.incrementAndGet()
                    if (done == totalTasks || done % 40 == 0) {
                      onProgress?.invoke(done, totalTasks)
                    }
                  }
                }
              } finally {
                channel.close()
              }
            }

            val consumers = List(workerCount) { workerIdx ->
              launch(Dispatchers.Default) {
                val localList = workerResults[workerIdx]
                for (task in channel) {
                  val normalizedPng = if (!task.isVector) {
                    normalizeRasterToPng(task.rawBytes)
                  } else {
                    renderVectorBytesToPng(task.rawBytes, isSvg = false)
                  }

                  if (normalizedPng != null && normalizedPng.isNotEmpty()) {
                    val imgFile = File(vaultDir, "${task.safeFile}.png")
                    imgFile.writeBytes(normalizedPng)
                    val sha = sha256Bytes(normalizedPng)
                    val visualHash = com.example.domain.engine.IconDeduplicationEngine.computeVisualHashMetadata(imgFile)
                    val targetPkgs = appFilterMappings[task.drawableName] ?: emptyList()
                    val display = task.drawableName.replace('_', ' ').replaceFirstChar { it.uppercase() }
                    localList += ImportedIconEntry(
                      entryId = "${packId}_${task.safeFile}",
                      drawableName = task.drawableName,
                      safeFileName = "${task.safeFile}.png",
                      title = display,
                      category = finalName,
                      mappedPackages = targetPkgs,
                      pngBytes = null,
                      sha256 = sha,
                      visualHash = visualHash,
                    )
                  }

                  val done = processedCount.incrementAndGet()
                  if (done == totalTasks || done % 40 == 0) {
                    onProgress?.invoke(done, totalTasks)
                  }
                }
              }
            }

            producer.join()
            consumers.joinAll()
          }

          val entries = ArrayList<ImportedIconEntry>(totalTasks)
          for (list in workerResults) {
            entries.addAll(list)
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
  }

  suspend fun importPacksFromFolderUri(
    context: Context,
    treeUri: Uri,
    onProgress: ((done: Int, total: Int) -> Unit)? = null,
  ): Result<List<ImportedPackResult>> = withContext(Dispatchers.IO) {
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

      val workerCount = Runtime.getRuntime().availableProcessors().coerceIn(4, 8)
      val results = mutableListOf<ImportedPackResult>()
      var completedArchivesCount = 0

      // 1. Process all discovered APK/ZIP archives concurrently with aggregated thread-safe progress
      if (archives.isNotEmpty()) {
        val archiveSem = Semaphore(minOf(3, workerCount))
        val archiveProgressMap = ConcurrentHashMap<Int, Pair<Int, Int>>()
        val archiveResults = coroutineScope {
          archives.mapIndexed { idx, (_, archiveUri) ->
            async(Dispatchers.IO) {
              archiveSem.withPermit {
                runCatching {
                  importPackFromUri(context, archiveUri) { done, total ->
                    archiveProgressMap[idx] = done to total
                    var sumDone = 0
                    var sumTotal = 0
                    for ((d, t) in archiveProgressMap.values) {
                      sumDone += d
                      sumTotal += t
                    }
                    onProgress?.invoke(sumDone, sumTotal.coerceAtLeast(1))
                  }.getOrThrow()
                }.getOrNull()
              }
            }
          }.awaitAll()
        }
        val validArchives = archiveResults.filterNotNull()
        results.addAll(validArchives)
        completedArchivesCount = validArchives.sumOf { it.iconCount }
      }

      // 2. If loose image files are present, package them into an imported icon pack in parallel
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

        val seenStems = HashSet<String>(looseImages.size)
        val looseTasks = looseImages.map { (fileName, fileUri) ->
          val stem = fileName.substringBeforeLast('.')
          val cleanStem = stripDrawableRef(stem)
          val stemLower = cleanStem.lowercase(Locale.ROOT)
          var safeFile = sanitizeFileStem(cleanStem)
          var suffix = 1
          while (!seenStems.add(safeFile)) {
            safeFile = "${sanitizeFileStem(cleanStem)}_$suffix"
            suffix++
          }
          LooseImageTask(fileName, fileUri, cleanStem, stemLower, safeFile)
        }

        val totalLoose = looseTasks.size
        val grandTotal = completedArchivesCount + totalLoose
        onProgress?.invoke(completedArchivesCount, grandTotal)
        val processedCount = AtomicInteger(0)
        val looseSem = Semaphore(workerCount)

        val entries = coroutineScope {
          looseTasks.map { task ->
            async(Dispatchers.IO) {
              looseSem.withPermit {
                val rawBytes = runCatching { cr.openInputStream(task.fileUri)?.use { it.readBytes() } }.getOrNull()
                if (rawBytes == null || rawBytes.isEmpty()) {
                  val done = processedCount.incrementAndGet()
                  if (done == totalLoose || done % 40 == 0) {
                    onProgress?.invoke(completedArchivesCount + done, grandTotal)
                  }
                  return@withPermit null
                }

                val lowerName = task.fileName.lowercase(Locale.ROOT)
                val normalizedPng = when {
                  lowerName.endsWith(".svg") -> renderVectorBytesToPng(rawBytes, isSvg = true)
                  lowerName.endsWith(".xml") -> renderVectorBytesToPng(rawBytes, isSvg = false)
                  else -> normalizeRasterToPng(rawBytes)
                }

                val done = processedCount.incrementAndGet()
                if (done == totalLoose || done % 40 == 0) {
                  onProgress?.invoke(completedArchivesCount + done, grandTotal)
                }

                if (normalizedPng == null || normalizedPng.isEmpty()) return@withPermit null

                val imgFile = File(vaultDir, "${task.safeFile}.png")
                imgFile.writeBytes(normalizedPng)
                val sha = sha256Bytes(normalizedPng)
                val visualHash = com.example.domain.engine.IconDeduplicationEngine.computeVisualHashMetadata(imgFile)

                val targetPkgs = appFilterMappings[task.stemLower]?.toList() ?: buildList {
                  if (task.cleanStem.contains('.') && task.cleanStem.length >= 6 && !task.cleanStem.contains(' ')) {
                    add(task.cleanStem)
                  }
                }

                val display = task.cleanStem.replace('_', ' ').replace('.', ' ').replaceFirstChar { it.uppercase() }
                ImportedIconEntry(
                  entryId = "${packId}_${task.safeFile}",
                  drawableName = task.safeFile,
                  safeFileName = "${task.safeFile}.png",
                  title = display,
                  category = finalName,
                  mappedPackages = targetPkgs,
                  pngBytes = null,
                  sha256 = sha,
                  visualHash = visualHash,
                )
              }
            }
          }.awaitAll().filterNotNull()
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

  private fun renderVectorBytesToPng(rawBytes: ByteArray, isSvg: Boolean): ByteArray? {
    val parsed = if (!isSvg && BinaryXmlDecoder.isBinaryXml(rawBytes)) {
      BinaryXmlDecoder.decodeVectorGraphic(rawBytes)
    } else {
      val text = String(rawBytes, StandardCharsets.UTF_8)
      VectorParser.parse(text).getOrNull()
    } ?: return null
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
    return ByteArrayOutputStream().use { out ->
      bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
      bmp.recycle()
      out.toByteArray()
    }
  }

  private fun readPngIhdrDimensions(bytes: ByteArray): Pair<Int, Int>? {
    if (bytes.size < 33) return null
    val isPng = bytes[0] == 0x89.toByte() &&
      bytes[1] == 0x50.toByte() &&
      bytes[2] == 0x4E.toByte() &&
      bytes[3] == 0x47.toByte() &&
      bytes[4] == 0x0D.toByte() &&
      bytes[5] == 0x0A.toByte() &&
      bytes[6] == 0x1A.toByte() &&
      bytes[7] == 0x0A.toByte()
    if (!isPng) return null

    // IHDR chunk must be the first chunk right after the 8-byte signature (4-byte length + "IHDR")
    val isIhdr = bytes[12] == 'I'.code.toByte() &&
      bytes[13] == 'H'.code.toByte() &&
      bytes[14] == 'D'.code.toByte() &&
      bytes[15] == 'R'.code.toByte()
    if (!isIhdr) return null

    val width = ((bytes[16].toInt() and 0xFF) shl 24) or
      ((bytes[17].toInt() and 0xFF) shl 16) or
      ((bytes[18].toInt() and 0xFF) shl 8) or
      (bytes[19].toInt() and 0xFF)
    val height = ((bytes[20].toInt() and 0xFF) shl 24) or
      ((bytes[21].toInt() and 0xFF) shl 16) or
      ((bytes[22].toInt() and 0xFF) shl 8) or
      (bytes[23].toInt() and 0xFF)
    if (width <= 0 || height <= 0) return null
    return width to height
  }

  private fun normalizeRasterToPng(rawBytes: ByteArray): ByteArray? {
    val maxDim = 288

    // Pure-Kotlin PNG IHDR fast-path: skips BitmapFactory JNI completely for valid <=288px PNGs
    val ihdrDims = readPngIhdrDimensions(rawBytes)
    if (ihdrDims != null && ihdrDims.first <= maxDim && ihdrDims.second <= maxDim) {
      return rawBytes
    }

    val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, boundsOpts)
    val srcW = boundsOpts.outWidth
    val srcH = boundsOpts.outHeight
    if (srcW <= 0 || srcH <= 0) return null

    var sampleSize = 1
    var halfW = srcW
    var halfH = srcH
    while (halfW / 2 >= maxDim && halfH / 2 >= maxDim) {
      halfW /= 2
      halfH /= 2
      sampleSize *= 2
    }

    val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
    val bmp = BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, decodeOpts) ?: return null
    return try {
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
    return SANITIZE_REGEX.replace(name, "_").ifBlank { "icon_${System.currentTimeMillis()}" }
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
