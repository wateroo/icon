package com.example.ui.viewmodel

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.repository.CraftIconRepository
import com.example.domain.model.ManagedIconPackSummary
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.Locale

enum class PackSourceFilter(val label: String) {
  ALL("全部来源"),
  IMPORTED("外部导入"),
  INSTALLED("设备已安装"),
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
  val isImporting: Boolean = false,
)

data class IconPackManagerUiState(
  val packs: List<ManagedIconPackSummary> = emptyList(),
  val searchQuery: String = "",
  val sourceFilter: PackSourceFilter = PackSourceFilter.ALL,
  val onlyEnabled: Boolean = false,
  val onlyHighMatch: Boolean = false,
  val onlyRedundant: Boolean = false,
  val sortBy: PackSortBy = PackSortBy.MATCH_COUNT,
  val isAscending: Boolean = false,
  val isImporting: Boolean = false,
)

class IconPackManagerViewModel(private val repository: CraftIconRepository) : ViewModel() {

  private val filterState = MutableStateFlow(PackFilterState())

  private val _events = MutableSharedFlow<String>()
  val events: SharedFlow<String> = _events.asSharedFlow()

  val uiState: StateFlow<IconPackManagerUiState> = combine(
    repository.managedPacksFlow,
    filterState,
  ) { packs, filter ->
    val filtered = packs.filter { p ->
      if (filter.searchQuery.isNotBlank()) {
        val q = filter.searchQuery.lowercase(Locale.ROOT)
        if (!p.name.lowercase(Locale.ROOT).contains(q) && !p.packageName.lowercase(Locale.ROOT).contains(q)) {
          return@filter false
        }
      }
      if (filter.sourceFilter == PackSourceFilter.IMPORTED && !p.sourceType.startsWith("IMPORTED")) return@filter false
      if (filter.sourceFilter == PackSourceFilter.INSTALLED && p.sourceType.startsWith("IMPORTED")) return@filter false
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
      searchQuery = filter.searchQuery,
      sourceFilter = filter.sourceFilter,
      onlyEnabled = filter.onlyEnabled,
      onlyHighMatch = filter.onlyHighMatch,
      onlyRedundant = filter.onlyRedundant,
      sortBy = filter.sortBy,
      isAscending = filter.isAscending,
      isImporting = filter.isImporting,
    )
  }.stateIn(
    scope = viewModelScope,
    started = SharingStarted.WhileSubscribed(5000),
    initialValue = IconPackManagerUiState(),
  )

  fun updateSearchQuery(q: String) {
    filterState.value = filterState.value.copy(searchQuery = q)
  }

  fun selectSourceFilter(f: PackSourceFilter) {
    filterState.value = filterState.value.copy(sourceFilter = f)
  }

  fun toggleOnlyEnabled(v: Boolean) {
    filterState.value = filterState.value.copy(onlyEnabled = v)
  }

  fun toggleOnlyHighMatch(v: Boolean) {
    filterState.value = filterState.value.copy(onlyHighMatch = v)
  }

  fun toggleOnlyRedundant(v: Boolean) {
    filterState.value = filterState.value.copy(onlyRedundant = v)
  }

  fun setSortBy(sort: PackSortBy) {
    val current = filterState.value
    if (current.sortBy == sort) {
      filterState.value = current.copy(isAscending = !current.isAscending)
    } else {
      filterState.value = current.copy(sortBy = sort, isAscending = false)
    }
  }

  fun importPack(uri: Uri) {
    viewModelScope.launch {
      filterState.value = filterState.value.copy(isImporting = true)
      val res = repository.importExternalPack(uri)
      filterState.value = filterState.value.copy(isImporting = false)
      res.onSuccess {
        _events.emit("成功导入图标包：${it.name}（共 ${it.iconCount} 枚图标）")
      }.onFailure {
        _events.emit("导入失败：${it.message}")
      }
    }
  }

  fun togglePackEnabled(packId: String, enabled: Boolean) {
    viewModelScope.launch {
      repository.togglePackEnabled(packId, enabled)
    }
  }

  fun setPreferred(packId: String) {
    viewModelScope.launch {
      repository.setPackPreferred(packId)
      _events.emit("已设为首选图标包来源")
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

  class Factory(private val repository: CraftIconRepository) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
      return IconPackManagerViewModel(repository) as T
    }
  }
}
