package com.example.ui.viewmodel

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.local.db.ManagedPackIconEntity
import com.example.data.repository.CraftIconRepository
import com.example.domain.model.AppAdaptationEntry
import com.example.domain.model.CatalogIconItem
import com.example.domain.model.DuplicateIconGroup
import com.example.domain.model.ManagedIconPackSummary
import com.example.domain.model.PackCategoryPresets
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
  val categoryFilter: String = "全部分类",
  val onlyEnabled: Boolean = false,
  val onlyHighMatch: Boolean = false,
  val onlyRedundant: Boolean = false,
  val sortBy: PackSortBy = PackSortBy.MATCH_COUNT,
  val isAscending: Boolean = false,
  val isMultiSelectMode: Boolean = false,
  val selectedPackIds: Set<String> = emptySet(),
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
  val availableCategories: List<String> = emptyList(),
  val searchQuery: String = "",
  val sourceFilter: PackSourceFilter = PackSourceFilter.ALL,
  val categoryFilter: String = "全部分类",
  val onlyEnabled: Boolean = false,
  val onlyHighMatch: Boolean = false,
  val onlyRedundant: Boolean = false,
  val sortBy: PackSortBy = PackSortBy.MATCH_COUNT,
  val isAscending: Boolean = false,
  val isMultiSelectMode: Boolean = false,
  val selectedPackIds: Set<String> = emptySet(),
)

data class UnmappedDiagnosticsUiState(
  val isOpen: Boolean = false,
  val isLoading: Boolean = false,
  val selectedPackId: String? = null, // null = all enabled local packs
  val items: List<UnmappedIconDiagnosticItem> = emptyList(),
)

data class DeduplicateCenterUiState(
  val isOpen: Boolean = false,
  val isScanning: Boolean = false,
  val selectedPackId: String? = null,
  val includeSameAppMultiple: Boolean = false,
  val groups: List<DuplicateIconGroup> = emptyList(),
  val selectedRemoveEntryIds: Set<String> = emptySet(),
)

data class QuickAppBindUiState(
  val isOpen: Boolean = false,
  val isLoadingIcons: Boolean = false,
  val targetAppPackage: String? = null,
  val selectedPackIds: Set<String> = emptySet(),
  val loadedIcons: List<CatalogIconItem> = emptyList(),
  val justBoundIconId: String? = null,
)

class IconPackManagerViewModel(private val repository: CraftIconRepository) : ViewModel() {

  private val filterState = MutableStateFlow(PackFilterState())

  private val _importProgressState = MutableStateFlow(ImportProgressUiState())
  val importProgressState: StateFlow<ImportProgressUiState> = _importProgressState.asStateFlow()

  private val _diagnosticState = MutableStateFlow(UnmappedDiagnosticsUiState())
  val diagnosticState: StateFlow<UnmappedDiagnosticsUiState> = _diagnosticState.asStateFlow()

  private val _deduplicateState = MutableStateFlow(DeduplicateCenterUiState())
  val deduplicateState: StateFlow<DeduplicateCenterUiState> = _deduplicateState.asStateFlow()

  private val _quickBindState = MutableStateFlow(QuickAppBindUiState())
  val quickBindState: StateFlow<QuickAppBindUiState> = _quickBindState.asStateFlow()

  private val _events = MutableSharedFlow<String>(extraBufferCapacity = 4)
  val events: SharedFlow<String> = _events.asSharedFlow()

