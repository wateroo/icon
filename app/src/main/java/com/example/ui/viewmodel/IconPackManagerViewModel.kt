package com.example.ui.viewmodel

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.local.db.ManagedPackIconEntity
import com.example.data.repository.CraftIconRepository
import com.example.domain.model.AppAdaptationEntry
import com.example.domain.model.ManagedIconPackSummary
import com.example.domain.model.UnmappedIconDiagnosticItem
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.Locale

enum class PackSourceFilter(val label: String) {
  ALL("全部来源"),
  INSTALLED("设备已安装"),
  IMPORTED("导入/整合包"),
}

enum class PackSortBy(val label: String) {
  MATCH_COUNT("按匹配应用数"),
  TOTAL_ICONS("按图标总数"),
  MATCH_RATIO("按匹配覆盖率"),
  DUPLICATE_COUNT("按重复冲突度"),
  UPDATED_TIME("按更新时间"),
}

data class PackFilterState(
  val searchQuery: String = "",
  val sourceFilter: PackSourceFilter = PackSourceFilter.ALL,
  val onlyEnabled: Boolean = false,
  val onlyHighMatch: Boolean = false,
  val onlyRedundant: Boolean = false,
  val sortBy: PackSortBy = PackSortBy.MATCH_COUNT,
  val isAscending: Boolean = false,
)

data class ImportProgressUiState(
  val isBusy: Boolean = false,
  val message: String? = null,
  val progress: Float? = null,
)

data class IconPackManagerUiState(
  val packs: List<ManagedIconPackSummary> = emptyList(),
  val allPacks: List<ManagedIconPackSummary> = emptyList(),
  val installedApps: List<AppAdaptationEntry> = emptyList(),
  val searchQuery: String = "",
  val sourceFilter: PackSourceFilter = PackSourceFilter.ALL,
  val onlyEnabled: Boolean = false,
  val onlyHighMatch: Boolean = false,
  val onlyRedundant: Boolean = false,
  val sortBy: PackSortBy = PackSortBy.MATCH_COUNT,
  val isAscending: Boolean = false,
)

data class UnmappedDiagnosticsUiState(
  val isOpen: Boolean = false,
  val isLoading: Boolean = false,
  val selectedPackId: String? = null, // null = all enabled local packs
  val items: List<UnmappedIconDiagnosticItem> = emptyList(),
)

class IconPackManagerViewModel(private val repository: CraftIconRepository) : ViewModel() {

  private val filterState = MutableStateFlow(PackFilterState())

  private val _importProgressState = MutableStateFlow(ImportProgressUiState())
  val importProgressState: StateFlow<ImportProgressUiState> = _importProgressState.asStateFlow()

  private val _diagnosticState = MutableStateFlow(UnmappedDiagnosticsUiState())
  val diagnosticState: StateFlow<UnmappedDiagnosticsUiState> = _diagnosticState.asStateFlow()

  private val _events = MutableSharedFlow<String>(extraBufferCapacity = 4)
  val events: SharedFlow<String> = _events.asSharedFlow()

  val uiState: StateFlow<IconPackManagerUiState> = combine(
    repository.managedPacksFlow,
    repository.appAdaptationsFlow,
    filterState,
  ) { packs, apps, filter ->
    val filtered = packs.filter { p ->
      if (filter.searchQuery.isNotBlank()) {
        val q = filter.searchQuery.lowercase(Locale.ROOT)
        if (!p.name.lowercase(Locale.ROOT).contains(q) && !p.packageName.lowercase(Locale.ROOT).contains(q)) {
          return@filter false
        }
      }
      if (filter.sourceFilter == PackSourceFilter.IMPORTED && p.isInstalledSystemPack) return@filter false
      if (filter.sourceFilter == PackSourceFilter.INSTALLED && !p.isInstalledSystemPack) return@filter false
      if (filter.onlyEnabled && !p.isEnabled) return@filter false
      if (filter.onlyHighMatch && p.matchRatio < 0.4f) return@filter false
      if (filter.onlyRedundant && p.redundantCount <= 0) return@filter false
      true
    }

    val sorted = when (filter.sortBy) {
      PackSortBy.MATCH_COUNT -> filtered.sortedBy { it.matchedAppCount }
      PackSortBy.TOTAL_ICONS -> filtered.sortedBy { it.iconCount }
      PackSortBy.MATCH_RATIO -> filtered.sortedBy { it.matchRatio }
      PackSortBy.DUPLICATE_COUNT -> filtered.sortedBy { it.duplicateCount }
      PackSortBy.UPDATED_TIME -> filtered.sortedBy { it.updatedAtMillis }
    }
    val finalPacks = if (filter.isAscending) sorted else sorted.reversed()

    IconPackManagerUiState(
      packs = finalPacks,
      allPacks = packs,
      installedApps = apps,
      searchQuery = filter.searchQuery,
      sourceFilter = filter.sourceFilter,
      onlyEnabled = filter.onlyEnabled,
      onlyHighMatch = filter.onlyHighMatch,
      onlyRedundant = filter.onlyRedundant,
      sortBy = filter.sortBy,
      isAscending = filter.isAscending,
    )
  }.stateIn(
    scope = viewModelScope,
    started = SharingStarted.WhileSubscribed(5000),
    initialValue = IconPackManagerUiState(),
  )

