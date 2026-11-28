package com.example.data.repository

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.example.data.cache.IconThumbnailCache
import com.example.data.local.db.AppDatabase
import com.example.data.local.db.AppMappingEntity
import com.example.data.local.db.BuildSnapshotEntity
import com.example.data.local.db.ManagedPackEntity
import com.example.data.local.db.ManagedPackIconEntity
import com.example.data.local.db.ProjectEntity
import com.example.data.local.db.VectorAssetEntity
import com.example.data.local.prefs.SettingsDataStore
import com.example.data.local.prefs.StudioPreferences
import com.example.data.source.ExternalPackImporter
import com.example.data.source.ImportedPackResult
import com.example.data.source.InstalledLauncherApp
import com.example.data.source.PackAppFilterEntry
import com.example.data.source.PackageScannerRepository
import com.example.domain.engine.BuiltinCraftGlyphs
import com.example.domain.engine.CraftRenderEngine
import com.example.domain.engine.CustomAssetMakerEngine
import com.example.domain.engine.PinyinSearchUtil
import com.example.domain.engine.VectorParser
import com.example.domain.engine.apk.ApkPackagerEngine
import com.example.domain.model.AdaptationStatus
import com.example.domain.model.ApkBuildProgress
import com.example.domain.model.ApkBuildStage
import com.example.domain.model.AppAdaptationEntry
import com.example.domain.model.BuiltInCraftPresets
import com.example.domain.model.CatalogIconItem
import com.example.domain.model.CraftStyleRecipe
import com.example.domain.model.IconLayerOverride
import com.example.domain.model.IconPackProject
import com.example.domain.model.IconSourceType
import com.example.domain.model.IconStyleCandidate
import com.example.domain.model.InstalledIconPackInfo
import com.example.domain.model.ManagedIconPackSummary
import com.example.domain.model.PackBuildSnapshot
import com.example.domain.model.ParsedVectorGraphic
import com.example.domain.model.VectorPathElement
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.charset.StandardCharsets
import java.security.KeyFactory
import java.security.KeyPair
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec
import java.util.Locale
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class CraftIconRepository(
  private val context: Context,
  private val db: AppDatabase,
  private val settings: SettingsDataStore,
  private val scanner: PackageScannerRepository,
  val thumbnailCache: IconThumbnailCache,
) {

  private val dao = db.craftDao()
  private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

  val preferencesFlow: Flow<StudioPreferences> = settings.preferencesFlow

  val activeProjectFlow: Flow<IconPackProject> = combine(
    dao.observeProjects(),
    settings.preferencesFlow,
  ) { projects, prefs ->
    val entity = projects.firstOrNull { it.id == prefs.activeProjectId }
      ?: projects.firstOrNull()
    if (entity != null) {
      entity.toDomain()
    } else {
      IconPackProject()
    }
  }.flowOn(Dispatchers.IO)

  val allProjectsFlow: Flow<List<IconPackProject>> = dao.observeProjects().map { list ->
    if (list.isEmpty()) listOf(IconPackProject()) else list.map { it.toDomain() }
  }.flowOn(Dispatchers.IO)

  val appAdaptationsFlow: Flow<List<AppAdaptationEntry>> = combine(
    dao.observeAppMappings(),
    activeProjectFlow,
  ) { mappings, project ->
    mappings.map { it.toDomain(project.globalRecipe) }
  }.flowOn(Dispatchers.Default)

  val customVectorAssetsFlow: Flow<List<CatalogIconItem>> = dao.observeVectorAssets().map { list ->
    list.map { entity ->
      val parsed = runCatching { json.decodeFromString<ParsedVectorGraphic>(entity.parsedVectorJson) }.getOrNull()
      CatalogIconItem(
        id = entity.id,
        name = entity.name,
        category = entity.category,
        pinyinKey = entity.pinyinKey,
        sourceType = IconSourceType.VECTOR_CUSTOM,
        sourceRef = entity.id,
        vectorGraphic = parsed,
        sha256 = entity.sha256,
      )
    }
  }.flowOn(Dispatchers.IO)

  val buildSnapshotFlow: Flow<PackBuildSnapshot> = dao.observeLatestBuildSnapshot().map { entity ->
    if (entity == null) {
      PackBuildSnapshot()
    } else {
      val map = runCatching { json.decodeFromString<Map<String, String>>(entity.builtSignaturesJson) }
        .getOrDefault(emptyMap())
      PackBuildSnapshot(
        buildVersion = entity.buildVersion,
        lastBuiltAtMillis = entity.lastBuiltAtMillis,
        exportedApkFileName = entity.exportedApkFileName,
        builtPackageSignatures = map,
      )
    }
  }.flowOn(Dispatchers.IO)

  suspend fun ensureInitialized() = withContext(Dispatchers.IO) {
    if (dao.getProjectById("default_craft_pack") == null) {
      val initial = IconPackProject()
      dao.upsertProject(initial.toEntity())
    }
    if (dao.getAllAppMappingsSnapshot().isEmpty()) {
      syncAndAutoAdaptApps(forceResetAuto = false)
    }
  }

  suspend fun syncAndAutoAdaptApps(
    forceResetAuto: Boolean = false,
    preferredPackPackage: String? = null,
  ): Int = withContext(Dispatchers.IO) {
    val project = activeProjectFlow.first()
    val targetPack = preferredPackPackage ?: project.preferredPackSource
    val installedApps = scanner.scanInstalledLauncherApps()
    val installedPacks = scanner.scanInstalledIconPacks()

    // Collect appfilter mappings across installed icon packs
    val packMatchesByPackage = HashMap<String, MutableList<PackAppFilterEntry>>()
    for (pack in installedPacks) {
      val entries = scanner.loadAppFilterMappings(pack.packageName, pack.label)
      for (entry in entries) {
        packMatchesByPackage.getOrPut(entry.targetPackage) { mutableListOf() }.add(entry)
      }
    }

    val existingMap = dao.getAllAppMappingsSnapshot().associateBy { it.packageName }
    val upserts = ArrayList<AppMappingEntity>(installedApps.size)
    val now = System.currentTimeMillis()

    for (app in installedApps) {
      val existing = existingMap[app.packageName]
      val existingStatus = existing?.statusName?.let {
        runCatching { AdaptationStatus.valueOf(it) }.getOrNull()
      }
      val existingCandidates = existing?.candidatesJson?.let {
        runCatching { json.decodeFromString<List<IconStyleCandidate>>(it) }.getOrNull()
      }.orEmpty()

      // Keep custom-overridden apps untouched unless explicitly reset
      if (!forceResetAuto && existing != null && existingStatus == AdaptationStatus.CUSTOM_OVERRIDDEN) {
        upserts += existing
        continue
      }

      val candidates = buildCandidatesForApp(
        app = app,
        packEntries = packMatchesByPackage[app.packageName].orEmpty(),
        existingCustomCandidates = existingCandidates.filter {
          it.sourceType == IconSourceType.VECTOR_CUSTOM || it.override != null
        },
      )

      val preferredCandidate = if (!targetPack.isNullOrBlank()) {
        candidates.firstOrNull { it.packPackageName == targetPack }
      } else {
        null
      }

      val selectedId = when {
        forceResetAuto -> preferredCandidate?.candidateId ?: candidates.first().candidateId
        existing != null && candidates.any { it.candidateId == existing.selectedCandidateId } -> existing.selectedCandidateId
        preferredCandidate != null -> preferredCandidate.candidateId
        else -> candidates.first().candidateId
      }

      upserts += AppMappingEntity(
        packageName = app.packageName,
        activityName = app.activityName,
        appLabel = app.label,
        pinyinKey = app.pinyinKey,
        statusName = AdaptationStatus.AUTO_ADAPTED.name,
        selectedCandidateId = selectedId,
        candidatesJson = json.encodeToString(candidates),
        updatedAtMillis = now,
      )
    }

    dao.upsertAppMappings(upserts)
    if (installedApps.isNotEmpty()) {
      dao.pruneRemovedApps(installedApps.map { it.packageName })
    }
    thumbnailCache.clearMemoryOnly()
    upserts.size
  }

  private fun buildCandidatesForApp(
    app: InstalledLauncherApp,
    packEntries: List<PackAppFilterEntry>,
    existingCustomCandidates: List<IconStyleCandidate>,
  ): List<IconStyleCandidate> {
    val list = mutableListOf<IconStyleCandidate>()
    // 1. Default global craft adaptation of the app's own icon
    list += IconStyleCandidate(
      candidateId = "auto_${app.packageName}",
      title = app.label,
      sourceType = IconSourceType.AUTO_CRAFT,
      sourceRef = app.packageName,
      sourceLabel = "拟物自动规则",
    )

    // 2. Matched entries from installed third-party icon packs
    packEntries.distinctBy { "${it.packPackageName}:${it.drawableName}" }.forEachIndexed { idx, entry ->
      list += IconStyleCandidate(
        candidateId = "pack_${entry.packPackageName}_${entry.drawableName}_$idx",
        title = app.label,
        sourceType = IconSourceType.INSTALLED_PACK,
        sourceRef = "${entry.packPackageName}/${entry.drawableName}",
        sourceLabel = entry.packLabel,
        packPackageName = entry.packPackageName,
        drawableName = entry.drawableName,
      )
    }

    // 3. Heuristic built-in craftsman glyph candidate for common app archetypes
    suggestBuiltinGlyph(app)?.let { glyph ->
      list += IconStyleCandidate(
        candidateId = "builtin_${glyph.id}_${app.packageName}",
        title = "${app.label} · ${glyph.name}",
        sourceType = IconSourceType.BUILTIN_GLYPH,
        sourceRef = glyph.id,
        sourceLabel = "匠心图库",
        vectorAssetId = glyph.id,
      )
    }

    // 4. Preserve user-uploaded or workbench-edited candidates
    for (custom in existingCustomCandidates) {
      if (list.none { it.candidateId == custom.candidateId }) {
        list += custom
      }
    }
    return list
  }

  private fun suggestBuiltinGlyph(app: InstalledLauncherApp): CatalogIconItem? {
    val key = "${app.appLabelLower()} ${app.packageName.lowercase(Locale.ROOT)}"
    val id = when {
      key.contains("camera") || key.contains("相机") -> "builtin_camera"
      key.contains("music") || key.contains("音乐") || key.contains("spotify") -> "builtin_music"
      key.contains("mail") || key.contains("邮件") || key.contains("gmail") -> "builtin_mail"
      key.contains("clock") || key.contains("时钟") || key.contains("alarm") -> "builtin_clock"
      key.contains("calendar") || key.contains("日历") -> "builtin_calendar"
      key.contains("dialer") || key.contains("phone") || key.contains("电话") -> "builtin_phone"
      key.contains("settings") || key.contains("设置") -> "builtin_settings"
      key.contains("browser") || key.contains("chrome") || key.contains("浏览器") -> "builtin_globe"
      key.contains("files") || key.contains("文件") || key.contains("manager") -> "builtin_folder"
      key.contains("term") || key.contains("shell") || key.contains("code") -> "builtin_terminal"
      key.contains("map") || key.contains("compass") || key.contains("地图") -> "builtin_compass"
      else -> null
    }
    return id?.let { BuiltinCraftGlyphs.findById(it) }
  }

  private fun InstalledLauncherApp.appLabelLower() = label.lowercase(Locale.ROOT)

  suspend fun selectCandidateForApp(packageName: String, candidateId: String) = withContext(Dispatchers.IO) {
    val entity = dao.getAppMapping(packageName) ?: return@withContext
    val candidates = runCatching {
      json.decodeFromString<List<IconStyleCandidate>>(entity.candidatesJson)
    }.getOrDefault(emptyList())
    val chosen = candidates.firstOrNull { it.candidateId == candidateId } ?: return@withContext
    val nextStatus = if (chosen.sourceType == IconSourceType.AUTO_CRAFT && chosen.override == null) {
      AdaptationStatus.AUTO_ADAPTED
    } else {
      AdaptationStatus.CUSTOM_OVERRIDDEN
    }
    dao.upsertAppMapping(
      entity.copy(
        selectedCandidateId = candidateId,
        statusName = nextStatus.name,
        updatedAtMillis = System.currentTimeMillis(),
      ),
    )
    thumbnailCache.clearMemoryOnly()
  }

  suspend fun saveAppWorkbenchOverride(
    packageName: String,
    sourceType: IconSourceType,
    sourceRef: String,
    sourceLabel: String,
    packPackageName: String?,
    drawableName: String?,
    vectorAssetId: String?,
    override: IconLayerOverride,
  ) = withContext(Dispatchers.IO) {
    val entity = dao.getAppMapping(packageName) ?: return@withContext
    val existing = runCatching {
      json.decodeFromString<List<IconStyleCandidate>>(entity.candidatesJson)
    }.getOrDefault(emptyList()).toMutableList()

    val customId = "custom_${packageName}_${System.currentTimeMillis().toString(36)}"
    val newCandidate = IconStyleCandidate(
      candidateId = customId,
      title = "${entity.appLabel} · 精修款",
      sourceType = sourceType,
      sourceRef = sourceRef,
      sourceLabel = sourceLabel,
      packPackageName = packPackageName,
      drawableName = drawableName,
      vectorAssetId = vectorAssetId,
      override = override,
    )
    // Replace previous workbench-edited slot with same id prefix or prepend
    existing.removeAll { it.candidateId.startsWith("custom_${packageName}_") && it.sourceType == sourceType }
    existing.add(1.coerceAtMost(existing.size), newCandidate)

    dao.upsertAppMapping(
      entity.copy(
        statusName = AdaptationStatus.CUSTOM_OVERRIDDEN.name,
        selectedCandidateId = customId,
        candidatesJson = json.encodeToString(existing),
        updatedAtMillis = System.currentTimeMillis(),
      ),
    )
    thumbnailCache.clearMemoryOnly()
  }

  suspend fun resetAppToAutoRule(packageName: String) = withContext(Dispatchers.IO) {
    val entity = dao.getAppMapping(packageName) ?: return@withContext
    val autoId = "auto_$packageName"
    dao.upsertAppMapping(
      entity.copy(
        statusName = AdaptationStatus.AUTO_ADAPTED.name,
        selectedCandidateId = autoId,
        updatedAtMillis = System.currentTimeMillis(),
      ),
    )
    thumbnailCache.clearMemoryOnly()
  }

  suspend fun updateGlobalRecipe(recipe: CraftStyleRecipe) = withContext(Dispatchers.IO) {
    val current = activeProjectFlow.first()
    val updated = current.copy(
      globalRecipe = recipe,
      updatedAtMillis = System.currentTimeMillis(),
    )
    dao.upsertProject(updated.toEntity())
    thumbnailCache.clearMemoryOnly()
  }

  suspend fun updateProjectMetadata(
    name: String,
    outputPackageName: String,
    versionName: String,
    preferredPackSource: String?,
  ) = withContext(Dispatchers.IO) {
    val current = activeProjectFlow.first()
    val sanitizedPkg = sanitizeAndroidPackageName(outputPackageName)
    val updated = current.copy(
      name = name.trim().ifEmpty { "匠心专属图标包" },
      outputPackageName = sanitizedPkg,
      versionName = versionName.trim().ifEmpty { "1.0" },
      preferredPackSource = preferredPackSource?.ifBlank { null },
      updatedAtMillis = System.currentTimeMillis(),
    )
    dao.upsertProject(updated.toEntity())
  }

  suspend fun createProject(name: String, preset: CraftStyleRecipe) = withContext(Dispatchers.IO) {
    val id = "proj_${UUID.randomUUID().toString().take(8)}"
    val slug = name.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9]"), "").ifEmpty { "custom" }.take(12)
    val project = IconPackProject(
      id = id,
      name = name.trim().ifEmpty { "新拟物图标包" },
      outputPackageName = "com.crafticon.pack.$slug",
      globalRecipe = preset,
    )
    dao.upsertProject(project.toEntity())
    settings.setActiveProjectId(id)
    thumbnailCache.clearMemoryOnly()
  }

  suspend fun switchActiveProject(projectId: String) = withContext(Dispatchers.IO) {
    settings.setActiveProjectId(projectId)
    thumbnailCache.clearMemoryOnly()
  }

  suspend fun setBakeShadowOnExport(enabled: Boolean) {
    settings.setBakeShadowOnExport(enabled)
  }

  suspend fun setExportIconSizePx(sizePx: Int) {
    settings.setExportIconSizePx(sizePx)
  }

  suspend fun setThemeMode(mode: String) {
    settings.setThemeMode(mode)
  }

  suspend fun importVectorFromUri(
    uri: Uri,
    bindToAppPackage: String? = null,
    category: String = "上传矢量",
  ): Result<CatalogIconItem> = withContext(Dispatchers.IO) {
    runCatching {
      val fileName = resolveDisplayName(uri) ?: "vector_${System.currentTimeMillis()}.svg"
      val rawText = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
        ?: error("无法读取所选矢量文件")
      val parsed = VectorParser.parse(rawText).getOrThrow()
      val cleanName = fileName.substringBeforeLast('.').ifBlank { "自定义矢量" }
      val assetId = "vec_${parsed.sha256.take(12)}"

      val entity = VectorAssetEntity(
        id = assetId,
        name = cleanName,
        category = category,
        pinyinKey = PinyinSearchUtil.buildSearchKey(cleanName, assetId),
        sourceTypeName = IconSourceType.VECTOR_CUSTOM.name,
        parsedVectorJson = json.encodeToString(parsed),
        sha256 = parsed.sha256,
        createdAtMillis = System.currentTimeMillis(),
      )
      dao.upsertVectorAsset(entity)

      if (!bindToAppPackage.isNullOrBlank()) {
        attachVectorToApp(bindToAppPackage, assetId, cleanName)
      }

      CatalogIconItem(
        id = assetId,
        name = cleanName,
        category = category,
        pinyinKey = entity.pinyinKey,
        sourceType = IconSourceType.VECTOR_CUSTOM,
        sourceRef = assetId,
        vectorGraphic = parsed,
        sha256 = parsed.sha256,
      )
    }
  }

  suspend fun attachVectorToApp(
    packageName: String,
    vectorAssetId: String,
    title: String,
    sourceType: IconSourceType = IconSourceType.VECTOR_CUSTOM,
  ) = withContext(Dispatchers.IO) {
    val entity = dao.getAppMapping(packageName) ?: return@withContext
    val list = runCatching {
      json.decodeFromString<List<IconStyleCandidate>>(entity.candidatesJson)
    }.getOrDefault(emptyList()).toMutableList()
    val candId = "vec_${packageName}_$vectorAssetId"
    list.removeAll { it.candidateId == candId }
    list.add(
      0,
      IconStyleCandidate(
        candidateId = candId,
        title = title,
        sourceType = sourceType,
        sourceRef = vectorAssetId,
        sourceLabel = sourceType.label,
        vectorAssetId = vectorAssetId,
      ),
    )
    dao.upsertAppMapping(
      entity.copy(
        statusName = AdaptationStatus.CUSTOM_OVERRIDDEN.name,
        selectedCandidateId = candId,
        candidatesJson = json.encodeToString(list),
        updatedAtMillis = System.currentTimeMillis(),
      ),
    )
    thumbnailCache.clearMemoryOnly()
  }

  suspend fun attachPackIconToApp(
    packageName: String,
    packPackageName: String,
    packLabel: String,
    drawableName: String,
  ) = withContext(Dispatchers.IO) {
    val entity = dao.getAppMapping(packageName) ?: return@withContext
    val list = runCatching {
      json.decodeFromString<List<IconStyleCandidate>>(entity.candidatesJson)
    }.getOrDefault(emptyList()).toMutableList()
    val candId = "pack_${packPackageName}_$drawableName"
    list.removeAll { it.candidateId == candId }
    list.add(
      0,
      IconStyleCandidate(
        candidateId = candId,
        title = "${entity.appLabel} · $drawableName",
        sourceType = IconSourceType.INSTALLED_PACK,
        sourceRef = "$packPackageName/$drawableName",
        sourceLabel = packLabel,
        packPackageName = packPackageName,
        drawableName = drawableName,
      ),
    )
    dao.upsertAppMapping(
      entity.copy(
        statusName = AdaptationStatus.CUSTOM_OVERRIDDEN.name,
        selectedCandidateId = candId,
        candidatesJson = json.encodeToString(list),
        updatedAtMillis = System.currentTimeMillis(),
      ),
    )
    thumbnailCache.clearMemoryOnly()
  }

  suspend fun deleteVectorAsset(id: String) = withContext(Dispatchers.IO) {
    dao.deleteVectorAsset(id)
    thumbnailCache.clearMemoryOnly()
  }

  suspend fun scanInstalledIconPacks(): List<InstalledIconPackInfo> = scanner.scanInstalledIconPacks()

  suspend fun loadInstalledPacksCatalog(): List<CatalogIconItem> = withContext(Dispatchers.IO) {
    val packs = scanner.scanInstalledIconPacks()
    packs.flatMap { pack ->
      scanner.loadPackCatalogIcons(pack.packageName, pack.label)
    }
  }

  suspend fun loadOriginalAppThumbnail(packageName: String, sizePx: Int = 144): ImageBitmap? {
    val key = "orig_${packageName}_$sizePx"
    return thumbnailCache.getOrProduce(key, persistToDisk = false) {
      scanner.loadAppOriginalBitmap(packageName, sizePx)
    }
  }

  suspend fun renderCandidateThumbnail(
    appPackageName: String,
    candidate: IconStyleCandidate,
    globalRecipe: CraftStyleRecipe,
    sizePx: Int = 144,
    bakeShadow: Boolean = true,
  ): ImageBitmap? {
    val effective = candidate.override?.applyTo(globalRecipe) ?: globalRecipe
    val key = "craft_${appPackageName}_${candidate.candidateId}_${effective.recipeHash()}_${sizePx}_$bakeShadow"
    return thumbnailCache.getOrProduce(key, persistToDisk = true) {
      renderCandidateBitmap(appPackageName, candidate, effective, sizePx, bakeShadow)
    }
  }

  suspend fun renderCatalogThumbnail(
    item: CatalogIconItem,
    recipe: CraftStyleRecipe,
    sizePx: Int = 144,
    applyCraftFrame: Boolean = false,
  ): ImageBitmap? {
    val key = "cat_${item.id}_${if (applyCraftFrame) recipe.recipeHash() else "raw"}_$sizePx"
    return thumbnailCache.getOrProduce(key, persistToDisk = true) {
      when (item.sourceType) {
        IconSourceType.INSTALLED_PACK -> {
          val raw = scanner.loadPackDrawableBitmap(
            item.packPackageName.orEmpty(),
            item.drawableName.orEmpty(),
            sizePx,
          ) ?: return@getOrProduce null
          if (applyCraftFrame) {
            CraftRenderEngine.renderIcon(sizePx, recipe, foregroundBitmap = raw, bakeOuterShadow = true)
          } else {
            raw
          }
        }
        IconSourceType.VECTOR_CUSTOM, IconSourceType.BUILTIN_GLYPH -> {
          val vec = item.vectorGraphic ?: BuiltinCraftGlyphs.findById(item.sourceRef)?.vectorGraphic
          if (applyCraftFrame) {
            CraftRenderEngine.renderIcon(sizePx, recipe, foregroundVector = vec, bakeOuterShadow = true)
          } else {
            val rawRecipe = CraftStyleRecipe(
              baseShape = com.example.domain.model.BaseShape.FRAMELESS,
              foregroundScale = 0.85f,
              foregroundShadow = 0.12f,
              outerShadowStrength = 0f,
            )
            CraftRenderEngine.renderIcon(sizePx, rawRecipe, foregroundVector = vec, bakeOuterShadow = false)
          }
        }
        else -> null
      }
    }
  }

  suspend fun renderCandidateBitmap(
    appPackageName: String,
    candidate: IconStyleCandidate,
    effectiveRecipe: CraftStyleRecipe,
    sizePx: Int,
    bakeShadow: Boolean,
  ): Bitmap? {
    var fgBitmap: Bitmap? = null
    var fgVector: ParsedVectorGraphic? = null

    when (candidate.sourceType) {
      IconSourceType.INSTALLED_PACK -> {
        fgBitmap = scanner.loadPackDrawableBitmap(
          candidate.packPackageName.orEmpty(),
          candidate.drawableName.orEmpty(),
          sizePx,
        )
      }
      IconSourceType.VECTOR_CUSTOM -> {
        val assetId = candidate.vectorAssetId ?: candidate.sourceRef
        val entity = dao.getVectorAsset(assetId)
        fgVector = entity?.let {
          runCatching { json.decodeFromString<ParsedVectorGraphic>(it.parsedVectorJson) }.getOrNull()
        }
      }
      IconSourceType.BUILTIN_GLYPH -> {
        val glyphId = candidate.vectorAssetId ?: candidate.sourceRef
        fgVector = BuiltinCraftGlyphs.findById(glyphId)?.vectorGraphic
      }
      IconSourceType.AUTO_CRAFT, IconSourceType.APP_ORIGINAL -> {
        fgBitmap = scanner.loadAppOriginalBitmap(appPackageName, sizePx)
      }
    }

    if (fgBitmap == null && fgVector == null) {
      fgBitmap = scanner.loadAppOriginalBitmap(appPackageName, sizePx)
    }

    val bmp = CraftRenderEngine.renderIcon(
      sizePx = sizePx,
      recipe = effectiveRecipe,
      foregroundBitmap = fgBitmap,
      foregroundVector = fgVector,
      bakeOuterShadow = bakeShadow,
    )
    fgBitmap?.recycle()
    return bmp
  }

  /**
   * Regenerates auto-adapted mappings and records a new local build snapshot version.
   */
  suspend fun regenerateAndSnapshotPack(): PackBuildSnapshot = withContext(Dispatchers.IO) {
    syncAndAutoAdaptApps(forceResetAuto = false)
    val project = activeProjectFlow.first()
    val entries = appAdaptationsFlow.first()
    val prev = buildSnapshotFlow.first()
    val nextVersion = prev.buildVersion + 1

    val sigMap = entries.associate { entry ->
      val cand = entry.selectedCandidate
      val sig = "${cand?.candidateId.orEmpty()}_${entry.effectiveRecipe.recipeHash()}"
      entry.packageName to sig
    }
    val fileName = "${sanitizeFileName(project.name)}_v$nextVersion.apk"
    val now = System.currentTimeMillis()

    dao.upsertProject(project.copy(versionCode = nextVersion, versionName = "1.$nextVersion", updatedAtMillis = now).toEntity())
    dao.upsertBuildSnapshot(
      BuildSnapshotEntity(
        id = "latest",
        buildVersion = nextVersion,
        lastBuiltAtMillis = now,
        exportedApkFileName = fileName,
        builtSignaturesJson = json.encodeToString(sigMap),
      ),
    )

    PackBuildSnapshot(
      buildVersion = nextVersion,
      lastBuiltAtMillis = now,
      exportedApkFileName = fileName,
      builtPackageSignatures = sigMap,
    )
  }

  /**
   * Builds a self-signed Android 14-compatible Icon Pack APK and writes it to
   * either a user-chosen SAF Uri or MediaStore.Downloads.
   */
  suspend fun buildAndExportApk(
    targetSafUri: Uri? = null,
    onProgress: (ApkBuildProgress) -> Unit,
  ): Result<String> = withContext(Dispatchers.IO) {
    runCatching {
      val project = activeProjectFlow.first()
      val prefs = settings.preferencesFlow.first()
      val entries = appAdaptationsFlow.first().filter { it.status != AdaptationStatus.UNADAPTED }
      require(entries.isNotEmpty()) { "暂无已适配的应用图标可导出" }

      val sizePx = prefs.exportIconSizePx.coerceIn(144, 512)
      val bakeShadow = prefs.bakeShadowOnExport
      val total = entries.size
      val apkInputs = ArrayList<ApkPackagerEngine.IconEntryInput>(total)

      entries.forEachIndexed { index, app ->
        onProgress(
          ApkBuildProgress(
            stage = ApkBuildStage.RENDERING_ICONS,
            processedCount = index,
            totalCount = total,
            currentAppName = app.appLabel,
          ),
        )
        val cand = app.selectedCandidate ?: return@forEachIndexed
        val bmp = renderCandidateBitmap(
          appPackageName = app.packageName,
          candidate = cand,
          effectiveRecipe = app.effectiveRecipe,
          sizePx = sizePx,
          bakeShadow = bakeShadow,
        ) ?: return@forEachIndexed

        val pngBytes = ByteArrayOutputStream().use { out ->
          bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
          bmp.recycle()
          out.toByteArray()
        }
        val drawableName = "ic_app_${index.toString().padStart(4, '0')}"
        apkInputs += ApkPackagerEngine.IconEntryInput(
          componentInfo = app.componentInfoKey,
          drawableName = drawableName,
          pngBytes = pngBytes,
        )
      }

      onProgress(
        ApkBuildProgress(
          stage = ApkBuildStage.ENCODING_MANIFEST,
          processedCount = total,
          totalCount = total,
          currentAppName = project.outputPackageName,
        ),
      )

      // Render launcher icon for the exported icon pack APK itself
      val launcherBmp = CraftRenderEngine.renderIcon(
        sizePx = 288,
        recipe = project.globalRecipe,
        foregroundVector = BuiltinCraftGlyphs.items.first().vectorGraphic,
        bakeOuterShadow = true,
      )
      val launcherPng = ByteArrayOutputStream().use { out ->
        launcherBmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        launcherBmp.recycle()
        out.toByteArray()
      }

      onProgress(
        ApkBuildProgress(
          stage = ApkBuildStage.SIGNING_APK,
          processedCount = total,
          totalCount = total,
          currentAppName = "RSA-2048 v1+v2",
        ),
      )

      val signingIdentity = loadOrCreateSigningIdentity()
      val apkBytes = ApkPackagerEngine.packageSignedApk(
        packageName = sanitizeAndroidPackageName(project.outputPackageName),
        appName = project.name,
        versionCode = project.versionCode.coerceAtLeast(1),
        versionName = project.versionName,
        appIconPng = launcherPng,
        entries = apkInputs,
        identity = signingIdentity,
      )

      onProgress(
        ApkBuildProgress(
          stage = ApkBuildStage.WRITING_OUTPUT,
          processedCount = total,
          totalCount = total,
        ),
      )

      val fileName = "${sanitizeFileName(project.name)}_v${project.versionCode}.apk"
      val locationLabel = writeBytesToDestination(
        bytes = apkBytes,
        fileName = fileName,
        mimeType = "application/vnd.android.package-archive",
        safUri = targetSafUri,
      )

      // Update build snapshot
      val sigMap = entries.associate { entry ->
        entry.packageName to "${entry.selectedCandidate?.candidateId.orEmpty()}_${entry.effectiveRecipe.recipeHash()}"
      }
      val now = System.currentTimeMillis()
      dao.upsertBuildSnapshot(
        BuildSnapshotEntity(
          id = "latest",
          buildVersion = project.versionCode.coerceAtLeast(1),
          lastBuiltAtMillis = now,
          exportedApkFileName = fileName,
          builtSignaturesJson = json.encodeToString(sigMap),
        ),
      )

      onProgress(
        ApkBuildProgress(
          stage = ApkBuildStage.SUCCESS,
          processedCount = total,
          totalCount = total,
          outputPathLabel = locationLabel,
        ),
      )
      locationLabel
    }
  }

  /**
   * Exports a companion Android Studio / Gradle Icon Pack project (.zip) containing
   * raw PNG drawables, appfilter.xml, drawable.xml, and manifest snippet.
   */
  suspend fun exportProjectZip(
    targetSafUri: Uri? = null,
    onProgress: (ApkBuildProgress) -> Unit,
  ): Result<String> = withContext(Dispatchers.IO) {
    runCatching {
      val project = activeProjectFlow.first()
      val prefs = settings.preferencesFlow.first()
      val entries = appAdaptationsFlow.first().filter { it.status != AdaptationStatus.UNADAPTED }
      require(entries.isNotEmpty()) { "暂无已适配的应用图标可导出" }

      val sizePx = prefs.exportIconSizePx.coerceIn(144, 512)
      val bakeShadow = prefs.bakeShadowOnExport
      val zipOutStream = ByteArrayOutputStream()
      val appFilterSb = StringBuilder("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<resources>\n")
      val drawableSb = StringBuilder("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<resources>\n  <version>1</version>\n")

      ZipOutputStream(zipOutStream).use { zos ->
        entries.forEachIndexed { index, app ->
          onProgress(
            ApkBuildProgress(
              stage = ApkBuildStage.RENDERING_ICONS,
              processedCount = index,
              totalCount = entries.size,
              currentAppName = app.appLabel,
            ),
          )
          val cand = app.selectedCandidate ?: return@forEachIndexed
          val bmp = renderCandidateBitmap(
            appPackageName = app.packageName,
            candidate = cand,
            effectiveRecipe = app.effectiveRecipe,
            sizePx = sizePx,
            bakeShadow = bakeShadow,
          ) ?: return@forEachIndexed

          val drawableName = "ic_app_${index.toString().padStart(4, '0')}"
          zos.putNextEntry(ZipEntry("app/src/main/res/drawable-nodpi/$drawableName.png"))
          bmp.compress(Bitmap.CompressFormat.PNG, 100, zos)
          bmp.recycle()
          zos.closeEntry()

          appFilterSb.append("  <item component=\"${app.componentInfoKey}\" drawable=\"$drawableName\" />\n")
          drawableSb.append("  <item drawable=\"$drawableName\" />\n")
        }

        appFilterSb.append("</resources>\n")
        drawableSb.append("</resources>\n")

        zos.putNextEntry(ZipEntry("app/src/main/res/xml/appfilter.xml"))
        zos.write(appFilterSb.toString().toByteArray(StandardCharsets.UTF_8))
        zos.closeEntry()

        zos.putNextEntry(ZipEntry("app/src/main/res/xml/drawable.xml"))
        zos.write(drawableSb.toString().toByteArray(StandardCharsets.UTF_8))
        zos.closeEntry()

        val manifestSnippet = """
          <?xml version="1.0" encoding="utf-8"?>
          <manifest xmlns:android="http://schemas.android.com/apk/res/android"
              package="${sanitizeAndroidPackageName(project.outputPackageName)}">
              <application android:label="${project.name}" android:hasCode="false">
                  <activity android:name="android.app.Activity" android:exported="true">
                      <intent-filter>
                          <action android:name="org.adw.launcher.THEMES" />
                          <category android:name="android.intent.category.DEFAULT" />
                      </intent-filter>
                  </activity>
              </application>
          </manifest>
        """.trimIndent()
        zos.putNextEntry(ZipEntry("app/src/main/AndroidManifest.xml"))
        zos.write(manifestSnippet.toByteArray(StandardCharsets.UTF_8))
        zos.closeEntry()
      }

      val fileName = "${sanitizeFileName(project.name)}_source_v${project.versionCode}.zip"
      val location = writeBytesToDestination(
        bytes = zipOutStream.toByteArray(),
        fileName = fileName,
        mimeType = "application/zip",
        safUri = targetSafUri,
      )
      onProgress(
        ApkBuildProgress(
          stage = ApkBuildStage.SUCCESS,
          processedCount = entries.size,
          totalCount = entries.size,
          outputPathLabel = location,
        ),
      )
      location
    }
  }

  private fun writeBytesToDestination(
    bytes: ByteArray,
    fileName: String,
    mimeType: String,
    safUri: Uri?,
  ): String {
    if (safUri != null) {
      context.contentResolver.openOutputStream(safUri)?.use { out ->
        out.write(bytes)
        out.flush()
      } ?: error("无法写入目标文档路径")
      return resolveDisplayName(safUri) ?: fileName
    }

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
      val values = ContentValues().apply {
        put(MediaStore.Downloads.DISPLAY_NAME, fileName)
        put(MediaStore.Downloads.MIME_TYPE, mimeType)
        put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/CraftIconStudio")
        put(MediaStore.Downloads.IS_PENDING, 1)
      }
      val resolver = context.contentResolver
      val itemUri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
        ?: error("无法创建下载文件")
      resolver.openOutputStream(itemUri)?.use { out ->
        out.write(bytes)
        out.flush()
      } ?: error("无法写入下载流")
      values.clear()
      values.put(MediaStore.Downloads.IS_PENDING, 0)
      resolver.update(itemUri, values, null, null)
      return "Download/CraftIconStudio/$fileName"
    }

    val outFile = File(context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), fileName)
    outFile.writeBytes(bytes)
    return outFile.absolutePath
  }

  private fun loadOrCreateSigningIdentity(): ApkPackagerEngine.SigningIdentity {
    val dir = File(context.filesDir, "craft_signing").apply { mkdirs() }
    val privFile = File(dir, "signer_priv.pk8")
    val pubFile = File(dir, "signer_pub.x509")
    val certFile = File(dir, "signer_cert.der")

    if (privFile.exists() && pubFile.exists() && certFile.exists()) {
      val restored = runCatching {
        val kf = KeyFactory.getInstance("RSA")
        val priv = kf.generatePrivate(PKCS8EncodedKeySpec(privFile.readBytes()))
        val pub = kf.generatePublic(X509EncodedKeySpec(pubFile.readBytes()))
        ApkPackagerEngine.SigningIdentity(KeyPair(pub, priv), certFile.readBytes())
      }.getOrNull()
      if (restored != null) return restored
    }

    val created = ApkPackagerEngine.generateSelfSignedIdentity()
    privFile.writeBytes(created.keyPair.private.encoded)
    pubFile.writeBytes(created.keyPair.public.encoded)
    certFile.writeBytes(created.certDer)
    return created
  }

  private fun resolveDisplayName(uri: Uri): String? {
    return runCatching {
      context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
        if (c.moveToFirst()) c.getString(0) else null
      }
    }.getOrNull()
  }

  private fun sanitizeAndroidPackageName(raw: String): String {
    val cleaned = raw.lowercase(Locale.ROOT)
      .split('.')
      .map { seg -> seg.replace(Regex("[^a-z0-9_]"), "").let { if (it.isEmpty() || it[0].isDigit()) "p$it" else it } }
      .filter { it.isNotEmpty() }
    val joined = if (cleaned.size >= 2) cleaned.joinToString(".") else "com.crafticon.pack.custom"
    // Prevent impersonating original Smartisan package name
    return if (joined.startsWith("com.smartisan")) "com.crafticon.pack.custom" else joined
  }

  private fun sanitizeFileName(raw: String): String {
    return raw.trim().replace(Regex("[^A-Za-z0-9\\u4e00-\\u9fa5_-]"), "_").ifEmpty { "CraftIconPack" }
  }

  private fun ProjectEntity.toDomain(): IconPackProject {
    val recipe = runCatching { json.decodeFromString<CraftStyleRecipe>(globalRecipeJson) }
      .getOrDefault(BuiltInCraftPresets.all.first())
    return IconPackProject(
      id = id,
      name = name,
      outputPackageName = outputPackageName,
      versionCode = versionCode,
      versionName = versionName,
      preferredPackSource = preferredPackSource,
      globalRecipe = recipe,
      updatedAtMillis = updatedAtMillis,
    )
  }

  private fun IconPackProject.toEntity(): ProjectEntity = ProjectEntity(
    id = id,
    name = name,
    outputPackageName = outputPackageName,
    versionCode = versionCode,
    versionName = versionName,
    preferredPackSource = preferredPackSource,
    globalRecipeJson = json.encodeToString(globalRecipe),
    updatedAtMillis = updatedAtMillis,
  )

  private fun AppMappingEntity.toDomain(globalRecipe: CraftStyleRecipe): AppAdaptationEntry {
    val status = runCatching { AdaptationStatus.valueOf(statusName) }.getOrDefault(AdaptationStatus.AUTO_ADAPTED)
    val candidates = runCatching {
      json.decodeFromString<List<IconStyleCandidate>>(candidatesJson)
    }.getOrDefault(emptyList())
    val selected = candidates.firstOrNull { it.candidateId == selectedCandidateId } ?: candidates.firstOrNull()
    val effective = selected?.override?.applyTo(globalRecipe) ?: globalRecipe
    return AppAdaptationEntry(
      packageName = packageName,
      activityName = activityName,
      appLabel = appLabel,
      pinyinKey = pinyinKey,
      status = status,
      selectedCandidateId = selectedCandidateId,
      candidates = candidates,
      effectiveRecipe = effective,
    )
  }

  val managedPacksFlow: Flow<List<ManagedIconPackSummary>> = combine(
    dao.observeManagedPacks(),
    dao.observeAppMappings(),
  ) { packs, mappings ->
    val installedPkgs = mappings.map { it.packageName }.toSet()
    packs.map { p ->
      val icons = dao.getIconsForPack(p.packId)
      val matchedSet = mutableSetOf<String>()
      var dupCount = 0
      val seenHashes = mutableSetOf<String>()
      for (icon in icons) {
        if (!seenHashes.add(icon.sha256)) {
          dupCount++
        }
        val pkgs = runCatching { json.decodeFromString<List<String>>(icon.mappedPackagesJson) }.getOrDefault(emptyList())
        for (pkg in pkgs) {
          if (installedPkgs.contains(pkg)) {
            matchedSet.add(pkg)
          }
        }
      }
      val matchedCount = matchedSet.size
      val ratio = if (p.iconCount > 0) (matchedCount.toFloat() / p.iconCount.toFloat()).coerceIn(0f, 1f) else 0f
      val redundant = (p.iconCount - matchedCount).coerceAtLeast(0)

      ManagedIconPackSummary(
        packId = p.packId,
        name = p.name,
        packageName = p.packageName,
        sourceType = p.sourceType,
        iconCount = p.iconCount,
        matchedAppCount = matchedCount,
        matchRatio = ratio,
        redundantCount = redundant,
        duplicateCount = dupCount,
        isEnabled = p.isEnabled,
        isPreferred = p.isPreferred,
        updatedAtMillis = p.updatedAtMillis,
      )
    }
  }.flowOn(Dispatchers.Default)

  suspend fun importExternalPack(uri: Uri): Result<ImportedPackResult> = withContext(Dispatchers.IO) {
    runCatching {
      val res = ExternalPackImporter.importPackFromUri(context, uri).getOrThrow()
      val now = System.currentTimeMillis()
      dao.upsertManagedPack(
        ManagedPackEntity(
          packId = res.packId,
          name = res.name,
          packageName = res.packageName,
          sourceType = "IMPORTED_APK",
          iconCount = res.iconCount,
          isEnabled = true,
          isPreferred = false,
          createdAtMillis = now,
          updatedAtMillis = now,
        ),
      )
      val iconEntities = res.entries.map { e ->
        ManagedPackIconEntity(
          entryId = e.entryId,
          packId = res.packId,
          drawableName = e.drawableName,
          title = e.title,
          category = res.name,
          mappedPackagesJson = json.encodeToString(e.mappedPackages),
          imagePath = "managed_packs/${res.packId}/${e.drawableName}.png",
          sha256 = e.sha256,
          isVector = false,
        )
      }
      dao.upsertManagedIcons(iconEntities)
      res
    }
  }

  suspend fun togglePackEnabled(packId: String, enabled: Boolean) = withContext(Dispatchers.IO) {
    val pack = dao.getManagedPack(packId) ?: return@withContext
    dao.upsertManagedPack(pack.copy(isEnabled = enabled, updatedAtMillis = System.currentTimeMillis()))
  }

  suspend fun setPackPreferred(packId: String) = withContext(Dispatchers.IO) {
    val all = dao.getAllManagedPacks()
    for (p in all) {
      dao.upsertManagedPack(p.copy(isPreferred = (p.packId == packId), updatedAtMillis = System.currentTimeMillis()))
    }
  }

  suspend fun deleteManagedPack(packId: String) = withContext(Dispatchers.IO) {
    dao.deleteIconsForPack(packId)
    dao.deleteManagedPack(packId)
  }

  suspend fun pruneRedundantIconsInPack(packId: String): Int = withContext(Dispatchers.IO) {
    val icons = dao.getIconsForPack(packId)
    val mappings = dao.getAllAppMappingsSnapshot()
    val installedPkgs = mappings.map { it.packageName }.toSet()
    val toDelete = mutableListOf<String>()

    for (icon in icons) {
      val pkgs = runCatching { json.decodeFromString<List<String>>(icon.mappedPackagesJson) }.getOrDefault(emptyList())
      val hasMatch = pkgs.any { installedPkgs.contains(it) }
      if (!hasMatch && pkgs.isNotEmpty()) {
        toDelete += icon.entryId
      }
    }
    for (id in toDelete) {
      dao.deleteIconEntry(id)
    }
    val pack = dao.getManagedPack(packId)
    if (pack != null) {
      val remaining = dao.getIconsForPack(packId).size
      dao.upsertManagedPack(pack.copy(iconCount = remaining, updatedAtMillis = System.currentTimeMillis()))
    }
    toDelete.size
  }

  suspend fun createCustomTextBadge(
    text: String,
    bgColorArgb: Long,
    bindPackage: String?,
  ): Result<String> = withContext(Dispatchers.IO) {
    runCatching {
      val pngBytes = CustomAssetMakerEngine.generateTextBadgePng(text, bgColorArgb)
      val sha = CustomAssetMakerEngine.sha256Bytes(pngBytes)
      val assetId = "custom_badge_${sha.take(12)}"
      val vaultDir = File(context.filesDir, "custom_rasters").apply { mkdirs() }
      val file = File(vaultDir, "$assetId.png")
      file.writeBytes(pngBytes)

      val parsedVec = ParsedVectorGraphic(
        viewportWidth = 24f,
        viewportHeight = 24f,
        paths = listOf(VectorPathElement(pathData = "M2,2H22V22H2Z", fillColorArgb = bgColorArgb)),
        sha256 = sha,
      )
      val entity = VectorAssetEntity(
        id = assetId,
        name = "字标·$text",
        category = "自制徽章",
        pinyinKey = PinyinSearchUtil.buildSearchKey("字标 $text", assetId),
        sourceTypeName = IconSourceType.VECTOR_CUSTOM.name,
        parsedVectorJson = json.encodeToString(parsedVec),
        sha256 = sha,
        createdAtMillis = System.currentTimeMillis(),
      )
      dao.upsertVectorAsset(entity)

      if (!bindPackage.isNullOrBlank()) {
        attachVectorToApp(bindPackage, assetId, "字标·$text", IconSourceType.VECTOR_CUSTOM)
      }
      assetId
    }
  }
}