  val uiState: StateFlow<IconPackManagerUiState> = combine(
    repository.managedPacksFlow,
    repository.appAdaptationsFlow,
    filterState,
  ) { packs, apps, filter ->
    val usedCategories = packs.mapNotNull { it.categoryTag.takeIf(String::isNotBlank) }.distinct()
    val availableCats = buildList {
      add("全部分类")
      add("未归类")
      addAll((usedCategories + PackCategoryPresets.defaults).distinct())
    }

    val filtered = packs.filter { p ->
      if (filter.searchQuery.isNotBlank()) {
        val q = filter.searchQuery.lowercase(Locale.ROOT)
        if (!p.name.lowercase(Locale.ROOT).contains(q) &&
          !p.packageName.lowercase(Locale.ROOT).contains(q) &&
          !p.categoryTag.lowercase(Locale.ROOT).contains(q)
        ) {
          return@filter false
        }
      }
      if (filter.sourceFilter == PackSourceFilter.IMPORTED && p.isInstalledSystemPack) return@filter false
      if (filter.sourceFilter == PackSourceFilter.INSTALLED && !p.isInstalledSystemPack) return@filter false
      when (filter.categoryFilter) {
        "全部分类" -> Unit
        "未归类" -> if (p.categoryTag.isNotBlank()) return@filter false
        else -> if (p.categoryTag != filter.categoryFilter) return@filter false
      }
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
      availableCategories = availableCats,
      searchQuery = filter.searchQuery,
      sourceFilter = filter.sourceFilter,
      categoryFilter = filter.categoryFilter,
      onlyEnabled = filter.onlyEnabled,
      onlyHighMatch = filter.onlyHighMatch,
      onlyRedundant = filter.onlyRedundant,
      sortBy = filter.sortBy,
      isAscending = filter.isAscending,
      isMultiSelectMode = filter.isMultiSelectMode,
      selectedPackIds = filter.selectedPackIds,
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

  fun selectCategoryFilter(category: String) {
    filterState.update { it.copy(categoryFilter = category) }
  }

  fun toggleMultiSelectMode(enabled: Boolean? = null) {
    filterState.update { current ->
      val next = enabled ?: !current.isMultiSelectMode
      current.copy(
        isMultiSelectMode = next,
        selectedPackIds = if (next) current.selectedPackIds else emptySet(),
      )
    }
  }

  fun togglePackSelection(packId: String) {
    filterState.update { current ->
      val next = current.selectedPackIds.toMutableSet()
      if (!next.add(packId)) next.remove(packId)
      current.copy(isMultiSelectMode = true, selectedPackIds = next)
    }
  }

  fun selectAllVisiblePacks() {
    val visibleIds = uiState.value.packs.map { it.packId }.toSet()
    filterState.update { it.copy(isMultiSelectMode = true, selectedPackIds = visibleIds) }
  }

  fun clearPackSelection() {
    filterState.update { it.copy(selectedPackIds = emptySet()) }
  }

  fun assignCategoryToPacks(packIds: List<String>, categoryTag: String) {
    if (packIds.isEmpty()) return
    viewModelScope.launch {
      repository.setPacksCategory(packIds, categoryTag)
      val label = categoryTag.trim().ifBlank { "未归类" }
      _events.emit("已将 ${packIds.size} 个图标包归类至「$label」")
    }
  }

  fun batchSetPacksEnabled(packIds: List<String>, enabled: Boolean) {
    if (packIds.isEmpty()) return
    viewModelScope.launch {
      _importProgressState.value = ImportProgressUiState(isBusy = true, message = "正在批量更新启用状态...")
      repository.setPacksEnabledBatch(packIds, enabled)
      _importProgressState.value = ImportProgressUiState()
      _events.emit(if (enabled) "已批量启用 ${packIds.size} 个图标包" else "已批量停用 ${packIds.size} 个图标包")
    }
  }

  fun batchDeleteLocalPacks(packIds: List<String>) {
    val localIds = packIds.filter { !it.startsWith("installed:") }
    if (localIds.isEmpty()) {
      _events.tryEmit("系统已安装图标包无法删除，可选择停用")
      return
    }
    viewModelScope.launch {
      _importProgressState.value = ImportProgressUiState(isBusy = true, message = "正在批量移除图标包...")
      val count = repository.deleteManagedPacksBatch(localIds)
      _importProgressState.value = ImportProgressUiState()
      filterState.update { it.copy(isMultiSelectMode = false, selectedPackIds = emptySet()) }
      _events.emit("已移除 $count 个本地图标包")
    }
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
    enforceSingleIconPerApp: Boolean = false,
  ) {
    viewModelScope.launch {
      _importProgressState.value = ImportProgressUiState(isBusy = true, message = "正在聚合资源、比对图片去重并同步映射...")
      val res = repository.mergeManagedPacks(
        selectedPackIds = selectedPackIds,
        mergedName = mergedName,
        deduplicateByHash = deduplicateByHash,
        keepOnlyMapped = keepOnlyMapped,
        pruneUnmatched = pruneUnmatched,
        disableSourcePacks = disableSourcePacks,
        deleteSourcePacks = deleteSourcePacks,
        setAsPreferred = setAsPreferred,
        enforceSingleIconPerApp = enforceSingleIconPerApp,
      )
      _importProgressState.value = ImportProgressUiState()
      res.onSuccess { merged ->
        filterState.update { it.copy(isMultiSelectMode = false, selectedPackIds = emptySet()) }
        val cleanUpNote = when {
          deleteSourcePacks -> "，已移除源包"
          disableSourcePacks -> "，已停用源包"
          else -> ""
        }
        val prefNote = if (setAsPreferred) "，已设首选" else ""
        _events.emit("整合成功：「${merged.name}」共保留 ${merged.iconCount} 枚图标$prefNote$cleanUpNote")
        // Post-merge check: only auto-open Dedup Center if true image duplicates (EXACT_HASH/VISUAL_SIMILAR) remain
        val residualDups = repository.scanDuplicateIcons(merged.packId, includeSameAppMultiple = false)
        if (residualDups.isNotEmpty()) {
          _deduplicateState.value = DeduplicateCenterUiState(
            isOpen = true,
            isScanning = false,
            selectedPackId = merged.packId,
            includeSameAppMultiple = false,
            groups = residualDups,
            selectedRemoveEntryIds = residualDups.flatMap { g -> g.duplicates.map { it.entryId } }.toSet(),
          )
        }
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

  fun openDeduplicateCenter(packId: String? = null) {
    _deduplicateState.value = DeduplicateCenterUiState(
      isOpen = true,
      isScanning = true,
      selectedPackId = packId,
      includeSameAppMultiple = false,
      groups = emptyList(),
      selectedRemoveEntryIds = emptySet(),
    )
    refreshDeduplicateScan(packId, includeSameAppMultiple = false)
  }

  fun switchDeduplicatePack(packId: String?) {
    val includeSame = _deduplicateState.value.includeSameAppMultiple
    _deduplicateState.update { it.copy(isScanning = true, selectedPackId = packId) }
    refreshDeduplicateScan(packId, includeSame)
  }

  fun toggleIncludeSameAppMultiple() {
    val nextInclude = !_deduplicateState.value.includeSameAppMultiple
    val packId = _deduplicateState.value.selectedPackId
    _deduplicateState.update { it.copy(isScanning = true, includeSameAppMultiple = nextInclude) }
    refreshDeduplicateScan(packId, nextInclude)
  }

  fun closeDeduplicateCenter() {
    _deduplicateState.value = DeduplicateCenterUiState()
  }

  private fun refreshDeduplicateScan(packId: String?, includeSameAppMultiple: Boolean) {
    viewModelScope.launch {
      val groups = repository.scanDuplicateIcons(packId, includeSameAppMultiple = includeSameAppMultiple)
      // Never auto-check SAME_APP_MULTIPLE entries for removal; only pre-check exact/visual image duplicates
      val defaultSelected = groups
        .filter { it.reason != com.example.domain.model.DuplicateReason.SAME_APP_MULTIPLE }
        .flatMap { g -> g.duplicates.map { it.entryId } }
        .toSet()
      _deduplicateState.update {
        it.copy(
          isScanning = false,
          selectedPackId = packId,
          includeSameAppMultiple = includeSameAppMultiple,
          groups = groups,
          selectedRemoveEntryIds = defaultSelected,
        )
      }
    }
  }

  fun toggleDuplicateEntryRemoval(entryId: String) {
    _deduplicateState.update { state ->
      val next = state.selectedRemoveEntryIds.toMutableSet()
      if (!next.add(entryId)) next.remove(entryId)
      state.copy(selectedRemoveEntryIds = next)
    }
  }

  fun applyAllDuplicateCleanup() {
    val state = _deduplicateState.value
    if (state.groups.isEmpty() || state.selectedRemoveEntryIds.isEmpty()) return
    viewModelScope.launch {
      _deduplicateState.update { it.copy(isScanning = true) }
      val removed = repository.executeDuplicateCleanup(state.groups, state.selectedRemoveEntryIds)
      val remaining = repository.scanDuplicateIcons(state.selectedPackId, state.includeSameAppMultiple)
      val defaultSelected = remaining
        .filter { it.reason != com.example.domain.model.DuplicateReason.SAME_APP_MULTIPLE }
        .flatMap { g -> g.duplicates.map { it.entryId } }
        .toSet()
      _deduplicateState.update {
        it.copy(
          isScanning = false,
          groups = remaining,
          selectedRemoveEntryIds = defaultSelected,
        )
      }
      _events.emit("去重完成：已合并包名并清理 $removed 枚重复图标")
    }
  }

  fun applySingleGroupDuplicateCleanup(group: DuplicateIconGroup) {
    val ids = group.duplicates.map { it.entryId }.toSet()
    val includeSame = _deduplicateState.value.includeSameAppMultiple
    viewModelScope.launch {
      _deduplicateState.update { it.copy(isScanning = true) }
      val removed = repository.executeDuplicateCleanup(listOf(group), ids)
      val remaining = repository.scanDuplicateIcons(_deduplicateState.value.selectedPackId, includeSame)
      val defaultSelected = remaining
        .filter { it.reason != com.example.domain.model.DuplicateReason.SAME_APP_MULTIPLE }
        .flatMap { g -> g.duplicates.map { it.entryId } }
        .toSet()
      _deduplicateState.update {
        it.copy(
          isScanning = false,
          groups = remaining,
          selectedRemoveEntryIds = defaultSelected,
        )
      }
      _events.emit("已清理该组 $removed 枚重复图标")
    }
  }

  fun openQuickAppBind(initialPackIds: Set<String> = emptySet(), initialAppPackage: String? = null) {
    val defaultApp = initialAppPackage ?: uiState.value.installedApps.firstOrNull()?.packageName
    _quickBindState.value = QuickAppBindUiState(
      isOpen = true,
      isLoadingIcons = true,
      targetAppPackage = defaultApp,
      selectedPackIds = initialPackIds,
      loadedIcons = emptyList(),
      justBoundIconId = null,
    )
    reloadQuickBindIcons(initialPackIds)
  }

  fun closeQuickAppBind() {
    _quickBindState.value = QuickAppBindUiState()
  }

  fun selectQuickBindTargetApp(packageName: String) {
    _quickBindState.update { it.copy(targetAppPackage = packageName, justBoundIconId = null) }
  }

  fun setQuickBindPackIds(packIds: Set<String>) {
    _quickBindState.update { it.copy(selectedPackIds = packIds, isLoadingIcons = true) }
    reloadQuickBindIcons(packIds)
  }

  private fun reloadQuickBindIcons(packIds: Set<String>) {
    viewModelScope.launch {
      val icons = repository.loadCatalogIconsForPackIds(packIds.toList().takeIf { it.isNotEmpty() })
      _quickBindState.update { it.copy(isLoadingIcons = false, loadedIcons = icons) }
    }
  }

  fun quickBindCatalogItem(item: CatalogIconItem) {
    val targetPkg = _quickBindState.value.targetAppPackage ?: return
    viewModelScope.launch {
      repository.quickAssociateCatalogItemToApp(item, targetPkg, setAsActive = true, replaceExistingInSamePack = false)
      _quickBindState.update { state ->
        val updatedIcons = state.loadedIcons.map { existing ->
          if (existing.id == item.id && !existing.mappedPackages.contains(targetPkg)) {
            existing.copy(mappedPackages = listOf(targetPkg) + existing.mappedPackages)
          } else {
            existing
          }
        }
        state.copy(loadedIcons = updatedIcons, justBoundIconId = item.id)
      }
      val appLabel = uiState.value.installedApps.firstOrNull { it.packageName == targetPkg }?.appLabel ?: targetPkg
      _events.emit("已将「${item.name}」追加关联到「$appLabel」并设为当前图标")
    }
  }

  fun batchBindPackEntriesToApp(entries: List<Pair<String, String>>, targetPackageName: String) {
    if (entries.isEmpty() || targetPackageName.isBlank()) return
    viewModelScope.launch {
      val count = repository.batchBindEntriesToApp(entries, targetPackageName, setFirstActive = true)
      val appLabel = uiState.value.installedApps.firstOrNull { it.packageName == targetPackageName }?.appLabel ?: targetPackageName
      _events.emit("已批量将 $count 枚图标关联到「$appLabel」并同步应用")
    }
  }

  fun exportSinglePackZip(packId: String, uri: Uri) {
    viewModelScope.launch {
      repository.exportSingleManagedPackZip(packId, uri)
        .onSuccess { fileName ->
          _events.emit("已导出单包标准资源 ZIP：$fileName")
        }
        .onFailure { err ->
          _events.emit("导出 ZIP 失败：${err.message ?: "写入异常"}")
        }
    }
  }

  class Factory(private val repository: CraftIconRepository) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
      return IconPackManagerViewModel(repository) as T
    }
  }
}