  init {
    refreshInstalledPacks()
  }

  fun refreshInstalledPacks() {
    viewModelScope.launch {
      _importProgressState.update { ImportProgressUiState(isBusy = true) }
      val found = repository.refreshInstalledPacksSnapshot()
      _importProgressState.update { ImportProgressUiState() }
      if (found.isNotEmpty()) {
        _events.tryEmit("已检测到 ${found.size} 个设备已安装图标包")
      }
    }
  }

  fun updateSearchQuery(q: String) {
    filterState.update { it.copy(searchQuery = q) }
  }

  fun selectSourceFilter(f: PackSourceFilter) {
    filterState.update { it.copy(sourceFilter = f) }
  }

  fun toggleOnlyEnabled(v: Boolean) {
    filterState.update { it.copy(onlyEnabled = v) }
  }

  fun toggleOnlyHighMatch(v: Boolean) {
    filterState.update { it.copy(onlyHighMatch = v) }
  }

  fun toggleOnlyRedundant(v: Boolean) {
    filterState.update { it.copy(onlyRedundant = v) }
  }

  fun setSortBy(sort: PackSortBy) {
    filterState.update { current ->
      if (current.sortBy == sort) {
        current.copy(isAscending = !current.isAscending)
      } else {
        current.copy(sortBy = sort, isAscending = false)
      }
    }
  }

  fun importPack(uri: Uri) {
    viewModelScope.launch {
      _importProgressState.value = ImportProgressUiState(
        isBusy = true,
        message = "正在多线程解包图标资源...",
        progress = null,
      )
      val res = repository.importExternalPack(uri) { done, total ->
        val progress = if (total > 0) (done.toFloat() / total.toFloat()).coerceIn(0f, 1f) else null
        _importProgressState.update {
          it.copy(
            isBusy = true,
            message = "正在多线程并发导入：$done / $total 枚图标",
            progress = progress,
          )
        }
      }
      _importProgressState.value = ImportProgressUiState()
      res.onSuccess {
        _events.emit("成功导入「${it.name}」（共 ${it.iconCount} 枚图标，已自动加入候选）")
      }.onFailure {
        _events.emit("导入失败：${it.message}")
      }
    }
  }

  fun importFolder(uri: Uri) {
    viewModelScope.launch {
      _importProgressState.value = ImportProgressUiState(
        isBusy = true,
        message = "正在扫描文件夹并开启多线程导入...",
        progress = null,
      )
      val res = repository.importExternalFolder(uri) { done, total ->
        val progress = if (total > 0) (done.toFloat() / total.toFloat()).coerceIn(0f, 1f) else null
        _importProgressState.update {
          it.copy(
            isBusy = true,
            message = "文件夹并发导入中：$done / $total 枚图标",
            progress = progress,
          )
        }
      }
      _importProgressState.value = ImportProgressUiState()
      res.onSuccess { list ->
        val totalIcons = list.sumOf { it.iconCount }
        val names = list.joinToString("、") { it.name }
        _events.emit("文件夹导入成功：共导入 ${list.size} 个图标包（$names），包含 $totalIcons 枚图标")
      }.onFailure {
        _events.emit("文件夹导入失败：${it.message}")
      }
    }
  }

