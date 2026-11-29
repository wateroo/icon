package com.example.data.repository

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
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
import com.example.domain.engine.IconDeduplicationEngine
import com.example.domain.engine.PinyinSearchUtil
import com.example.domain.engine.UnmappedIconDiagnosticsEngine
import com.example.domain.engine.VectorParser
import com.example.domain.engine.apk.ApkPackagerEngine
import com.example.domain.model.AdaptationStatus
import com.example.domain.model.ApkBuildProgress
import com.example.domain.model.ApkBuildStage
import com.example.domain.model.AppAdaptationEntry
import com.example.domain.model.BuiltInCraftPresets
import com.example.domain.model.CatalogIconItem
import com.example.domain.model.CraftStyleRecipe
import com.example.domain.model.DuplicateIconGroup
import com.example.domain.model.DuplicateReason
import com.example.domain.model.IconLayerOverride
import com.example.domain.model.IconPackProject
import com.example.domain.model.IconSourceType
import com.example.domain.model.IconStyleCandidate
import com.example.domain.model.InstalledIconPackInfo
import com.example.domain.model.ManagedIconPackSummary
import com.example.domain.model.PackBuildSnapshot
import com.example.domain.model.ParsedVectorGraphic
import com.example.domain.model.UnmappedIconDiagnosticItem
import com.example.domain.model.VectorPathElement
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.nio.charset.StandardCharsets
import java.security.KeyFactory
import java.security.KeyPair
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class CraftIconRepository(
  private val context: Context,
  private val db: AppDatabase,
  private val settings: SettingsDataStore,
  private val scanner: PackageScannerRepository,
  val thumbnailCache: IconThumbnailCache,
) {

  private data class InstalledPackSnapshot(
    val info: InstalledIconPackInfo,
    val filterEntries: List<PackAppFilterEntry>,
    val mappedTargetPackages: Set<String>,
  )

  private data class ImportedPackMatchEntry(
    val pack: ManagedPackEntity,
    val icon: ManagedPackIconEntity,
  )

  private data class CachedPackIconStats(
    val catalogVersion: Int,
    val updatedAtMillis: Long,
    val totalRows: Int,
    val duplicateCount: Int,
    val directMappedPkgs: Set<String>,
    val fallbackDottedKeys: Set<String>,
    val fallbackTitlesLower: Set<String>,
  )

  private data class DestinationWriteResult(
    val label: String,
    val contentUri: String?,
  )

  private val dao = db.craftDao()
  private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
  private val installedPackSnapshotsFlow = MutableStateFlow<List<InstalledPackSnapshot>>(emptyList())
  private val _catalogVersionFlow = MutableStateFlow(0)
  val catalogVersionFlow: Flow<Int> = _catalogVersionFlow.asStateFlow()
  private val packSummaryStatsCache = ConcurrentHashMap<String, CachedPackIconStats>()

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
    syncAndAutoAdaptApps(forceResetAuto = false)
  }

  suspend fun refreshInstalledPacksSnapshot(): List<InstalledIconPackInfo> = withContext(Dispatchers.IO) {
    val packs = scanner.scanInstalledIconPacks()
    val snapshots = packs.map { pack ->
      val entries = scanner.loadAppFilterMappings(pack.packageName, pack.label)
      val targetSet = entries.map { it.targetPackage }.toSet()
      InstalledPackSnapshot(
        info = pack,
        filterEntries = entries,
        mappedTargetPackages = targetSet,
      )
    }
    installedPackSnapshotsFlow.value = snapshots
    _catalogVersionFlow.update { it + 1 }
    packs
  }

  suspend fun syncAndAutoAdaptApps(
    forceResetAuto: Boolean = false,
    preferredPackPackage: String? = null,
  ): Int = withContext(Dispatchers.IO) {
    val project = activeProjectFlow.first()
    val prefs = settings.preferencesFlow.first()
    val targetPack = preferredPackPackage ?: project.preferredPackSource ?: prefs.preferredIconSourcePack.ifBlank { null }
    val installedApps = scanner.scanInstalledLauncherApps()
    refreshInstalledPacksSnapshot()
    val installedSnapshots = installedPackSnapshotsFlow.value
      .filter { !prefs.disabledInstalledPacks.contains(it.info.packageName) }

    // 1. Collect appfilter mappings across enabled installed icon packs
    val packMatchesByPackage = HashMap<String, MutableList<PackAppFilterEntry>>()
    for (snap in installedSnapshots) {
      for (entry in snap.filterEntries) {
        packMatchesByPackage.getOrPut(entry.targetPackage) { mutableListOf() }.add(entry)
      }
    }

    // 2. Collect mappings from enabled local imported / cloned / merged packs in Room
    val enabledManagedPacks = dao.getAllManagedPacks().filter { it.isEnabled }
    val preferredManagedPackId = enabledManagedPacks.firstOrNull { it.isPreferred }?.packId
    val importedMatchesByPackage = HashMap<String, MutableList<ImportedPackMatchEntry>>()
    val unmappedImportedIconsByNormalizedKey = HashMap<String, MutableList<ImportedPackMatchEntry>>()
    val hashDrawableRegex = Regex("^icon[0-9a-f]{6,}$")

    for (pack in enabledManagedPacks) {
      val icons = dao.getIconsForPack(pack.packId)
      for (icon in icons) {
        val mappedPkgs = parseMappedPackagesFast(icon.mappedPackagesJson)
        if (mappedPkgs.isNotEmpty()) {
          for (pkg in mappedPkgs) {
            importedMatchesByPackage.getOrPut(pkg) { mutableListOf() }
              .add(ImportedPackMatchEntry(pack, icon))
          }
        } else {
          val rawDrawable = icon.drawableName.lowercase(Locale.ROOT)
          unmappedImportedIconsByNormalizedKey.getOrPut(rawDrawable) { mutableListOf() }
            .add(ImportedPackMatchEntry(pack, icon))
          val dotted = rawDrawable.replace('_', '.')
          if (dotted != rawDrawable) {
            unmappedImportedIconsByNormalizedKey.getOrPut(dotted) { mutableListOf() }
              .add(ImportedPackMatchEntry(pack, icon))
          }
          val normalizedTitle = icon.title.lowercase(Locale.ROOT).trim()
          if (normalizedTitle.length >= 2) {
            unmappedImportedIconsByNormalizedKey.getOrPut("title:$normalizedTitle") { mutableListOf() }
              .add(ImportedPackMatchEntry(pack, icon))
          }
        }
      }
    }

    val now = System.currentTimeMillis()
    val existingMap = dao.getAllAppMappingsSnapshot().associateBy { it.packageName }
    val workerCount = Runtime.getRuntime().availableProcessors().coerceIn(4, 8)
    val sem = Semaphore(workerCount)
    val installedVisualSigCache = ConcurrentHashMap<String, IconDeduplicationEngine.VisualSignature?>()
    val installedVisualNullSentinel = IconDeduplicationEngine.VisualSignature(0L, 0L, 0L, -1, -1, -1)

    suspend fun getOrComputeInstalledSig(packPkg: String, drawableName: String): IconDeduplicationEngine.VisualSignature? {
      val key = "$packPkg:$drawableName"
      val cached = installedVisualSigCache[key]
      if (cached != null) return if (cached === installedVisualNullSentinel) null else cached
      val bmp = scanner.loadPackDrawableBitmap(packPkg, drawableName, 64)
      val computed = if (bmp != null) {
        try {
          IconDeduplicationEngine.computeVisualSignatureFromBitmap(bmp)
        } finally {
          bmp.recycle()
        }
      } else {
        null
      }
      installedVisualSigCache.putIfAbsent(key, computed ?: installedVisualNullSentinel)
      return computed
    }

    val upserts = coroutineScope {
      installedApps.map { app ->
        async(Dispatchers.Default) {
          sem.withPermit {
            val existing = existingMap[app.packageName]
            val existingStatus = existing?.statusName?.let {
              runCatching { AdaptationStatus.valueOf(it) }.getOrNull()
            }
            val existingCandidates = existing?.candidatesJson?.let {
              runCatching { json.decodeFromString<List<IconStyleCandidate>>(it) }.getOrNull()
            }.orEmpty()

            val installedMatchesForApp = packMatchesByPackage[app.packageName].orEmpty()

            val pkgLower = app.packageName.lowercase(Locale.ROOT)
            val pkgTail = pkgLower.substringAfterLast('.')
            val fallbackImported = buildList {
              unmappedImportedIconsByNormalizedKey[pkgLower]?.let(::addAll)
              unmappedImportedIconsByNormalizedKey[pkgLower.replace('.', '_')]?.let(::addAll)
              if (pkgTail.length >= 3) {
                unmappedImportedIconsByNormalizedKey[pkgTail]?.let(::addAll)
              }
              unmappedImportedIconsByNormalizedKey["title:${app.label.lowercase(Locale.ROOT).trim()}"]?.let(::addAll)
              for (instMatch in installedMatchesForApp) {
                val dLower = instMatch.drawableName.lowercase(Locale.ROOT)
                if (hashDrawableRegex.matches(dLower)) {
                  unmappedImportedIconsByNormalizedKey[dLower]?.let(::addAll)
                }
              }
            }
            val importedEntries = (importedMatchesByPackage[app.packageName].orEmpty() + fallbackImported)
              .distinctBy { "${it.pack.packId}:${it.icon.drawableName}" }

            // Compute visual signatures for installed pack candidates only when cross-pack collision is possible
            val needInstalledVisualCheck = installedMatchesForApp.isNotEmpty() &&
              (importedEntries.isNotEmpty() || installedMatchesForApp.size >= 2)
            val installedSigs = if (needInstalledVisualCheck) {
              val sigMap = HashMap<String, IconDeduplicationEngine.VisualSignature>(installedMatchesForApp.size)
              for (entry in installedMatchesForApp) {
                val sig = getOrComputeInstalledSig(entry.packPackageName, entry.drawableName)
                if (sig != null) {
                  sigMap["${entry.packPackageName}:${entry.drawableName}"] = sig
                }
              }
              sigMap
            } else {
              emptyMap()
            }

            val preservedSelected = if (!forceResetAuto && existing != null && existingStatus == AdaptationStatus.CUSTOM_OVERRIDDEN) {
              existingCandidates.firstOrNull { it.candidateId == existing.selectedCandidateId }
            } else {
              null
            }

            val customToPreserve = existingCandidates.filter { cand ->
              cand.sourceType == IconSourceType.VECTOR_CUSTOM ||
                cand.override != null ||
                (preservedSelected != null && cand.candidateId == preservedSelected.candidateId)
            }

            val candidates = buildCandidatesForApp(
              app = app,
              packEntries = installedMatchesForApp,
              importedEntries = importedEntries,
              existingCustomCandidates = customToPreserve,
              installedVisualSigs = installedSigs,
              packCategories = prefs.packCategories,
            )

            if (!forceResetAuto && existing != null && existingStatus == AdaptationStatus.CUSTOM_OVERRIDDEN) {
              return@withPermit existing.copy(
                candidatesJson = json.encodeToString(candidates),
                updatedAtMillis = now,
              )
            }

            val preferredCandidate = when {
              preferredManagedPackId != null ->
                candidates.firstOrNull { it.candidateId.startsWith("imp_${preferredManagedPackId}_") }
                  ?: if (!targetPack.isNullOrBlank()) candidates.firstOrNull { it.packPackageName == targetPack } else null
              !targetPack.isNullOrBlank() -> candidates.firstOrNull { it.packPackageName == targetPack }
              else -> null
            }

            val selectedId = when {
              forceResetAuto -> preferredCandidate?.candidateId ?: candidates.first().candidateId
              existing != null && candidates.any { it.candidateId == existing.selectedCandidateId } -> existing.selectedCandidateId
              preferredCandidate != null -> preferredCandidate.candidateId
              else -> candidates.first().candidateId
            }

            AppMappingEntity(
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
        }
      }.awaitAll()
    }

    dao.upsertAppMappings(upserts)
    if (installedApps.isNotEmpty()) {
      dao.pruneRemovedApps(installedApps.map { it.packageName })
    }
    thumbnailCache.clearMemoryOnly()
    upserts.size
  }

  suspend fun syncNewOrRemovedAppsIfNeeded(): Int = withContext(Dispatchers.IO) {
    val livePackages = scanner.scanInstalledLauncherPackageSet()
    val existingPackages = dao.getAllAppMappingsSnapshot().map { it.packageName }.toSet()
    if (livePackages != existingPackages) {
      syncAndAutoAdaptApps(forceResetAuto = false)
    } else {
      0
    }
  }

  private fun buildCandidatesForApp(
    app: InstalledLauncherApp,
    packEntries: List<PackAppFilterEntry>,
    importedEntries: List<ImportedPackMatchEntry>,
    existingCustomCandidates: List<IconStyleCandidate>,
    installedVisualSigs: Map<String, IconDeduplicationEngine.VisualSignature> = emptyMap(),
    packCategories: Map<String, String> = emptyMap(),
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

    // 2. Matched entries from enabled imported / cloned / merged packs (deduplicated per app by sha256, pHash & path)
    val seenSha256 = HashSet<String>()
    val seenImagePaths = HashSet<String>()
    val seenVisualSigs = mutableListOf<IconDeduplicationEngine.VisualSignature>()
    val seenPackDrawablePairs = HashSet<String>()
    val sortedImported = importedEntries.sortedWith(
      compareByDescending<ImportedPackMatchEntry> { if (it.pack.isPreferred) 1 else 0 }
        .thenByDescending { it.pack.updatedAtMillis },
    )
    val checkVisualForImported = sortedImported.size >= 2 || installedVisualSigs.isNotEmpty()

    for (match in sortedImported) {
      val sha = match.icon.sha256
      if (sha.isNotEmpty() && !seenSha256.add(sha)) continue
      val imgPath = match.icon.imagePath
      if (!imgPath.isNullOrBlank() && !seenImagePaths.add(imgPath)) continue

      val parsedSig = IconDeduplicationEngine.VisualSignature.fromCompactMetadata(match.icon.visualHash)
      val sig = if (checkVisualForImported) {
        parsedSig ?: if (!imgPath.isNullOrBlank()) {
          IconDeduplicationEngine.computeVisualSignature(File(context.filesDir, imgPath))
        } else {
          null
        }
      } else {
        parsedSig
      }
      if (checkVisualForImported && sig != null) {
        if (seenVisualSigs.any { IconDeduplicationEngine.isVisuallySimilar(it, sig) }) {
          continue
        }
        seenVisualSigs += sig
      }

      val originPackName = match.icon.sourcePackName.ifBlank { match.pack.name }
      val resolvedStyleTag = match.icon.styleTag
        .ifBlank { packCategories[match.icon.sourcePackId].orEmpty() }
        .ifBlank { packCategories[match.pack.packId].orEmpty() }
      val resolvedVisualHash = match.icon.visualHash.ifBlank { sig?.toCompactMetadata().orEmpty() }
      val resolvedRef = if (resolvedStyleTag.isNotBlank() && resolvedStyleTag != originPackName) {
        "$originPackName · $resolvedStyleTag / ${match.icon.drawableName}"
      } else {
        "$originPackName/${match.icon.drawableName}"
      }

      seenPackDrawablePairs.add("${match.pack.packageName}:${match.icon.drawableName}")
      list += IconStyleCandidate(
        candidateId = "imp_${match.pack.packId}_${match.icon.drawableName}",
        title = "${app.label} · ${match.icon.drawableName}",
        sourceType = IconSourceType.IMPORTED_PACK,
        sourceRef = resolvedRef,
        sourceLabel = originPackName,
        packPackageName = match.pack.packageName,
        drawableName = match.icon.drawableName,
        imagePath = imgPath,
        sha256 = sha,
        styleTag = resolvedStyleTag,
        sourcePackName = originPackName,
        visualHash = resolvedVisualHash,
      )
    }

    // 3. Matched entries from installed third-party icon packs (avoid duplicating by pair or cross-source visual similarity)
    packEntries.distinctBy { "${it.packPackageName}:${it.drawableName}" }.forEach { entry ->
      val pairKey = "${entry.packPackageName}:${entry.drawableName}"
      if (!seenPackDrawablePairs.add(pairKey)) return@forEach
      val sig = installedVisualSigs[pairKey]
      if (sig != null) {
        if (seenVisualSigs.any { IconDeduplicationEngine.isVisuallySimilar(it, sig) }) {
          return@forEach
        }
        seenVisualSigs += sig
      }
      val instStyleTag = packCategories["installed:${entry.packPackageName}"].orEmpty()
      list += IconStyleCandidate(
        candidateId = "pack_${entry.packPackageName}_${entry.drawableName}",
        title = app.label,
        sourceType = IconSourceType.INSTALLED_PACK,
        sourceRef = "${entry.packPackageName}/${entry.drawableName}",
        sourceLabel = entry.packLabel,
        packPackageName = entry.packPackageName,
        drawableName = entry.drawableName,
        styleTag = instStyleTag,
        sourcePackName = entry.packLabel,
        visualHash = sig?.toCompactMetadata().orEmpty(),
      )
    }

    // 4. Heuristic built-in craftsman glyph candidate for common app archetypes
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

    // 5. Preserve user-uploaded or workbench-edited candidates without duplicating identical imagePath/sha256/pHash
    for (custom in existingCustomCandidates) {
      val dupById = list.any { it.candidateId == custom.candidateId }
      val dupByPath = !custom.imagePath.isNullOrBlank() && custom.override == null &&
        list.any { it.imagePath == custom.imagePath && it.override == null }
      val dupBySha = custom.sha256.isNotBlank() && custom.override == null &&
        list.any { it.sha256 == custom.sha256 && it.override == null }
      val customSig = if (custom.override == null) {
        IconDeduplicationEngine.VisualSignature.fromCompactMetadata(custom.visualHash)
      } else {
        null
      }
      val dupByVisual = customSig != null && seenVisualSigs.any {
        IconDeduplicationEngine.isVisuallySimilar(it, customSig)
      }
      if (!dupById && !dupByPath && !dupBySha && !dupByVisual) {
        if (customSig != null) seenVisualSigs += customSig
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
    imagePath: String? = null,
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
      imagePath = imagePath,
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

  suspend fun setIncludeAlternateIconsOnExport(enabled: Boolean) {
    settings.setIncludeAlternateIconsOnExport(enabled)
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
    list.removeAll {
      it.candidateId == candId ||
        (it.sourceType == IconSourceType.INSTALLED_PACK && it.packPackageName == packPackageName && it.drawableName == drawableName && it.override == null)
    }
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

  suspend fun attachImportedPackIconToApp(
    packageName: String,
    packName: String,
    packPackageName: String,
    drawableName: String,
    imagePath: String,
    sha256: String = "",
  ) = withContext(Dispatchers.IO) {
    val entity = dao.getAppMapping(packageName) ?: return@withContext
    val list = runCatching {
      json.decodeFromString<List<IconStyleCandidate>>(entity.candidatesJson)
    }.getOrDefault(emptyList()).toMutableList()

    val existingMatch = list.firstOrNull { cand ->
      cand.override == null && (
        (imagePath.isNotBlank() && cand.imagePath == imagePath) ||
          (sha256.isNotBlank() && cand.sha256 == sha256)
        )
    }
    val chosenId = if (existingMatch != null) {
      existingMatch.candidateId
    } else {
      val candId = "imp_${packageName}_${drawableName}_${imagePath.hashCode().toUInt()}"
      val vHash = if (imagePath.isNotBlank()) {
        IconDeduplicationEngine.computeVisualHashMetadata(File(context.filesDir, imagePath))
      } else {
        ""
      }
      list.removeAll { it.candidateId == candId }
      list.add(
        0,
        IconStyleCandidate(
          candidateId = candId,
          title = "${entity.appLabel} · $drawableName",
          sourceType = IconSourceType.IMPORTED_PACK,
          sourceRef = "$packName/$drawableName",
          sourceLabel = packName,
          packPackageName = packPackageName,
          drawableName = drawableName,
          imagePath = imagePath,
          sha256 = sha256,
          sourcePackName = packName,
          visualHash = vHash,
        ),
      )
      candId
    }
    dao.upsertAppMapping(
      entity.copy(
        statusName = AdaptationStatus.CUSTOM_OVERRIDDEN.name,
        selectedCandidateId = chosenId,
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

  suspend fun scanInstalledIconPacks(): List<InstalledIconPackInfo> = refreshInstalledPacksSnapshot()

  suspend fun loadInstalledPacksCatalog(): List<CatalogIconItem> = loadAllPackCatalogIcons()

  suspend fun loadAllPackCatalogIcons(): List<CatalogIconItem> = withContext(Dispatchers.IO) {
    val result = mutableListOf<CatalogIconItem>()
    val appLabelsByPkg = dao.getAllAppMappingsSnapshot().associate { it.packageName to it.appLabel }

    // 1. Enabled imported / cloned / merged packs from Room
    val managedPacks = dao.getAllManagedPacks().filter { it.isEnabled }
    for (pack in managedPacks) {
      val icons = dao.getIconsForPack(pack.packId)
      for (icon in icons) {
        val mapped = parseMappedPackagesFast(icon.mappedPackagesJson)
        val matchedLabels = mapped.mapNotNull { appLabelsByPkg[it] }.joinToString(" ")
        val searchLabel = listOf(icon.title, pack.name, matchedLabels).filter { it.isNotBlank() }.joinToString(" ")
        val searchPkg = (listOf(icon.drawableName) + mapped).joinToString(" ")
        result += CatalogIconItem(
          id = "impcat_${icon.entryId}",
          name = icon.title,
          category = pack.name,
          pinyinKey = PinyinSearchUtil.buildSearchKey(searchLabel, searchPkg),
          sourceType = IconSourceType.IMPORTED_PACK,
          sourceRef = "${pack.name}/${icon.drawableName}",
          packPackageName = pack.packageName,
          drawableName = icon.drawableName,
          imagePath = icon.imagePath,
          mappedPackages = mapped,
          sha256 = icon.sha256,
        )
      }
    }

    // 2. Enabled installed icon packs on device
    val prefs = settings.preferencesFlow.first()
    val installedPacks = scanner.scanInstalledIconPacks()
      .filter { !prefs.disabledInstalledPacks.contains(it.packageName) }
    for (pack in installedPacks) {
      val rawItems = scanner.loadPackCatalogIcons(pack.packageName, pack.label)
      for (item in rawItems) {
        val matchedLabels = item.mappedPackages.mapNotNull { appLabelsByPkg[it] }.joinToString(" ")
        if (matchedLabels.isNotBlank() || item.mappedPackages.isNotEmpty()) {
          val extraKey = PinyinSearchUtil.buildSearchKey(
            "${item.name} ${pack.label} $matchedLabels",
            "${item.drawableName.orEmpty()} ${item.mappedPackages.joinToString(" ")}",
          )
          result += item.copy(pinyinKey = extraKey)
        } else {
          result += item
        }
      }
    }
    result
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
        IconSourceType.IMPORTED_PACK -> {
          val raw = loadImportedPackBitmap(item.imagePath, sizePx) ?: return@getOrProduce null
          if (applyCraftFrame) {
            val out = CraftRenderEngine.renderIcon(sizePx, recipe, foregroundBitmap = raw, bakeOuterShadow = true)
            raw.recycle()
            out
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

  private fun loadImportedPackBitmap(imagePath: String?, sizePx: Int): Bitmap? {
    if (imagePath.isNullOrBlank()) return null
    val file = File(context.filesDir, imagePath)
    if (!file.exists()) return null
    val decoded = BitmapFactory.decodeFile(file.absolutePath) ?: return null
    if (decoded.width == sizePx && decoded.height == sizePx) return decoded
    val scaled = Bitmap.createScaledBitmap(decoded, sizePx, sizePx, true)
    if (scaled !== decoded) decoded.recycle()
    return scaled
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
      IconSourceType.IMPORTED_PACK -> {
        fgBitmap = loadImportedPackBitmap(candidate.imagePath, sizePx)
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
      val stageDir = File(context.cacheDir, "apk_stage_${UUID.randomUUID()}").apply { mkdirs() }
      val tempApkFile = File(context.cacheDir, "craft_export_${UUID.randomUUID()}.apk")

      try {
        val primaryApkInputs = ArrayList<ApkPackagerEngine.StreamingIconEntryInput>(total)
        val alternateApkInputs = mutableListOf<ApkPackagerEngine.StreamingIconEntryInput>()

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

          val drawableName = "ic_app_${index.toString().padStart(4, '0')}"
          val pngFile = File(stageDir, "$drawableName.png")
          pngFile.outputStream().buffered().use { out ->
            bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
          }
          bmp.recycle()
          primaryApkInputs += ApkPackagerEngine.StreamingIconEntryInput(
            componentInfo = app.componentInfoKey,
            drawableName = drawableName,
            pngFile = pngFile,
          )

          if (prefs.includeAlternateIconsOnExport) {
            val seenAltSha = HashSet<String>().apply { if (cand.sha256.isNotBlank()) add(cand.sha256) }
            val seenAltPath = HashSet<String>().apply { if (!cand.imagePath.isNullOrBlank()) add(cand.imagePath) }
            var altIdx = 1
            for (alt in app.candidates) {
              if (alt.candidateId == cand.candidateId) continue
              if (alt.sourceType == IconSourceType.AUTO_CRAFT) continue
              if (alt.sha256.isNotBlank() && !seenAltSha.add(alt.sha256)) continue
              if (!alt.imagePath.isNullOrBlank() && !seenAltPath.add(alt.imagePath)) continue

              val altBmp = renderCandidateBitmap(
                appPackageName = app.packageName,
                candidate = alt,
                effectiveRecipe = app.effectiveRecipe,
                sizePx = sizePx,
                bakeShadow = bakeShadow,
              ) ?: continue
              val altDrawableName = "${drawableName}_alt${altIdx}"
              altIdx++
              val altFile = File(stageDir, "$altDrawableName.png")
              altFile.outputStream().buffered().use { out ->
                altBmp.compress(Bitmap.CompressFormat.PNG, 100, out)
              }
              altBmp.recycle()
              alternateApkInputs += ApkPackagerEngine.StreamingIconEntryInput(
                componentInfo = app.componentInfoKey,
                drawableName = altDrawableName,
                pngFile = altFile,
              )
            }
          }
        }

        onProgress(
          ApkBuildProgress(
            stage = ApkBuildStage.ENCODING_MANIFEST,
            processedCount = total,
            totalCount = total,
            currentAppName = project.outputPackageName,
          ),
        )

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
        ApkPackagerEngine.packageSignedApkToFile(
          outputFile = tempApkFile,
          packageName = sanitizeAndroidPackageName(project.outputPackageName),
          appName = project.name,
          versionCode = project.versionCode.coerceAtLeast(1),
          versionName = project.versionName,
          appIconPng = launcherPng,
          primaryEntries = primaryApkInputs,
          alternateEntries = alternateApkInputs,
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
        val destResult = writeFileToDestination(
          sourceFile = tempApkFile,
          fileName = fileName,
          mimeType = "application/vnd.android.package-archive",
          safUri = targetSafUri,
        )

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
            outputPathLabel = destResult.label,
            outputContentUri = destResult.contentUri,
          ),
        )
        destResult.label
      } finally {
        runCatching { stageDir.deleteRecursively() }
        runCatching { tempApkFile.delete() }
      }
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

          if (prefs.includeAlternateIconsOnExport) {
            val seenAltSha = HashSet<String>().apply { if (cand.sha256.isNotBlank()) add(cand.sha256) }
            val seenAltPath = HashSet<String>().apply { if (!cand.imagePath.isNullOrBlank()) add(cand.imagePath) }
            var altIdx = 1
            for (alt in app.candidates) {
              if (alt.candidateId == cand.candidateId) continue
              if (alt.sourceType == IconSourceType.AUTO_CRAFT) continue
              if (alt.sha256.isNotBlank() && !seenAltSha.add(alt.sha256)) continue
              if (!alt.imagePath.isNullOrBlank() && !seenAltPath.add(alt.imagePath)) continue

              val altBmp = renderCandidateBitmap(
                appPackageName = app.packageName,
                candidate = alt,
                effectiveRecipe = app.effectiveRecipe,
                sizePx = sizePx,
                bakeShadow = bakeShadow,
              ) ?: continue
              val altDrawableName = "${drawableName}_alt${altIdx}"
              altIdx++
              zos.putNextEntry(ZipEntry("app/src/main/res/drawable-nodpi/$altDrawableName.png"))
              altBmp.compress(Bitmap.CompressFormat.PNG, 100, zos)
              altBmp.recycle()
              zos.closeEntry()

              drawableSb.append("  <item drawable=\"$altDrawableName\" />\n")
            }
          }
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

  private fun writeFileToDestination(
    sourceFile: File,
    fileName: String,
    mimeType: String,
    safUri: Uri?,
  ): DestinationWriteResult {
    if (safUri != null) {
      context.contentResolver.openOutputStream(safUri)?.use { out ->
        BufferedInputStream(FileInputStream(sourceFile), 64 * 1024).use { input ->
          input.copyTo(out, 64 * 1024)
        }
        out.flush()
      } ?: error("无法写入目标文档路径")
      return DestinationWriteResult(
        label = resolveDisplayName(safUri) ?: fileName,
        contentUri = safUri.toString(),
      )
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
        BufferedInputStream(FileInputStream(sourceFile), 64 * 1024).use { input ->
          input.copyTo(out, 64 * 1024)
        }
        out.flush()
      } ?: error("无法写入下载流")
      values.clear()
      values.put(MediaStore.Downloads.IS_PENDING, 0)
      resolver.update(itemUri, values, null, null)
      return DestinationWriteResult(
        label = "Download/CraftIconStudio/$fileName",
        contentUri = itemUri.toString(),
      )
    }

    val outFile = File(context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), fileName)
    sourceFile.copyTo(outFile, overwrite = true)
    return DestinationWriteResult(label = outFile.absolutePath, contentUri = null)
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
    installedPackSnapshotsFlow,
    combine(settings.preferencesFlow, activeProjectFlow, _catalogVersionFlow) { prefs, project, catVer ->
      Triple(prefs, project, catVer)
    },
  ) { packs, mappings, installedSnaps, (prefs, project, catVer) ->
    val installedAppPkgs = mappings.map { it.packageName }.toSet()
    val installedAppLabelsLower = mappings.associate { it.appLabel.lowercase(Locale.ROOT).trim() to it.packageName }
    val preferredSourcePkg = project.preferredPackSource ?: prefs.preferredIconSourcePack.ifBlank { null }

    // Only reload SQLite lightweight icon rows for packs whose cache is missing or stale
    val stalePacks = packs.filter { p ->
      val cached = packSummaryStatsCache[p.packId]
      cached == null || cached.catalogVersion != catVer || cached.updatedAtMillis != p.updatedAtMillis
    }
    if (stalePacks.isNotEmpty()) {
      val rowsByPack = dao.getAllPackIconLiteRows().groupBy { it.packId }
      for (p in stalePacks) {
        val rows = rowsByPack[p.packId].orEmpty()
        val seenHashes = HashSet<String>(rows.size)
        var dupCount = 0
        val directMapped = HashSet<String>()
        val fallbackDotted = HashSet<String>()
        val fallbackTitles = HashSet<String>()
        for (row in rows) {
          if (row.sha256.isNotEmpty() && !seenHashes.add(row.sha256)) {
            dupCount++
          }
          val pkgs = parseMappedPackagesFast(row.mappedPackagesJson)
          if (pkgs.isNotEmpty()) {
            directMapped.addAll(pkgs)
          } else {
            val dotted = row.drawableName.lowercase(Locale.ROOT).replace('_', '.')
            if (dotted.isNotBlank()) fallbackDotted.add(dotted)
            val titleKey = row.title.lowercase(Locale.ROOT).trim()
            if (titleKey.isNotBlank()) fallbackTitles.add(titleKey)
          }
        }
        packSummaryStatsCache[p.packId] = CachedPackIconStats(
          catalogVersion = catVer,
          updatedAtMillis = p.updatedAtMillis,
          totalRows = rows.size,
          duplicateCount = dupCount,
          directMappedPkgs = directMapped,
          fallbackDottedKeys = fallbackDotted,
          fallbackTitlesLower = fallbackTitles,
        )
      }
    }

    val managedSummaries = packs.map { p ->
      val stats = packSummaryStatsCache[p.packId]
      val matchedCount = if (stats != null) {
        val matchedSet = HashSet<String>()
        for (pkg in stats.directMappedPkgs) {
          if (installedAppPkgs.contains(pkg)) matchedSet.add(pkg)
        }
        for (dotted in stats.fallbackDottedKeys) {
          if (installedAppPkgs.contains(dotted)) matchedSet.add(dotted)
        }
        for (titleKey in stats.fallbackTitlesLower) {
          installedAppLabelsLower[titleKey]?.let { matchedSet.add(it) }
        }
        matchedSet.size
      } else {
        0
      }

      val totalCount = (stats?.totalRows ?: 0).coerceAtLeast(p.iconCount)
      val ratio = if (totalCount > 0) (matchedCount.toFloat() / totalCount.toFloat()).coerceIn(0f, 1f) else 0f
      val redundant = (totalCount - matchedCount).coerceAtLeast(0)

      ManagedIconPackSummary(
        packId = p.packId,
        name = p.name,
        packageName = p.packageName,
        sourceType = p.sourceType,
        iconCount = totalCount,
        matchedAppCount = matchedCount,
        matchRatio = ratio,
        redundantCount = redundant,
        duplicateCount = stats?.duplicateCount ?: 0,
        isEnabled = p.isEnabled,
        isPreferred = p.isPreferred || (preferredSourcePkg == p.packageName),
        updatedAtMillis = p.updatedAtMillis,
        isInstalledSystemPack = false,
        categoryTag = prefs.packCategories[p.packId].orEmpty(),
      )
    }

    val installedSummaries = installedSnaps.map { snap ->
      val matchedCount = snap.mappedTargetPackages.count { installedAppPkgs.contains(it) }
      val totalCount = snap.info.iconCount.coerceAtLeast(snap.filterEntries.distinctBy { it.drawableName }.size)
      val ratio = if (totalCount > 0) (matchedCount.toFloat() / totalCount.toFloat()).coerceIn(0f, 1f) else 0f
      val redundant = (totalCount - matchedCount).coerceAtLeast(0)
      val instPackId = "installed:${snap.info.packageName}"

      ManagedIconPackSummary(
        packId = instPackId,
        name = snap.info.label,
        packageName = snap.info.packageName,
        sourceType = "INSTALLED",
        iconCount = totalCount,
        matchedAppCount = matchedCount,
        matchRatio = ratio,
        redundantCount = redundant,
        duplicateCount = 0,
        isEnabled = !prefs.disabledInstalledPacks.contains(snap.info.packageName),
        isPreferred = preferredSourcePkg == snap.info.packageName,
        updatedAtMillis = 0L,
        isInstalledSystemPack = true,
        categoryTag = prefs.packCategories[instPackId].orEmpty(),
      )
    }

    installedSummaries + managedSummaries
  }.flowOn(Dispatchers.Default)

  suspend fun importExternalPack(
    uri: Uri,
    onProgress: ((done: Int, total: Int) -> Unit)? = null,
  ): Result<ImportedPackResult> = withContext(Dispatchers.IO) {
    runCatching {
      val res = ExternalPackImporter.importPackFromUri(context, uri, onProgress).getOrThrow()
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
          imagePath = "managed_packs/${res.packId}/${e.safeFileName}",
          sha256 = e.sha256,
          isVector = false,
          visualHash = e.visualHash,
          styleTag = "",
          sourcePackName = res.name,
          sourcePackId = res.packId,
        )
      }
      iconEntities.chunked(1000).forEach { dao.upsertManagedIcons(it) }
      _catalogVersionFlow.update { it + 1 }
      syncAndAutoAdaptApps(forceResetAuto = false)
      res
    }
  }

  suspend fun importExternalFolder(
    treeUri: Uri,
    onProgress: ((done: Int, total: Int) -> Unit)? = null,
  ): Result<List<ImportedPackResult>> = withContext(Dispatchers.IO) {
    runCatching {
      val packResults = ExternalPackImporter.importPacksFromFolderUri(context, treeUri, onProgress).getOrThrow()
      val now = System.currentTimeMillis()
      for (res in packResults) {
        dao.upsertManagedPack(
          ManagedPackEntity(
            packId = res.packId,
            name = res.name,
            packageName = res.packageName,
            sourceType = "IMPORTED_FOLDER",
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
            imagePath = "managed_packs/${res.packId}/${e.safeFileName}",
            sha256 = e.sha256,
            isVector = false,
            visualHash = e.visualHash,
            styleTag = "",
            sourcePackName = res.name,
            sourcePackId = res.packId,
          )
        }
        iconEntities.chunked(1000).forEach { dao.upsertManagedIcons(it) }
      }
      _catalogVersionFlow.update { it + 1 }
      syncAndAutoAdaptApps(forceResetAuto = false)
      packResults
    }
  }

  suspend fun cloneInstalledPackToManaged(packPackageName: String): Result<ManagedPackEntity> = withContext(Dispatchers.IO) {
    runCatching {
      val packs = scanner.scanInstalledIconPacks()
      val info = packs.firstOrNull { it.packageName == packPackageName }
        ?: error("未找到已安装的图标包：$packPackageName")
      val catalog = scanner.loadPackCatalogIcons(info.packageName, info.label)
      require(catalog.isNotEmpty()) { "该图标包未包含可提取的图标清单" }

      val packId = "pack_clone_${UUID.randomUUID().toString().take(8)}"
      val vaultDir = File(context.filesDir, "managed_packs/$packId").apply { mkdirs() }
      val workerCount = Runtime.getRuntime().availableProcessors().coerceIn(4, 8)
      val sem = Semaphore(workerCount)
      val seenStems = HashSet<String>(catalog.size)
      val cloneTasks = catalog.mapNotNull { item ->
        val drawableName = item.drawableName ?: return@mapNotNull null
        var safeStem = ExternalPackImporter.sanitizeFileStem(drawableName)
        var suffix = 1
        while (!seenStems.add(safeStem)) {
          safeStem = "${ExternalPackImporter.sanitizeFileStem(drawableName)}_$suffix"
          suffix++
        }
        Triple(item, drawableName, safeStem)
      }

      val iconEntities = coroutineScope {
        cloneTasks.map { (item, drawableName, safeStem) ->
          async(Dispatchers.IO) {
            sem.withPermit {
              val bmp = scanner.loadPackDrawableBitmap(info.packageName, drawableName, 256) ?: return@withPermit null
              val vHash = IconDeduplicationEngine.computeVisualSignatureFromBitmap(bmp)?.toCompactMetadata().orEmpty()
              val pngBytes = ByteArrayOutputStream().use { out ->
                bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
                bmp.recycle()
                out.toByteArray()
              }
              File(vaultDir, "$safeStem.png").writeBytes(pngBytes)
              val sha = CustomAssetMakerEngine.sha256Bytes(pngBytes)
              ManagedPackIconEntity(
                entryId = "${packId}_$safeStem",
                packId = packId,
                drawableName = drawableName,
                title = item.name,
                category = info.label,
                mappedPackagesJson = json.encodeToString(item.mappedPackages),
                imagePath = "managed_packs/$packId/$safeStem.png",
                sha256 = sha,
                isVector = false,
                visualHash = vHash,
                styleTag = "",
                sourcePackName = info.label,
                sourcePackId = "installed:${info.packageName}",
              )
            }
          }
        }.awaitAll().filterNotNull()
      }

      require(iconEntities.isNotEmpty()) { "未能提取出有效图标位图" }
      val now = System.currentTimeMillis()
      val entity = ManagedPackEntity(
        packId = packId,
        name = "${info.label} (本地副本)",
        packageName = info.packageName,
        sourceType = "CLONED_INSTALLED",
        iconCount = iconEntities.size,
        isEnabled = true,
        isPreferred = false,
        createdAtMillis = now,
        updatedAtMillis = now,
      )
      dao.upsertManagedPack(entity)
      iconEntities.chunked(1000).forEach { dao.upsertManagedIcons(it) }
      _catalogVersionFlow.update { it + 1 }
      syncAndAutoAdaptApps(forceResetAuto = false)
      entity
    }
  }

  suspend fun mergeManagedPacks(
    selectedPackIds: List<String>,
    mergedName: String,
    deduplicateByHash: Boolean = true,
    keepOnlyMapped: Boolean = true,
    pruneUnmatched: Boolean = false,
    disableSourcePacks: Boolean = true,
    deleteSourcePacks: Boolean = false,
    setAsPreferred: Boolean = true,
    enforceSingleIconPerApp: Boolean = false,
  ): Result<ManagedPackEntity> = withContext(Dispatchers.IO) {
    runCatching {
      require(selectedPackIds.size >= 2) { "请至少选择 2 个图标包进行优先级合并" }
      val resolvedRoomPackIds = mutableListOf<String>()
      for (id in selectedPackIds) {
        if (id.startsWith("installed:")) {
          val pkg = id.removePrefix("installed:")
          val cloned = cloneInstalledPackToManaged(pkg).getOrThrow()
          resolvedRoomPackIds += cloned.packId
        } else {
          resolvedRoomPackIds += id
        }
      }

      val installedMappings = dao.getAllAppMappingsSnapshot()
      val installedAppPkgs = installedMappings.map { it.packageName }.toSet()
      val labelToPkg = HashMap<String, String>()
      val simpleNameToPkg = HashMap<String, String>()
      for (m in installedMappings) {
        val cleanLabel = m.appLabel.lowercase(Locale.ROOT).trim()
        if (cleanLabel.isNotBlank()) {
          labelToPkg[cleanLabel] = m.packageName
        }
        val cleanSimple = m.packageName.substringAfterLast('.').lowercase(Locale.ROOT)
        if (cleanSimple.isNotBlank()) {
          simpleNameToPkg[cleanSimple] = m.packageName
        }
      }

      // Collect all source icons in priority order + pack category metadata
      val prefs = settings.preferencesFlow.first()
      val srcPackById = resolvedRoomPackIds.mapNotNull { dao.getManagedPack(it) }.associateBy { it.packId }
      val allSrcIcons = resolvedRoomPackIds.map { id -> id to dao.getIconsForPack(id) }

      // Cross-pack mapping aggregation:
      // Map sha256 -> package mappings, and drawableName -> package mappings
      val globalHashToPkgs = HashMap<String, MutableSet<String>>()
      val globalHashToBestTitle = HashMap<String, String>()
      val globalNameToPkgs = HashMap<String, MutableSet<String>>()
      val globalNameToBestTitle = HashMap<String, String>()

      for ((_, icons) in allSrcIcons) {
        for (icon in icons) {
          val pkgs = parseMappedPackagesFast(icon.mappedPackagesJson)
          val resolvedPkgs = pkgs.toMutableSet()

          if (resolvedPkgs.isEmpty()) {
            val titleKey = icon.title.lowercase(Locale.ROOT).trim()
            labelToPkg[titleKey]?.let { resolvedPkgs.add(it) }
            val norm = icon.drawableName.lowercase(Locale.ROOT)
            val dotted = norm.replace('_', '.')
            if (installedAppPkgs.contains(dotted)) {
              resolvedPkgs.add(dotted)
            } else {
              simpleNameToPkg[norm]?.let { resolvedPkgs.add(it) }
            }
          }

          if (resolvedPkgs.isNotEmpty()) {
            if (icon.sha256.isNotEmpty()) {
              globalHashToPkgs.getOrPut(icon.sha256) { mutableSetOf() }.addAll(resolvedPkgs)
            }
            globalNameToPkgs.getOrPut(icon.drawableName.lowercase(Locale.ROOT)) { mutableSetOf() }.addAll(resolvedPkgs)
          }

          val isGeneric = icon.title.startsWith("icon", ignoreCase = true) ||
            (icon.title.any { it.isDigit() } && icon.title.length > 8)
          if (!isGeneric && icon.title.isNotBlank()) {
            if (icon.sha256.isNotEmpty() && !globalHashToBestTitle.containsKey(icon.sha256)) {
              globalHashToBestTitle[icon.sha256] = icon.title
            }
            if (!globalNameToBestTitle.containsKey(icon.drawableName.lowercase(Locale.ROOT))) {
              globalNameToBestTitle[icon.drawableName.lowercase(Locale.ROOT)] = icon.title
            }
          }
        }
      }

      // Reuse persisted pHash metadata first; compute in parallel only for legacy icons lacking visualHash
      val visualSigByEntryId: Map<String, IconDeduplicationEngine.VisualSignature> = if (deduplicateByHash) {
        val sem = Semaphore(Runtime.getRuntime().availableProcessors().coerceIn(4, 8))
        val uniqueIcons = allSrcIcons.flatMap { it.second }
        coroutineScope {
          uniqueIcons.map { icon ->
            async(Dispatchers.Default) {
              val cached = IconDeduplicationEngine.VisualSignature.fromCompactMetadata(icon.visualHash)
              if (cached != null) return@async icon.entryId to cached
              val path = icon.imagePath ?: return@async null
              sem.withPermit {
                val sig = IconDeduplicationEngine.computeVisualSignature(File(context.filesDir, path))
                if (sig != null) icon.entryId to sig else null
              }
            }
          }.awaitAll().filterNotNull().toMap()
        }
      } else {
        emptyMap()
      }

      val newPackId = "pack_merged_${UUID.randomUUID().toString().take(8)}"
      val vaultDir = File(context.filesDir, "managed_packs/$newPackId").apply { mkdirs() }
      val cleanName = mergedName.trim().ifEmpty { "整合图标包" }
      val cleanSlug = cleanName.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9]"), "").ifEmpty { "merged" }.take(14)

      val seenHashes = HashMap<String, ManagedPackIconEntity>()
      val seenVisualBuckets = HashMap<Int, MutableList<Pair<IconDeduplicationEngine.VisualSignature, ManagedPackIconEntity>>>()
      val seenPackages = HashSet<String>()
      val usedStems = HashSet<String>()
      val mergedIcons = mutableListOf<ManagedPackIconEntity>()
      val entryIndexById = HashMap<String, Int>()
      val pendingCopies = mutableListOf<Pair<File, File>>()

      for ((_, icons) in allSrcIcons) {
        for (icon in icons) {
          val directMapped = parseMappedPackagesFast(icon.mappedPackagesJson).toMutableSet()

          // Inherit package mappings from identical icons (SHA-256) or same drawable name in other packs
          if (icon.sha256.isNotEmpty()) {
            globalHashToPkgs[icon.sha256]?.let { directMapped.addAll(it) }
          }
          globalNameToPkgs[icon.drawableName.lowercase(Locale.ROOT)]?.let { directMapped.addAll(it) }
          labelToPkg[icon.title.lowercase(Locale.ROOT).trim()]?.let { directMapped.add(it) }

          // 1. Exact SHA-256 duplicate merge
          if (deduplicateByHash && icon.sha256.isNotEmpty() && seenHashes.containsKey(icon.sha256)) {
            val stub = seenHashes[icon.sha256]!!
            val idx = entryIndexById[stub.entryId] ?: -1
            if (idx >= 0) {
              val current = mergedIcons[idx]
              val existingPkgs = parseMappedPackagesFast(current.mappedPackagesJson).toMutableSet()
              val newPkgs = if (enforceSingleIconPerApp) {
                directMapped.filter { seenPackages.add(it) }
              } else {
                directMapped.filter { !existingPkgs.contains(it) }
              }
              if (newPkgs.isNotEmpty()) {
                existingPkgs.addAll(newPkgs)
                val updatedExisting = current.copy(mappedPackagesJson = json.encodeToString(existingPkgs.toList()))
                seenHashes[icon.sha256] = updatedExisting
                mergedIcons[idx] = updatedExisting
              }
            }
            continue
          }

          // 2. Visual similarity duplicate merge (catches same icon across different resolutions / PNG recompression)
          val sig = visualSigByEntryId[icon.entryId]
          if (deduplicateByHash && sig != null) {
            val rBin = ((sig.centerRgb ushr 16) and 0xFF) ushr 5
            val gBin = ((sig.centerRgb ushr 8) and 0xFF) ushr 5
            val bBin = (sig.centerRgb and 0xFF) ushr 5
            var visualMatch: ManagedPackIconEntity? = null
            outer@ for (dr in -1..1) {
              val nr = rBin + dr
              if (nr !in 0..7) continue
              for (dg in -1..1) {
                val ng = gBin + dg
                if (ng !in 0..7) continue
                for (db in -1..1) {
                  val nb = bBin + db
                  if (nb !in 0..7) continue
                  val bucket = seenVisualBuckets[(nr shl 6) or (ng shl 3) or nb] ?: continue
                  for ((candSig, candEntity) in bucket) {
                    if (IconDeduplicationEngine.isVisuallySimilar(candSig, sig)) {
                      visualMatch = candEntity
                      break@outer
                    }
                  }
                }
              }
            }
            if (visualMatch != null) {
              val idx = entryIndexById[visualMatch.entryId] ?: -1
              if (idx >= 0) {
                val current = mergedIcons[idx]
                val existingPkgs = parseMappedPackagesFast(current.mappedPackagesJson).toMutableSet()
                val newPkgs = if (enforceSingleIconPerApp) {
                  directMapped.filter { seenPackages.add(it) }
                } else {
                  directMapped.filter { !existingPkgs.contains(it) }
                }
                if (newPkgs.isNotEmpty()) {
                  existingPkgs.addAll(newPkgs)
                  val updatedExisting = current.copy(mappedPackagesJson = json.encodeToString(existingPkgs.toList()))
                  if (updatedExisting.sha256.isNotEmpty()) {
                    seenHashes[updatedExisting.sha256] = updatedExisting
                  }
                  mergedIcons[idx] = updatedExisting
                }
              }
              continue
            }
          }

          val effectiveMapped = if (directMapped.isNotEmpty()) {
            if (enforceSingleIconPerApp) {
              directMapped.filter { seenPackages.add(it) }
            } else {
              directMapped.toList()
            }
          } else {
            emptyList()
          }

          // When enforceSingleIconPerApp is explicitly enabled, skip extra distinct icons for an already-covered package
          if (enforceSingleIconPerApp && directMapped.isNotEmpty() && effectiveMapped.isEmpty()) continue

          // If keepOnlyMapped is true, discard unmapped icons
          if (keepOnlyMapped && effectiveMapped.isEmpty()) continue

          // If pruneUnmatched is true, discard icons not installed on this device
          if (pruneUnmatched && effectiveMapped.none { installedAppPkgs.contains(it) }) continue

          val srcFile = icon.imagePath?.let { File(context.filesDir, it) }
          if (srcFile == null || !srcFile.exists()) continue

          var stem = ExternalPackImporter.sanitizeFileStem(icon.drawableName)
          var suffix = 1
          while (!usedStems.add(stem)) {
            stem = "${ExternalPackImporter.sanitizeFileStem(icon.drawableName)}_$suffix"
            suffix++
          }
          val destFile = File(vaultDir, "$stem.png")
          pendingCopies += srcFile to destFile

          val bestTitle = globalHashToBestTitle[icon.sha256]
            ?: globalNameToBestTitle[icon.drawableName.lowercase(Locale.ROOT)]
            ?: icon.title

          val originPackId = icon.sourcePackId.ifBlank { icon.packId }
          val originPackName = icon.sourcePackName.ifBlank { srcPackById[icon.packId]?.name ?: cleanName }
          val originStyleTag = icon.styleTag
            .ifBlank { prefs.packCategories[originPackId].orEmpty() }
            .ifBlank { prefs.packCategories[icon.packId].orEmpty() }
            .ifBlank { originPackName }

          val mergedIcon = ManagedPackIconEntity(
            entryId = "${newPackId}_$stem",
            packId = newPackId,
            drawableName = stem,
            title = bestTitle,
            category = cleanName,
            mappedPackagesJson = json.encodeToString(effectiveMapped),
            imagePath = "managed_packs/$newPackId/$stem.png",
            sha256 = icon.sha256,
            isVector = icon.isVector,
            visualHash = sig?.toCompactMetadata() ?: icon.visualHash,
            styleTag = originStyleTag,
            sourcePackName = originPackName,
            sourcePackId = originPackId,
          )

          if (icon.sha256.isNotEmpty()) {
            seenHashes[icon.sha256] = mergedIcon
          }
          if (sig != null) {
            val rBin = ((sig.centerRgb ushr 16) and 0xFF) ushr 5
            val gBin = ((sig.centerRgb ushr 8) and 0xFF) ushr 5
            val bBin = (sig.centerRgb and 0xFF) ushr 5
            seenVisualBuckets.getOrPut((rBin shl 6) or (gBin shl 3) or bBin) { mutableListOf() }
              .add(sig to mergedIcon)
          }
          entryIndexById[mergedIcon.entryId] = mergedIcons.size
          mergedIcons += mergedIcon
        }
      }

      require(mergedIcons.isNotEmpty()) { "合并后未留下有效图标（请检查是否开启了过度精简）" }

      // Copy icon PNGs in parallel across bounded IO workers
      val copySem = Semaphore(Runtime.getRuntime().availableProcessors().coerceIn(4, 8))
      coroutineScope {
        pendingCopies.map { (src, dest) ->
          async(Dispatchers.IO) {
            copySem.withPermit { src.copyTo(dest, overwrite = true) }
          }
        }.awaitAll()
      }

      val now = System.currentTimeMillis()
      val entity = ManagedPackEntity(
        packId = newPackId,
        name = cleanName,
        packageName = "com.crafticon.merged.$cleanSlug",
        sourceType = "MERGED_PACK",
        iconCount = mergedIcons.size,
        isEnabled = true,
        isPreferred = setAsPreferred,
        createdAtMillis = now,
        updatedAtMillis = now,
      )
      dao.upsertManagedPack(entity)
      mergedIcons.chunked(1000).forEach { dao.upsertManagedIcons(it) }

      if (deleteSourcePacks) {
        val deletedIds = mutableListOf<String>()
        for (id in selectedPackIds) {
          if (id.startsWith("installed:")) {
            val pkg = id.removePrefix("installed:")
            settings.setInstalledPackDisabled(pkg, true)
          } else {
            dao.deleteIconsForPack(id)
            dao.deleteManagedPack(id)
            runCatching { File(context.filesDir, "managed_packs/$id").deleteRecursively() }
            deletedIds += id
          }
        }
        if (deletedIds.isNotEmpty()) {
          settings.setPacksCategory(deletedIds, "")
        }
      } else if (disableSourcePacks) {
        for (id in selectedPackIds) {
          if (id.startsWith("installed:")) {
            val pkg = id.removePrefix("installed:")
            settings.setInstalledPackDisabled(pkg, true)
          } else {
            val p = dao.getManagedPack(id)
            if (p != null) {
              dao.upsertManagedPack(p.copy(isEnabled = false, isPreferred = false, updatedAtMillis = now))
            }
          }
        }
      }

      if (setAsPreferred) {
        settings.setPreferredIconSourcePack(entity.packageName)
        val currentProj = activeProjectFlow.first()
        dao.upsertProject(
          currentProj.copy(
            preferredPackSource = entity.packageName,
            updatedAtMillis = now,
          ).toEntity(),
        )
        val all = dao.getAllManagedPacks()
        for (p in all) {
          val isPref = (p.packId == newPackId)
          if (p.isPreferred != isPref) {
            dao.upsertManagedPack(p.copy(isPreferred = isPref, updatedAtMillis = now))
          }
        }
      }

      _catalogVersionFlow.update { it + 1 }
      syncAndAutoAdaptApps(
        forceResetAuto = setAsPreferred,
        preferredPackPackage = if (setAsPreferred) entity.packageName else null,
      )
      entity
    }
  }

  suspend fun togglePackEnabled(packId: String, enabled: Boolean) = withContext(Dispatchers.IO) {
    if (packId.startsWith("installed:")) {
      val pkg = packId.removePrefix("installed:")
      settings.setInstalledPackDisabled(pkg, !enabled)
    } else {
      val pack = dao.getManagedPack(packId) ?: return@withContext
      dao.upsertManagedPack(pack.copy(isEnabled = enabled, updatedAtMillis = System.currentTimeMillis()))
    }
    _catalogVersionFlow.update { it + 1 }
    syncAndAutoAdaptApps(forceResetAuto = false)
  }

  suspend fun setPackPreferred(packId: String, applyImmediately: Boolean = true) = withContext(Dispatchers.IO) {
    val targetPackageName: String?
    if (packId.startsWith("installed:")) {
      targetPackageName = packId.removePrefix("installed:")
      settings.setInstalledPackDisabled(targetPackageName, false)
      val all = dao.getAllManagedPacks()
      for (p in all) {
        if (p.isPreferred) {
          dao.upsertManagedPack(p.copy(isPreferred = false, updatedAtMillis = System.currentTimeMillis()))
        }
      }
    } else {
      val target = dao.getManagedPack(packId) ?: return@withContext
      targetPackageName = target.packageName
      val all = dao.getAllManagedPacks()
      for (p in all) {
        val pref = (p.packId == packId)
        val en = if (pref) true else p.isEnabled
        dao.upsertManagedPack(p.copy(isPreferred = pref, isEnabled = en, updatedAtMillis = System.currentTimeMillis()))
      }
    }

    if (!targetPackageName.isNullOrBlank()) {
      settings.setPreferredIconSourcePack(targetPackageName)
      val currentProj = activeProjectFlow.first()
      dao.upsertProject(
        currentProj.copy(
          preferredPackSource = targetPackageName,
          updatedAtMillis = System.currentTimeMillis(),
        ).toEntity(),
      )
    }
    syncAndAutoAdaptApps(
      forceResetAuto = applyImmediately,
      preferredPackPackage = targetPackageName,
    )
  }

  suspend fun deleteManagedPack(packId: String) = withContext(Dispatchers.IO) {
    if (packId.startsWith("installed:")) return@withContext
    dao.deleteIconsForPack(packId)
    dao.deleteManagedPack(packId)
    settings.setPacksCategory(listOf(packId), "")
    runCatching { File(context.filesDir, "managed_packs/$packId").deleteRecursively() }
    _catalogVersionFlow.update { it + 1 }
    syncAndAutoAdaptApps(forceResetAuto = false)
  }

  suspend fun pruneRedundantIconsInPack(packId: String): Int = withContext(Dispatchers.IO) {
    if (packId.startsWith("installed:")) return@withContext 0
    val icons = dao.getIconsForPack(packId)
    val mappings = dao.getAllAppMappingsSnapshot()
    val installedPkgs = mappings.map { it.packageName }.toSet()
    val toDelete = mutableListOf<String>()

    for (icon in icons) {
      val pkgs = parseMappedPackagesFast(icon.mappedPackagesJson)
      val hasMatch = pkgs.any { installedPkgs.contains(it) }
      if (!hasMatch) {
        toDelete += icon.entryId
        icon.imagePath?.let { path -> runCatching { File(context.filesDir, path).delete() } }
      }
    }
    toDelete.chunked(500).forEach { dao.deleteIconEntries(it) }
    val pack = dao.getManagedPack(packId)
    if (pack != null) {
      val remaining = dao.getIconsForPack(packId).size
      dao.upsertManagedPack(pack.copy(iconCount = remaining, updatedAtMillis = System.currentTimeMillis()))
    }
    _catalogVersionFlow.update { it + 1 }
    syncAndAutoAdaptApps(forceResetAuto = false)
    toDelete.size
  }

  suspend fun cleanUnmappedIconsInPack(packId: String): Int = withContext(Dispatchers.IO) {
    if (packId.startsWith("installed:")) return@withContext 0
    val icons = dao.getIconsForPack(packId)
    val toDelete = mutableListOf<String>()

    for (icon in icons) {
      val pkgs = parseMappedPackagesFast(icon.mappedPackagesJson)
      if (pkgs.isEmpty()) {
        toDelete += icon.entryId
        icon.imagePath?.let { path -> runCatching { File(context.filesDir, path).delete() } }
      }
    }
    toDelete.chunked(500).forEach { dao.deleteIconEntries(it) }
    val pack = dao.getManagedPack(packId)
    if (pack != null) {
      val remaining = dao.getIconsForPack(packId).size
      dao.upsertManagedPack(pack.copy(iconCount = remaining, updatedAtMillis = System.currentTimeMillis()))
    }
    _catalogVersionFlow.update { it + 1 }
    syncAndAutoAdaptApps(forceResetAuto = false)
    toDelete.size
  }

  suspend fun autoAssociateUnmappedIconsInPack(packId: String): Int = withContext(Dispatchers.IO) {
    if (packId.startsWith("installed:")) return@withContext 0
    val icons = dao.getIconsForPack(packId)
    val unmapped = icons.filter { icon -> parseMappedPackagesFast(icon.mappedPackagesJson).isEmpty() }
    if (unmapped.isEmpty()) return@withContext 0

    val installedMappings = dao.getAllAppMappingsSnapshot()
    val installedAppPkgs = installedMappings.map { it.packageName }.toSet()
    val labelToPkg = HashMap<String, String>()
    val simpleNameToPkg = HashMap<String, String>()
    for (m in installedMappings) {
      val cleanLabel = m.appLabel.lowercase(Locale.ROOT).trim()
      if (cleanLabel.isNotBlank()) labelToPkg[cleanLabel] = m.packageName
      val cleanSimple = m.packageName.substringAfterLast('.').lowercase(Locale.ROOT)
      if (cleanSimple.isNotBlank()) simpleNameToPkg[cleanSimple] = m.packageName
    }

    val otherPacks = dao.getAllManagedPacks().filter { it.packId != packId }
    val sha256ToPkgs = HashMap<String, MutableSet<String>>()
    val nameToPkgs = HashMap<String, MutableSet<String>>()
    for (op in otherPacks) {
      for (oi in dao.getIconsForPack(op.packId)) {
        val pkgs = parseMappedPackagesFast(oi.mappedPackagesJson)
        if (pkgs.isNotEmpty()) {
          if (oi.sha256.isNotEmpty()) sha256ToPkgs.getOrPut(oi.sha256) { mutableSetOf() }.addAll(pkgs)
          nameToPkgs.getOrPut(oi.drawableName.lowercase(Locale.ROOT)) { mutableSetOf() }.addAll(pkgs)
        }
      }
    }

    val updated = mutableListOf<ManagedPackIconEntity>()
    for (icon in unmapped) {
      val candidates = mutableSetOf<String>()
      if (icon.sha256.isNotEmpty()) {
        sha256ToPkgs[icon.sha256]?.let { candidates.addAll(it) }
      }
      nameToPkgs[icon.drawableName.lowercase(Locale.ROOT)]?.let { candidates.addAll(it) }
      labelToPkg[icon.title.lowercase(Locale.ROOT).trim()]?.let { candidates.add(it) }
      val norm = icon.drawableName.lowercase(Locale.ROOT)
      val dotted = norm.replace('_', '.')
      if (installedAppPkgs.contains(dotted)) {
        candidates.add(dotted)
      } else {
        simpleNameToPkg[norm]?.let { candidates.add(it) }
      }

      if (candidates.isNotEmpty()) {
        updated += icon.copy(mappedPackagesJson = json.encodeToString(candidates.toList()))
      }
    }

    if (updated.isNotEmpty()) {
      updated.chunked(1000).forEach { dao.upsertManagedIcons(it) }
      _catalogVersionFlow.update { it + 1 }
      syncAndAutoAdaptApps(forceResetAuto = false)
    }
    updated.size
  }

  suspend fun diagnoseUnmappedIcons(packId: String? = null): List<UnmappedIconDiagnosticItem> = withContext(Dispatchers.Default) {
    val allPacks = dao.getAllManagedPacks()
    val targetPacks = if (packId != null && !packId.startsWith("installed:")) {
      allPacks.filter { it.packId == packId }
    } else {
      allPacks.filter { it.isEnabled }
    }

    val unmappedInputs = mutableListOf<UnmappedIconDiagnosticsEngine.UnmappedInputIcon>()
    val sha256ToPkgs = HashMap<String, MutableSet<String>>()
    val otherPackDrawableToPkgs = HashMap<String, MutableSet<String>>()

    for (p in allPacks) {
      val packIcons = dao.getIconsForPack(p.packId)
      val isTarget = targetPacks.any { it.packId == p.packId }
      for (icon in packIcons) {
        val pkgs = parseMappedPackagesFast(icon.mappedPackagesJson)
        if (pkgs.isNotEmpty()) {
          if (icon.sha256.isNotEmpty()) {
            sha256ToPkgs.getOrPut(icon.sha256) { mutableSetOf() }.addAll(pkgs)
          }
          otherPackDrawableToPkgs.getOrPut(icon.drawableName.lowercase(Locale.ROOT)) { mutableSetOf() }.addAll(pkgs)
        } else if (isTarget) {
          unmappedInputs += UnmappedIconDiagnosticsEngine.UnmappedInputIcon(
            entryId = icon.entryId,
            packId = p.packId,
            packName = p.name,
            packPackageName = p.packageName,
            drawableName = icon.drawableName,
            title = icon.title,
            imagePath = icon.imagePath,
            sha256 = icon.sha256,
          )
        }
      }
    }

    if (unmappedInputs.isEmpty()) return@withContext emptyList()

    val installedDrawableToPkgs = HashMap<String, MutableSet<String>>()
    for (snap in installedPackSnapshotsFlow.value) {
      for (entry in snap.filterEntries) {
        val dKey = entry.drawableName.lowercase(Locale.ROOT)
        if (dKey.isNotBlank() && entry.targetPackage.isNotBlank()) {
          installedDrawableToPkgs.getOrPut(dKey) { mutableSetOf() }.add(entry.targetPackage)
        }
      }
    }

    val installedApps = dao.getAllAppMappingsSnapshot().map { m ->
      UnmappedIconDiagnosticsEngine.InstalledAppRef(
        packageName = m.packageName,
        appLabel = m.appLabel,
        pinyinKey = m.pinyinKey,
      )
    }

    UnmappedIconDiagnosticsEngine.diagnose(
      unmappedIcons = unmappedInputs,
      installedApps = installedApps,
      sha256ToPkgs = sha256ToPkgs,
      installedDrawableToPkgs = installedDrawableToPkgs,
      otherPackDrawableToPkgs = otherPackDrawableToPkgs,
    )
  }

  suspend fun applyDiagnosticBindings(
    bindings: List<Triple<String, String, String>>, // (entryId, packId, targetPackageName)
  ): Int = withContext(Dispatchers.IO) {
    if (bindings.isEmpty()) return@withContext 0
    val byPack = bindings.groupBy { it.second }
    val updatedEntities = mutableListOf<ManagedPackIconEntity>()

    for ((packId, list) in byPack) {
      val iconMap = dao.getIconsForPack(packId).associateBy { it.entryId }
      for ((entryId, _, targetPkgRaw) in list) {
        val cleanPkg = targetPkgRaw.trim()
        if (cleanPkg.isEmpty()) continue
        val target = iconMap[entryId] ?: continue
        val existingPkgs = parseMappedPackagesFast(target.mappedPackagesJson).toMutableList()
        if (!existingPkgs.contains(cleanPkg)) {
          existingPkgs.add(0, cleanPkg)
        }
        updatedEntities += target.copy(mappedPackagesJson = json.encodeToString(existingPkgs))
      }
    }

    if (updatedEntities.isNotEmpty()) {
      updatedEntities.chunked(500).forEach { dao.upsertManagedIcons(it) }
      _catalogVersionFlow.update { it + 1 }
      syncAndAutoAdaptApps(forceResetAuto = false)
    }
    updatedEntities.size
  }

  suspend fun deleteDiagnosticEntries(
    entries: List<Pair<String, String>>, // (entryId, packId)
  ): Int = withContext(Dispatchers.IO) {
    if (entries.isEmpty()) return@withContext 0
    val byPack = entries.groupBy({ it.second }, { it.first })
    var deletedTotal = 0
    val now = System.currentTimeMillis()

    for ((packId, entryIds) in byPack) {
      val idSet = entryIds.toSet()
      val icons = dao.getIconsForPack(packId)
      val toDelete = icons.filter { idSet.contains(it.entryId) }
      if (toDelete.isEmpty()) continue

      for (icon in toDelete) {
        icon.imagePath?.let { path -> runCatching { File(context.filesDir, path).delete() } }
      }
      toDelete.map { it.entryId }.chunked(500).forEach { dao.deleteIconEntries(it) }
      deletedTotal += toDelete.size

      val pack = dao.getManagedPack(packId)
      if (pack != null) {
        val remaining = dao.getIconsForPack(packId).size
        dao.upsertManagedPack(pack.copy(iconCount = remaining, updatedAtMillis = now))
      }
    }

    if (deletedTotal > 0) {
      _catalogVersionFlow.update { it + 1 }
      syncAndAutoAdaptApps(forceResetAuto = false)
    }
    deletedTotal
  }

  fun observeIconsForPack(packId: String): Flow<List<ManagedPackIconEntity>> = dao.observeIconsForPack(packId)

  private suspend fun unbindPackageFromOtherIconsInPack(
    packId: String,
    targetPackageName: String,
    keepEntryId: String,
  ) {
    if (targetPackageName.isBlank()) return
    val candidates = dao.findIconsContainingPackage(packId, targetPackageName)
    val updates = mutableListOf<ManagedPackIconEntity>()
    for (other in candidates) {
      if (other.entryId == keepEntryId) continue
      val pkgs = parseMappedPackagesFast(other.mappedPackagesJson)
      if (pkgs.contains(targetPackageName)) {
        val nextPkgs = pkgs.filterNot { it == targetPackageName }
        updates += other.copy(mappedPackagesJson = json.encodeToString(nextPkgs))
      }
    }
    if (updates.isNotEmpty()) {
      updates.chunked(500).forEach { dao.upsertManagedIcons(it) }
    }
  }

  suspend fun remapPackIconTarget(
    entryId: String,
    packId: String,
    targetPackageName: String,
    replaceExistingInSamePack: Boolean = false,
  ) = withContext(Dispatchers.IO) {
    val target = dao.getIconEntryById(entryId) ?: return@withContext
    val cleanPkg = targetPackageName.trim()
    if (cleanPkg.isNotEmpty() && replaceExistingInSamePack) {
      unbindPackageFromOtherIconsInPack(packId, cleanPkg, keepEntryId = entryId)
    }
    val existingPkgs = parseMappedPackagesFast(target.mappedPackagesJson).toMutableList()
    if (cleanPkg.isNotEmpty() && !existingPkgs.contains(cleanPkg)) {
      existingPkgs.add(0, cleanPkg)
    }
    dao.upsertManagedIcons(
      listOf(
        target.copy(mappedPackagesJson = json.encodeToString(existingPkgs)),
      ),
    )
    _catalogVersionFlow.update { it + 1 }
    syncAndAutoAdaptApps(forceResetAuto = false)
  }

  suspend fun deletePackIconEntry(entryId: String, packId: String) = withContext(Dispatchers.IO) {
    val existing = dao.getIconEntryById(entryId)
    existing?.imagePath?.let { path ->
      runCatching { File(context.filesDir, path).delete() }
    }
    dao.deleteIconEntry(entryId)
    val pack = dao.getManagedPack(packId)
    if (pack != null) {
      val remaining = dao.getIconsForPack(packId).size
      dao.upsertManagedPack(pack.copy(iconCount = remaining, updatedAtMillis = System.currentTimeMillis()))
    }
    _catalogVersionFlow.update { it + 1 }
    syncAndAutoAdaptApps(forceResetAuto = false)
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
      val vaultDir = File(context.filesDir, "managed_packs/pack_custom_studio").apply { mkdirs() }
      val fileName = "$assetId.png"
      File(vaultDir, fileName).writeBytes(pngBytes)

      saveCustomIconToStudioPack(
        entryId = assetId,
        drawableName = assetId,
        title = "字标·$text",
        imagePath = "managed_packs/pack_custom_studio/$fileName",
        sha256 = sha,
        bindPackage = bindPackage,
      )
      assetId
    }
  }

  suspend fun createCustomPhotoIcon(
    uri: Uri,
    title: String,
    bindPackage: String?,
  ): Result<String> = withContext(Dispatchers.IO) {
    runCatching {
      val rawBmp = context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) }
        ?: error("无法读取所选图片")
      val pngBytes = try {
        CustomAssetMakerEngine.processPhotoBitmap(rawBmp, 256)
      } finally {
        rawBmp.recycle()
      }
      val sha = CustomAssetMakerEngine.sha256Bytes(pngBytes)
      val assetId = "custom_photo_${sha.take(12)}"
      val vaultDir = File(context.filesDir, "managed_packs/pack_custom_studio").apply { mkdirs() }
      val fileName = "$assetId.png"
      File(vaultDir, fileName).writeBytes(pngBytes)

      saveCustomIconToStudioPack(
        entryId = assetId,
        drawableName = assetId,
        title = title.trim().ifEmpty { "相册图标" },
        imagePath = "managed_packs/pack_custom_studio/$fileName",
        sha256 = sha,
        bindPackage = bindPackage,
      )
      assetId
    }
  }

  private suspend fun saveCustomIconToStudioPack(
    entryId: String,
    drawableName: String,
    title: String,
    imagePath: String,
    sha256: String,
    bindPackage: String?,
  ) {
    val packId = "pack_custom_studio"
    val now = System.currentTimeMillis()
    val mapped = if (!bindPackage.isNullOrBlank()) listOf(bindPackage) else emptyList()
    val vHash = IconDeduplicationEngine.computeVisualHashMetadata(File(context.filesDir, imagePath))
    dao.upsertManagedIcons(
      listOf(
        ManagedPackIconEntity(
          entryId = entryId,
          packId = packId,
          drawableName = drawableName,
          title = title,
          category = "工坊自制图标",
          mappedPackagesJson = json.encodeToString(mapped),
          imagePath = imagePath,
          sha256 = sha256,
          isVector = false,
          visualHash = vHash,
          styleTag = "工坊自制",
          sourcePackName = "工坊自制图标",
          sourcePackId = packId,
        ),
      ),
    )
    val existingPack = dao.getManagedPack(packId)
    val count = dao.getIconsForPack(packId).size
    dao.upsertManagedPack(
      ManagedPackEntity(
        packId = packId,
        name = "工坊自制图标",
        packageName = "com.crafticon.custom.studio",
        sourceType = "CUSTOM_STUDIO",
        iconCount = count,
        isEnabled = true,
        isPreferred = existingPack?.isPreferred ?: false,
        createdAtMillis = existingPack?.createdAtMillis ?: now,
        updatedAtMillis = now,
      ),
    )
    _catalogVersionFlow.update { it + 1 }
    if (!bindPackage.isNullOrBlank()) {
      attachImportedPackIconToApp(
        packageName = bindPackage,
        packName = "工坊自制图标",
        packPackageName = "com.crafticon.custom.studio",
        drawableName = drawableName,
        imagePath = imagePath,
      )
    } else {
      syncAndAutoAdaptApps(forceResetAuto = false)
    }
  }

  private fun parseMappedPackagesFast(raw: String): List<String> {
    if (raw.isBlank() || raw == "[]") return emptyList()
    return runCatching { json.decodeFromString<List<String>>(raw) }.getOrDefault(emptyList())
  }

  suspend fun setPacksCategory(packIds: List<String>, categoryTag: String) = withContext(Dispatchers.IO) {
    settings.setPacksCategory(packIds, categoryTag)
  }

  suspend fun setPacksEnabledBatch(packIds: List<String>, enabled: Boolean) = withContext(Dispatchers.IO) {
    val now = System.currentTimeMillis()
    for (packId in packIds) {
      if (packId.startsWith("installed:")) {
        settings.setInstalledPackDisabled(packId.removePrefix("installed:"), !enabled)
      } else {
        val pack = dao.getManagedPack(packId)
        if (pack != null && pack.isEnabled != enabled) {
          dao.upsertManagedPack(pack.copy(isEnabled = enabled, updatedAtMillis = now))
        }
      }
    }
    _catalogVersionFlow.update { it + 1 }
    syncAndAutoAdaptApps(forceResetAuto = false)
  }

  suspend fun deleteManagedPacksBatch(packIds: List<String>): Int = withContext(Dispatchers.IO) {
    var deleted = 0
    val removedIds = mutableListOf<String>()
    for (packId in packIds) {
      if (packId.startsWith("installed:")) continue
      dao.deleteIconsForPack(packId)
      dao.deleteManagedPack(packId)
      runCatching { File(context.filesDir, "managed_packs/$packId").deleteRecursively() }
      removedIds += packId
      deleted++
    }
    if (deleted > 0) {
      settings.setPacksCategory(removedIds, "")
      _catalogVersionFlow.update { it + 1 }
      syncAndAutoAdaptApps(forceResetAuto = false)
    }
    deleted
  }

  suspend fun scanDuplicateIcons(
    packId: String? = null,
    includeSameAppMultiple: Boolean = false,
  ): List<DuplicateIconGroup> = withContext(Dispatchers.Default) {
    val allPacks = dao.getAllManagedPacks()
    val targetPacks = if (packId != null && !packId.startsWith("installed:")) {
      allPacks.filter { it.packId == packId }
    } else {
      allPacks.filter { it.isEnabled }
    }
    if (targetPacks.isEmpty()) return@withContext emptyList()

    val prefs = settings.preferencesFlow.first()
    val appLabelsByPkg = dao.getAllAppMappingsSnapshot().associate { it.packageName to it.appLabel }
    val sem = Semaphore(Runtime.getRuntime().availableProcessors().coerceIn(4, 8))

    val rawEntries = targetPacks.flatMap { pack ->
      dao.getIconsForPack(pack.packId).map { icon -> pack to icon }
    }

    val backfillUpdates = java.util.concurrent.ConcurrentLinkedQueue<ManagedPackIconEntity>()
    val inputs = coroutineScope {
      rawEntries.map { (pack, icon) ->
        async(Dispatchers.Default) {
          val mapped = parseMappedPackagesFast(icon.mappedPackagesJson)
          val cachedSig = IconDeduplicationEngine.VisualSignature.fromCompactMetadata(icon.visualHash)
          val sig = cachedSig ?: icon.imagePath?.let { path ->
            sem.withPermit {
              IconDeduplicationEngine.computeVisualSignature(File(context.filesDir, path))
            }
          }?.also { computed ->
            backfillUpdates.add(icon.copy(visualHash = computed.toCompactMetadata()))
          }
          val resolvedStyleTag = icon.styleTag
            .ifBlank { prefs.packCategories[icon.sourcePackId].orEmpty() }
            .ifBlank { prefs.packCategories[pack.packId].orEmpty() }
          val resolvedSourcePackName = icon.sourcePackName.ifBlank { pack.name }
          IconDeduplicationEngine.IconDedupInput(
            entryId = icon.entryId,
            packId = pack.packId,
            packName = pack.name,
            drawableName = icon.drawableName,
            title = icon.title,
            imagePath = icon.imagePath,
            sha256 = icon.sha256,
            mappedPackages = mapped,
            isPreferredPack = pack.isPreferred,
            visualSignature = sig,
            widthPx = sig?.width ?: 0,
            heightPx = sig?.height ?: 0,
            styleTag = resolvedStyleTag,
            sourcePackName = resolvedSourcePackName,
          )
        }
      }.awaitAll()
    }

    if (backfillUpdates.isNotEmpty()) {
      withContext(Dispatchers.IO) {
        backfillUpdates.toList().chunked(500).forEach { dao.upsertManagedIcons(it) }
      }
    }

    IconDeduplicationEngine.findDuplicateGroups(
      inputs = inputs,
      appLabelsByPkg = appLabelsByPkg,
      includeSameAppMultiple = includeSameAppMultiple,
    )
  }

  suspend fun executeDuplicateCleanup(
    groups: List<DuplicateIconGroup>,
    selectedRemoveEntryIds: Set<String>,
  ): Int = withContext(Dispatchers.IO) {
    if (groups.isEmpty() || selectedRemoveEntryIds.isEmpty()) return@withContext 0

    val iconsByPackCache = HashMap<String, MutableMap<String, ManagedPackIconEntity>>()
    suspend fun getPackIconMap(packId: String): MutableMap<String, ManagedPackIconEntity> {
      return iconsByPackCache.getOrPut(packId) {
        dao.getIconsForPack(packId).associateBy { it.entryId }.toMutableMap()
      }
    }

    val touchedPrimaries = mutableListOf<ManagedPackIconEntity>()
    val entriesToDelete = mutableListOf<Pair<String, String>>() // (entryId, packId)
    val alreadyScheduledDelete = HashSet<String>()

    for (group in groups) {
      val primaryMap = getPackIconMap(group.primary.packId)
      val primaryEntity = primaryMap[group.primary.entryId]
      val primaryPkgs = primaryEntity?.let { parseMappedPackagesFast(it.mappedPackagesJson).toMutableSet() } ?: mutableSetOf()
      var primaryModified = false

      for (dup in group.duplicates) {
        if (!selectedRemoveEntryIds.contains(dup.entryId)) continue
        if (!alreadyScheduledDelete.add(dup.entryId)) continue

        // Merge any distinct package bindings onto primary when collapsing visual/exact duplicates
        if (group.reason != DuplicateReason.SAME_APP_MULTIPLE && primaryEntity != null) {
          for (pkg in dup.mappedPackages) {
            if (primaryPkgs.add(pkg)) {
              primaryModified = true
            }
          }
        }
        entriesToDelete += dup.entryId to dup.packId
      }

      if (primaryModified && primaryEntity != null) {
        val updated = primaryEntity.copy(mappedPackagesJson = json.encodeToString(primaryPkgs.toList()))
        primaryMap[updated.entryId] = updated
        touchedPrimaries += updated
      }
    }

    if (touchedPrimaries.isNotEmpty()) {
      touchedPrimaries.chunked(500).forEach { dao.upsertManagedIcons(it) }
    }

    if (entriesToDelete.isNotEmpty()) {
      val byPack = entriesToDelete.groupBy({ it.second }, { it.first })
      val now = System.currentTimeMillis()
      for ((packId, ids) in byPack) {
        val iconMap = getPackIconMap(packId)
        for (id in ids) {
          iconMap[id]?.imagePath?.let { path -> runCatching { File(context.filesDir, path).delete() } }
        }
        ids.chunked(500).forEach { dao.deleteIconEntries(it) }
        val pack = dao.getManagedPack(packId)
        if (pack != null) {
          val remaining = dao.getIconsForPack(packId).size
          dao.upsertManagedPack(pack.copy(iconCount = remaining, updatedAtMillis = now))
        }
      }
      _catalogVersionFlow.update { it + 1 }
      syncAndAutoAdaptApps(forceResetAuto = false)
    }

    entriesToDelete.size
  }

  suspend fun loadCatalogIconsForPackIds(packIds: List<String>?): List<CatalogIconItem> = withContext(Dispatchers.IO) {
    val result = mutableListOf<CatalogIconItem>()
    val appLabelsByPkg = dao.getAllAppMappingsSnapshot().associate { it.packageName to it.appLabel }
    val selectedSet = packIds?.toSet()

    val managedPacks = dao.getAllManagedPacks().filter { pack ->
      if (selectedSet != null && selectedSet.isNotEmpty()) selectedSet.contains(pack.packId) else pack.isEnabled
    }
    for (pack in managedPacks) {
      val icons = dao.getIconsForPack(pack.packId)
      for (icon in icons) {
        val mapped = parseMappedPackagesFast(icon.mappedPackagesJson)
        val matchedLabels = mapped.mapNotNull { appLabelsByPkg[it] }.joinToString(" ")
        val searchLabel = listOf(icon.title, pack.name, matchedLabels).filter { it.isNotBlank() }.joinToString(" ")
        val searchPkg = (listOf(icon.drawableName) + mapped).joinToString(" ")
        result += CatalogIconItem(
          id = "impcat_${icon.entryId}",
          name = icon.title,
          category = pack.name,
          pinyinKey = PinyinSearchUtil.buildSearchKey(searchLabel, searchPkg),
          sourceType = IconSourceType.IMPORTED_PACK,
          sourceRef = "${pack.name}/${icon.drawableName}",
          packPackageName = pack.packageName,
          drawableName = icon.drawableName,
          imagePath = icon.imagePath,
          mappedPackages = mapped,
          sha256 = icon.sha256,
        )
      }
    }

    val prefs = settings.preferencesFlow.first()
    val installedPacks = scanner.scanInstalledIconPacks().filter { info ->
      val instId = "installed:${info.packageName}"
      if (selectedSet != null && selectedSet.isNotEmpty()) selectedSet.contains(instId)
      else !prefs.disabledInstalledPacks.contains(info.packageName)
    }
    for (pack in installedPacks) {
      val catalog = scanner.loadPackCatalogIcons(pack.packageName, pack.label)
      result.addAll(catalog)
    }
    result
  }

  suspend fun quickAssociateCatalogItemToApp(
    item: CatalogIconItem,
    targetPackageName: String,
    setAsActive: Boolean = true,
    replaceExistingInSamePack: Boolean = false,
  ) = withContext(Dispatchers.IO) {
    val cleanPkg = targetPackageName.trim()
    if (cleanPkg.isEmpty()) return@withContext

    when (item.sourceType) {
      IconSourceType.IMPORTED_PACK -> {
        val entryId = item.id.removePrefix("impcat_")
        val matchedEntity = dao.getIconEntryById(entryId)
        val matchedPack = matchedEntity?.let { dao.getManagedPack(it.packId) }
        if (matchedEntity != null && matchedPack != null) {
          if (replaceExistingInSamePack) {
            unbindPackageFromOtherIconsInPack(matchedPack.packId, cleanPkg, keepEntryId = matchedEntity.entryId)
          }
          val existingPkgs = parseMappedPackagesFast(matchedEntity.mappedPackagesJson).toMutableList()
          if (!existingPkgs.contains(cleanPkg)) {
            existingPkgs.add(0, cleanPkg)
            dao.upsertManagedIcons(listOf(matchedEntity.copy(mappedPackagesJson = json.encodeToString(existingPkgs))))
          }
          if (setAsActive) {
            attachImportedPackIconToApp(
              packageName = cleanPkg,
              packName = matchedPack.name,
              packPackageName = matchedPack.packageName,
              drawableName = matchedEntity.drawableName,
              imagePath = matchedEntity.imagePath.orEmpty(),
              sha256 = matchedEntity.sha256,
            )
          }
          _catalogVersionFlow.update { it + 1 }
        }
      }
      IconSourceType.INSTALLED_PACK -> {
        attachPackIconToApp(
          packageName = cleanPkg,
          packPackageName = item.packPackageName.orEmpty(),
          packLabel = item.category,
          drawableName = item.drawableName.orEmpty(),
        )
      }
      IconSourceType.VECTOR_CUSTOM, IconSourceType.BUILTIN_GLYPH -> {
        attachVectorToApp(
          packageName = cleanPkg,
          vectorAssetId = item.id,
          title = item.name,
          sourceType = item.sourceType,
        )
      }
      else -> Unit
    }
  }

  suspend fun batchBindEntriesToApp(
    entries: List<Pair<String, String>>, // (entryId, packId)
    targetPackageName: String,
    setFirstActive: Boolean = true,
  ): Int = withContext(Dispatchers.IO) {
    val cleanPkg = targetPackageName.trim()
    if (entries.isEmpty() || cleanPkg.isEmpty()) return@withContext 0
    val bindings = entries.map { (entryId, packId) -> Triple(entryId, packId, cleanPkg) }
    val count = applyDiagnosticBindings(bindings)
    if (setFirstActive) {
      val (firstEntryId, firstPackId) = entries.first()
      val pack = dao.getManagedPack(firstPackId)
      val icon = dao.getIconEntryById(firstEntryId)
      if (pack != null && icon != null) {
        attachImportedPackIconToApp(
          packageName = cleanPkg,
          packName = pack.name,
          packPackageName = pack.packageName,
          drawableName = icon.drawableName,
          imagePath = icon.imagePath.orEmpty(),
          sha256 = icon.sha256,
        )
      }
    }
    count
  }

  suspend fun importSharedImageUri(uri: Uri): Result<String> = withContext(Dispatchers.IO) {
    val fileName = resolveDisplayName(uri) ?: "分享图标_${System.currentTimeMillis()}"
    val cleanTitle = fileName.substringBeforeLast('.').ifBlank { "分享图标" }
    createCustomPhotoIcon(uri = uri, title = cleanTitle, bindPackage = null).map { cleanTitle }
  }

  suspend fun exportSingleManagedPackZip(
    packId: String,
    targetSafUri: Uri,
  ): Result<String> = withContext(Dispatchers.IO) {
    runCatching {
      val pack = dao.getManagedPack(packId) ?: error("未找到该图标包")
      val icons = dao.getIconsForPack(packId)
      require(icons.isNotEmpty()) { "该图标包暂无图标可导出" }

      val appMappingsByPkg = dao.getAllAppMappingsSnapshot().associateBy { it.packageName }
      val appFilterSb = StringBuilder("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<resources>\n")
      val drawableSb = StringBuilder("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<resources>\n  <version>1</version>\n")
      val ioBuf = ByteArray(16 * 1024)

      context.contentResolver.openOutputStream(targetSafUri)?.use { rawOut ->
        ZipOutputStream(rawOut.buffered(64 * 1024)).use { zos ->
          for (icon in icons) {
            val relPath = icon.imagePath ?: continue
            val srcFile = File(context.filesDir, relPath)
            if (!srcFile.exists()) continue

            val dName = ExternalPackImporter.sanitizeFileStem(icon.drawableName)
            zos.putNextEntry(ZipEntry("res/drawable-nodpi/$dName.png"))
            BufferedInputStream(FileInputStream(srcFile), 16 * 1024).use { input ->
              while (true) {
                val read = input.read(ioBuf)
                if (read <= 0) break
                zos.write(ioBuf, 0, read)
              }
            }
            zos.closeEntry()

            drawableSb.append("  <item drawable=\"$dName\" />\n")
            val pkgs = parseMappedPackagesFast(icon.mappedPackagesJson)
            for (pkg in pkgs) {
              val act = appMappingsByPkg[pkg]?.activityName?.takeIf { it.isNotBlank() } ?: "$pkg.MainActivity"
              appFilterSb.append("  <item component=\"ComponentInfo{$pkg/$act}\" drawable=\"$dName\" />\n")
            }
          }

          appFilterSb.append("</resources>\n")
          drawableSb.append("</resources>\n")

          zos.putNextEntry(ZipEntry("res/xml/appfilter.xml"))
          zos.write(appFilterSb.toString().toByteArray(StandardCharsets.UTF_8))
          zos.closeEntry()

          zos.putNextEntry(ZipEntry("res/xml/drawable.xml"))
          zos.write(drawableSb.toString().toByteArray(StandardCharsets.UTF_8))
          zos.closeEntry()
        }
      } ?: error("无法写入目标 ZIP 文件")

      resolveDisplayName(targetSafUri) ?: "${pack.name}.zip"
    }
  }
}

