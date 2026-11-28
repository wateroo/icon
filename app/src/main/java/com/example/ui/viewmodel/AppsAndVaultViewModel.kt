package com.example.ui.viewmodel

import android.net.Uri
import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.repository.CraftIconRepository
import com.example.domain.engine.BuiltinCraftGlyphs
import com.example.domain.engine.PinyinSearchUtil
import com.example.domain.model.AdaptationStatus
import com.example.domain.model.AppAdaptationEntry
import com.example.domain.model.CatalogIconItem
import com.example.domain.model.CraftStyleRecipe
import com.example.domain.model.IconSourceType
import com.example.domain.model.InstalledIconPackInfo
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

enum class AppsTopSegment(val label: String) {
  DEVICE_APPS("手机应用"),
  LOCAL_LIBRARY("本地图标库"),
}

enum class AppListFilter(val label: String) {
  ALL("全部应用"),
  CUSTOMIZED("已精修"),
  PACK_MATCHED("图标包匹配"),
  AUTO_ONLY("自动规则"),
}

enum class LibrarySourceFilter(val label: String) {
  ALL("全部"),
  IMPORTED_PACK("导入图标包"),
  INSTALLED_PACK("已安装图标包"),
  VECTOR_CUSTOM("上传矢量"),
  BUILTIN_GLYPH("匠心图库"),
}

@Immutable
data class AppsAndVaultUiState(
  val segment: AppsTopSegment = AppsTopSegment.DEVICE_APPS,
  val searchQuery: String = "",
  val isSearchExpanded: Boolean = false,
  val appFilter: AppListFilter = AppListFilter.ALL,
  val librarySourceFilter: LibrarySourceFilter = LibrarySourceFilter.ALL,
  val libraryCategory: String = "全部分类",
  val availableCategories: List<String> = listOf("全部分类"),
  val apps: List<AppAdaptationEntry> = emptyList(),
  val totalAppCount: Int = 0,
  val libraryIcons: List<CatalogIconItem> = emptyList(),
  val totalLibraryCount: Int = 0,
  val installedPacks: List<InstalledIconPackInfo> = emptyList(),
  val globalRecipe: CraftStyleRecipe = CraftStyleRecipe(),
  val bakeShadow: Boolean = true,
  val isRefreshing: Boolean = false,
)