  fun cloneInstalledPack(packPackageName: String) {
    viewModelScope.launch {
      _importProgressState.value = ImportProgressUiState(isBusy = true, message = "正在多线程克隆图标包...")
      val res = repository.cloneInstalledPackToManaged(packPackageName)
      _importProgressState.value = ImportProgressUiState()
      res.onSuccess {
        _events.emit("已克隆为本地可编辑包：${it.name}（${it.iconCount} 枚）")
      }.onFailure {
        _events.emit("克隆失败：${it.message}")
      }
    }
  }

  fun mergePacks(
    selectedPackIds: List<String>,
    mergedName: String,
    deduplicateByHash: Boolean,
    keepOnlyMapped: Boolean,
    pruneUnmatched: Boolean,
    disableSourcePacks: Boolean,
    deleteSourcePacks: Boolean,
    setAsPreferred: Boolean,
  ) {
    viewModelScope.launch {
      _importProgressState.value = ImportProgressUiState(isBusy = true, message = "正在整合与同步图标映射...")
      val res = repository.mergeManagedPacks(
        selectedPackIds = selectedPackIds,
        mergedName = mergedName,
        deduplicateByHash = deduplicateByHash,
        keepOnlyMapped = keepOnlyMapped,
        pruneUnmatched = pruneUnmatched,
        disableSourcePacks = disableSourcePacks,
        deleteSourcePacks = deleteSourcePacks,
        setAsPreferred = setAsPreferred,
      )
      _importProgressState.value = ImportProgressUiState()
      res.onSuccess {
        val cleanUpNote = when {
          deleteSourcePacks -> "，并已彻底移除被合并的源图标包"
          disableSourcePacks -> "，并已自动关闭被合并源包的启用开关"
          else -> ""
        }
        val prefNote = if (setAsPreferred) "，已自动设为首选图标包" else ""
        _events.emit("整合成功：「${it.name}」共保留 ${it.iconCount} 枚图标$prefNote$cleanUpNote")
      }.onFailure {
        _events.emit("整合失败：${it.message}")
      }
    }
  }

  fun togglePackEnabled(packId: String, enabled: Boolean) {
    viewModelScope.launch {
      repository.togglePackEnabled(packId, enabled)
      _events.tryEmit(if (enabled) "已启用该图标包参与适配" else "已停用该图标包")
    }
  }

  fun setPreferred(packId: String) {
    viewModelScope.launch {
      _importProgressState.value = ImportProgressUiState(isBusy = true)
      repository.setPackPreferred(packId, applyImmediately = true)
      _importProgressState.value = ImportProgressUiState()
      _events.emit("已设为首选图标包并更新应用适配")
    }
  }

  fun deletePack(packId: String) {
    viewModelScope.launch {
      repository.deleteManagedPack(packId)
      _events.emit("已删除该图标包")
    }
  }

  fun pruneRedundant(packId: String) {
    viewModelScope.launch {
      val count = repository.pruneRedundantIconsInPack(packId)
      _events.emit("已成功精简并清理 $count 枚未匹配或冗余图标")
    }
  }

  fun cleanUnmappedIcons(packId: String) {
    viewModelScope.launch {
      val count = repository.cleanUnmappedIconsInPack(packId)
      _events.emit("已清理 $count 枚未绑定包名的冗余图标")
    }
  }

  fun autoAssociateUnmappedIcons(packId: String) {
    viewModelScope.launch {
      val count = repository.autoAssociateUnmappedIconsInPack(packId)
      _events.emit(if (count > 0) "智能匹配成功：已为 $count 枚未绑定图标自动补齐应用包名！" else "未发现可自动匹配的本机应用")
    }
  }

  fun observePackIcons(packId: String): Flow<List<ManagedPackIconEntity>> =
    repository.observeIconsForPack(packId)

  fun remapIconTarget(entryId: String, packId: String, targetPackageName: String) {
    viewModelScope.launch {
      repository.remapPackIconTarget(entryId, packId, targetPackageName)
      _events.emit("已更新图标包名映射并同步到应用")
    }
  }

  fun deletePackIcon(entryId: String, packId: String) {
    viewModelScope.launch {
      repository.deletePackIconEntry(entryId, packId)
      _events.emit("已从图标包移除该图标")
    }
  }

