package com.example.ui.viewmodel

import android.net.Uri
import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.repository.CraftIconRepository
import com.example.domain.model.AdaptationStatus
import com.example.domain.model.ApkBuildProgress
import com.example.domain.model.ApkBuildStage
import com.example.domain.model.IconPackProject
import com.example.domain.model.InstalledIconPackInfo
import com.example.domain.model.PackBuildSnapshot
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

@Immutable
data class MyPackExportUiState(
  val project: IconPackProject = IconPackProject(),
  val totalApps: Int = 0,
  val adaptedCount: Int = 0,
  val unadaptedCount: Int = 0,
  val overriddenCount: Int = 0,
  val deltaUpdatedCount: Int = 0,
  val previousBuiltCount: Int = 0,
  val buildSnapshot: PackBuildSnapshot = PackBuildSnapshot(),
  val bakeShadowOnExport: Boolean = true,
  val includeAlternateIconsOnExport: Boolean = true,
  val exportIconSizePx: Int = 288,
  val themeMode: String = "system",
  val installedIconPacks: List<InstalledIconPackInfo> = emptyList(),
  val buildProgress: ApkBuildProgress = ApkBuildProgress(),
  val cacheSizeKb: Long = 0L,
)

class MyPackExportViewModel(
  private val repository: CraftIconRepository,
) : ViewModel() {

  private val progressFlow = MutableStateFlow(ApkBuildProgress())
  private val installedPacksFlow = MutableStateFlow<List<InstalledIconPackInfo>>(emptyList())
  private val cacheSizeFlow = MutableStateFlow(0L)

  private val _events = MutableSharedFlow<String>(extraBufferCapacity = 4)
  val events: SharedFlow<String> = _events.asSharedFlow()

  val uiState: StateFlow<MyPackExportUiState> = combine(
    repository.activeProjectFlow,
    repository.appAdaptationsFlow,
    repository.buildSnapshotFlow,
    repository.preferencesFlow,
    combine(progressFlow, installedPacksFlow, cacheSizeFlow) { prog, packs, cacheKb ->
      Triple(prog, packs, cacheKb)
    },
  ) { project, apps, snapshot, prefs, (progress, packs, cacheKb) ->
    val adapted = apps.count { it.status != AdaptationStatus.UNADAPTED }
    val unadapted = apps.size - adapted
    val overridden = apps.count { it.status == AdaptationStatus.CUSTOM_OVERRIDDEN }

    // Count how many adapted apps were added or changed since last build snapshot
    val delta = if (snapshot.buildVersion == 0) {
      adapted
    } else {
      apps.count { entry ->
        if (entry.status == AdaptationStatus.UNADAPTED) return@count false
        val currentSig = "${entry.selectedCandidate?.candidateId.orEmpty()}_${entry.effectiveRecipe.recipeHash()}"
        snapshot.builtPackageSignatures[entry.packageName] != currentSig
      }
    }

    MyPackExportUiState(
      project = project,
      totalApps = apps.size,
      adaptedCount = adapted,
      unadaptedCount = unadapted,
      overriddenCount = overridden,
      deltaUpdatedCount = delta,
      previousBuiltCount = snapshot.builtPackageSignatures.size,
      buildSnapshot = snapshot,
      bakeShadowOnExport = prefs.bakeShadowOnExport,
      includeAlternateIconsOnExport = prefs.includeAlternateIconsOnExport,
      exportIconSizePx = prefs.exportIconSizePx,
      themeMode = prefs.themeMode,
      installedIconPacks = packs,
      buildProgress = progress,
      cacheSizeKb = cacheKb,
    )
  }.stateIn(
    scope = viewModelScope,
    started = SharingStarted.WhileSubscribed(5000),
    initialValue = MyPackExportUiState(),
  )

  init {
    refreshEnvironmentStats()
  }

  fun refreshEnvironmentStats() {
    viewModelScope.launch {
      installedPacksFlow.value = repository.scanInstalledIconPacks()
      cacheSizeFlow.value = repository.thumbnailCache.estimateDiskCacheBytes() / 1024L
    }
  }

  fun setBakeShadow(enabled: Boolean) {
    viewModelScope.launch {
      repository.setBakeShadowOnExport(enabled)
    }
  }

  fun setIncludeAlternateIcons(enabled: Boolean) {
    viewModelScope.launch {
      repository.setIncludeAlternateIconsOnExport(enabled)
    }
  }

  fun setExportSize(sizePx: Int) {
    viewModelScope.launch {
      repository.setExportIconSizePx(sizePx)
    }
  }

  fun setThemeMode(mode: String) {
    viewModelScope.launch {
      repository.setThemeMode(mode)
    }
  }

  fun updateProjectInfo(
    name: String,
    outputPackageName: String,
    versionName: String,
    preferredPackSource: String?,
  ) {
    viewModelScope.launch {
      repository.updateProjectMetadata(name, outputPackageName, versionName, preferredPackSource)
      _events.tryEmit("已保存图标包工程配置")
    }
  }

  fun regenerateAndUpdatePack() {
    if (progressFlow.value.stage != ApkBuildStage.IDLE &&
      progressFlow.value.stage != ApkBuildStage.SUCCESS &&
      progressFlow.value.stage != ApkBuildStage.ERROR
    ) return

    viewModelScope.launch {
      val snap = repository.regenerateAndSnapshotPack()
      cacheSizeFlow.value = repository.thumbnailCache.estimateDiskCacheBytes() / 1024L
      _events.tryEmit("已更新至 v${snap.buildVersion}，共 ${snap.builtPackageSignatures.size} 个适配图标")
    }
  }

  fun exportApk(targetSafUri: Uri? = null) {
    viewModelScope.launch {
      repository.buildAndExportApk(targetSafUri) { prog ->
        progressFlow.value = prog
      }.onSuccess { path ->
        _events.tryEmit("APK 已导出：$path")
      }.onFailure { err ->
        progressFlow.value = ApkBuildProgress(
          stage = ApkBuildStage.ERROR,
          errorMessage = err.message ?: "APK 导出失败",
        )
        _events.tryEmit(err.message ?: "APK 导出失败")
      }
    }
  }

  fun exportZip(targetSafUri: Uri? = null) {
    viewModelScope.launch {
      repository.exportProjectZip(targetSafUri) { prog ->
        progressFlow.value = prog
      }.onSuccess { path ->
        _events.tryEmit("工程包已导出：$path")
      }.onFailure { err ->
        progressFlow.value = ApkBuildProgress(
          stage = ApkBuildStage.ERROR,
          errorMessage = err.message ?: "工程导出失败",
        )
        _events.tryEmit(err.message ?: "工程导出失败")
      }
    }
  }

  fun dismissBuildProgress() {
    progressFlow.value = ApkBuildProgress()
  }

  fun clearCache() {
    viewModelScope.launch {
      repository.thumbnailCache.invalidateAll()
      cacheSizeFlow.value = 0L
      _events.tryEmit("已清理缩略图缓存")
    }
  }

  class Factory(private val repository: CraftIconRepository) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
      return MyPackExportViewModel(repository) as T
    }
  }
}