class AppsAndVaultViewModel(
  private val repository: CraftIconRepository,
) : ViewModel() {

  private val segmentFlow = MutableStateFlow(AppsTopSegment.DEVICE_APPS)
  private val searchQueryFlow = MutableStateFlow("")
  private val searchExpandedFlow = MutableStateFlow(false)
  private val appFilterFlow = MutableStateFlow(AppListFilter.ALL)
  private val libSourceFilterFlow = MutableStateFlow(LibrarySourceFilter.ALL)
  private val libCategoryFlow = MutableStateFlow("全部分类")
  private val refreshingFlow = MutableStateFlow(false)
  private val packCatalogFlow = MutableStateFlow<List<CatalogIconItem>>(emptyList())
  private val installedPacksFlow = MutableStateFlow<List<InstalledIconPackInfo>>(emptyList())

  private val _events = MutableSharedFlow<String>(extraBufferCapacity = 4)
  val events: SharedFlow<String> = _events.asSharedFlow()

  private val controlStateFlow = combine(
    segmentFlow,
    searchQueryFlow,
    searchExpandedFlow,
    appFilterFlow,
    libSourceFilterFlow,
  ) { seg, q, expanded, appF, libF ->
    ControlState(seg, q, expanded, appF, libF)
  }

  private val catalogMergeFlow = combine(
    repository.customVectorAssetsFlow,
    packCatalogFlow,
    installedPacksFlow,
    libCategoryFlow,
    refreshingFlow,
  ) { customVecs, packIcons, packs, cat, refreshing ->
    CatalogMerge(customVecs, packIcons, packs, cat, refreshing)
  }

  val uiState: StateFlow<AppsAndVaultUiState> = combine(
    controlStateFlow,
    catalogMergeFlow,
    repository.appAdaptationsFlow,
    repository.activeProjectFlow,
    repository.preferencesFlow,
  ) { ctrl, catMerge, allApps, project, prefs ->
    val query = ctrl.query
    val filteredApps = allApps.filter { entry ->
      val filterOk = when (ctrl.appFilter) {
        AppListFilter.ALL -> true
        AppListFilter.CUSTOMIZED -> entry.status == AdaptationStatus.CUSTOM_OVERRIDDEN
        AppListFilter.PACK_MATCHED -> entry.candidates.any {
          it.sourceType == IconSourceType.INSTALLED_PACK || it.sourceType == IconSourceType.IMPORTED_PACK
        }
        AppListFilter.AUTO_ONLY -> entry.status == AdaptationStatus.AUTO_ADAPTED
      }
      filterOk && PinyinSearchUtil.matches(entry.pinyinKey, query)
    }

    val allCatalog = (catMerge.customVectors + catMerge.packIcons + BuiltinCraftGlyphs.items)
    val categories = listOf("全部分类") + allCatalog.map { it.category }.distinct().sorted()
    val filteredCatalog = allCatalog.filter { item ->
      val srcOk = when (ctrl.libSourceFilter) {
        LibrarySourceFilter.ALL -> true
        LibrarySourceFilter.IMPORTED_PACK -> item.sourceType == IconSourceType.IMPORTED_PACK
        LibrarySourceFilter.INSTALLED_PACK -> item.sourceType == IconSourceType.INSTALLED_PACK
        LibrarySourceFilter.VECTOR_CUSTOM -> item.sourceType == IconSourceType.VECTOR_CUSTOM
        LibrarySourceFilter.BUILTIN_GLYPH -> item.sourceType == IconSourceType.BUILTIN_GLYPH
      }
      val catOk = catMerge.selectedCategory == "全部分类" || item.category == catMerge.selectedCategory
      srcOk && catOk && PinyinSearchUtil.matches(item.pinyinKey, query)
    }

    AppsAndVaultUiState(
      segment = ctrl.segment,
      searchQuery = query,
      isSearchExpanded = ctrl.searchExpanded,
      appFilter = ctrl.appFilter,
      librarySourceFilter = ctrl.libSourceFilter,
      libraryCategory = catMerge.selectedCategory,
      availableCategories = categories,
      apps = filteredApps,
      totalAppCount = allApps.size,
      libraryIcons = filteredCatalog,
      totalLibraryCount = allCatalog.size,
      installedPacks = catMerge.installedPacks,
      globalRecipe = project.globalRecipe,
      bakeShadow = prefs.bakeShadowOnExport,
      isRefreshing = catMerge.isRefreshing,
    )
  }.stateIn(
    scope = viewModelScope,
    started = SharingStarted.WhileSubscribed(5000),
    initialValue = AppsAndVaultUiState(),
  )

  init {
    refreshInstalledPacks()
    viewModelScope.launch {
      repository.catalogVersionFlow.collect {
        packCatalogFlow.value = repository.loadAllPackCatalogIcons()
      }
    }
  }

  fun selectSegment(segment: AppsTopSegment) {
    segmentFlow.value = segment
  }

  fun toggleSearch(expanded: Boolean) {
    searchExpandedFlow.value = expanded
    if (!expanded) searchQueryFlow.value = ""
  }

  fun updateSearchQuery(query: String) {
    searchQueryFlow.value = query
  }

  fun selectAppFilter(filter: AppListFilter) {
    appFilterFlow.value = filter
  }

  fun selectLibrarySourceFilter(filter: LibrarySourceFilter) {
    libSourceFilterFlow.value = filter
  }

  fun selectLibraryCategory(category: String) {
    libCategoryFlow.value = category
  }

  fun refreshAll() {
    if (refreshingFlow.value) return
    viewModelScope.launch {
      refreshingFlow.value = true
      val count = repository.syncAndAutoAdaptApps(forceResetAuto = false)
      val packs = repository.scanInstalledIconPacks()
      installedPacksFlow.value = packs
      packCatalogFlow.value = repository.loadInstalledPacksCatalog()
      refreshingFlow.value = false
      _events.tryEmit("已同步本机 $count 个应用与 ${packs.size} 个图标包")
    }
  }

  fun refreshInstalledPacks() {
    viewModelScope.launch {
      val packs = repository.scanInstalledIconPacks()
      installedPacksFlow.value = packs
      packCatalogFlow.value = repository.loadInstalledPacksCatalog()
    }
  }

  fun importVectorUri(uri: Uri) {
    viewModelScope.launch {
      repository.importVectorFromUri(uri)
        .onSuccess { item ->
          segmentFlow.value = AppsTopSegment.LOCAL_LIBRARY
          libSourceFilterFlow.value = LibrarySourceFilter.VECTOR_CUSTOM
          _events.tryEmit("已导入矢量图「${item.name}」")
        }
        .onFailure { err ->
          _events.tryEmit(err.message ?: "矢量文件解析失败")
        }
    }
  }

  fun deleteCustomVector(id: String) {
    viewModelScope.launch {
      repository.deleteVectorAsset(id)
      _events.tryEmit("已删除自定义矢量")
    }
  }

  private data class ControlState(
    val segment: AppsTopSegment,
    val query: String,
    val searchExpanded: Boolean,
    val appFilter: AppListFilter,
    val libSourceFilter: LibrarySourceFilter,
  )

  private data class CatalogMerge(
    val customVectors: List<CatalogIconItem>,
    val packIcons: List<CatalogIconItem>,
    val installedPacks: List<InstalledIconPackInfo>,
    val selectedCategory: String,
    val isRefreshing: Boolean,
  )

  class Factory(private val repository: CraftIconRepository) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
      return AppsAndVaultViewModel(repository) as T
    }
  }
}