  fun openDiagnostics(packId: String? = null) {
    _diagnosticState.value = UnmappedDiagnosticsUiState(
      isOpen = true,
      isLoading = true,
      selectedPackId = packId,
      items = emptyList(),
    )
    refreshDiagnostics(packId)
  }

  fun switchDiagnosticsPack(packId: String?) {
    _diagnosticState.value = _diagnosticState.value.copy(
      isLoading = true,
      selectedPackId = packId,
    )
    refreshDiagnostics(packId)
  }

  fun closeDiagnostics() {
    _diagnosticState.value = UnmappedDiagnosticsUiState()
  }

  private fun refreshDiagnostics(packId: String?) {
    viewModelScope.launch {
      val items = repository.diagnoseUnmappedIcons(packId)
      _diagnosticState.value = _diagnosticState.value.copy(
        isLoading = false,
        selectedPackId = packId,
        items = items,
      )
    }
  }

  fun bindDiagnosticIcon(entryId: String, packId: String, targetPackageName: String) {
    viewModelScope.launch {
      _diagnosticState.value = _diagnosticState.value.copy(
        items = _diagnosticState.value.items.filterNot { it.entryId == entryId },
      )
      repository.applyDiagnosticBindings(listOf(Triple(entryId, packId, targetPackageName)))
      _events.emit("已绑定包名 $targetPackageName 并同步至应用")
    }
  }

  fun applyHighConfidenceDiagnostics() {
    val highConfidence = _diagnosticState.value.items.filter { it.hasHighConfidence }
    if (highConfidence.isEmpty()) {
      _events.tryEmit("暂无高置信度的自动推测建议")
      return
    }
    viewModelScope.launch {
      _diagnosticState.value = _diagnosticState.value.copy(isLoading = true)
      val bindings = highConfidence.mapNotNull { item ->
        val top = item.topSuggestion ?: return@mapNotNull null
        Triple(item.entryId, item.packId, top.packageName)
      }
      val count = repository.applyDiagnosticBindings(bindings)
      val remaining = repository.diagnoseUnmappedIcons(_diagnosticState.value.selectedPackId)
      _diagnosticState.value = _diagnosticState.value.copy(
        isLoading = false,
        items = remaining,
      )
      _events.emit("一键修复完成：已自动绑定 $count 枚高置信度图标！")
    }
  }

  fun deleteDiagnosticIcon(entryId: String, packId: String) {
    viewModelScope.launch {
      _diagnosticState.value = _diagnosticState.value.copy(
        items = _diagnosticState.value.items.filterNot { it.entryId == entryId },
      )
      repository.deleteDiagnosticEntries(listOf(entryId to packId))
      _events.emit("已剔除该无效图标")
    }
  }

  fun deleteNoSuggestionDiagnostics() {
    val targets = _diagnosticState.value.items.filter { it.suggestions.isEmpty() }
    if (targets.isEmpty()) return
    viewModelScope.launch {
      _diagnosticState.value = _diagnosticState.value.copy(isLoading = true)
      val count = repository.deleteDiagnosticEntries(targets.map { it.entryId to it.packId })
      val remaining = repository.diagnoseUnmappedIcons(_diagnosticState.value.selectedPackId)
      _diagnosticState.value = _diagnosticState.value.copy(
        isLoading = false,
        items = remaining,
      )
      _events.emit("已批量剔除 $count 枚无线索无效图标")
    }
  }

  fun deleteAllDiagnosticItems() {
    val targets = _diagnosticState.value.items
    if (targets.isEmpty()) return
    viewModelScope.launch {
      _diagnosticState.value = _diagnosticState.value.copy(isLoading = true)
      val count = repository.deleteDiagnosticEntries(targets.map { it.entryId to it.packId })
      val remaining = repository.diagnoseUnmappedIcons(_diagnosticState.value.selectedPackId)
      _diagnosticState.value = _diagnosticState.value.copy(
        isLoading = false,
        items = remaining,
      )
      _events.emit("已彻底清理全部 $count 枚未绑定图标")
    }
  }

  class Factory(private val repository: CraftIconRepository) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
      return IconPackManagerViewModel(repository) as T
    }
  }
}
