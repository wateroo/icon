package com.example.ui.viewmodel

import android.net.Uri
import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.repository.CraftIconRepository
import com.example.domain.engine.BuiltinCraftGlyphs
import com.example.domain.model.AppAdaptationEntry
import com.example.domain.model.CatalogIconItem
import com.example.domain.model.CraftStyleRecipe
import com.example.domain.model.IconSourceType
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
data class AppDetailUiState(
  val app: AppAdaptationEntry? = null,
  val globalRecipe: CraftStyleRecipe = CraftStyleRecipe(),
  val bakeShadow: Boolean = true,
  val availableLibraryIcons: List<CatalogIconItem> = emptyList(),
)

class AppDetailViewModel(
  private val packageName: String,
  private val repository: CraftIconRepository,
) : ViewModel() {

  private val packIconsFlow = MutableStateFlow<List<CatalogIconItem>>(emptyList())
  private val _events = MutableSharedFlow<String>(extraBufferCapacity = 4)
  val events: SharedFlow<String> = _events.asSharedFlow()

  val uiState: StateFlow<AppDetailUiState> = combine(
    repository.appAdaptationsFlow,
    repository.activeProjectFlow,
    repository.preferencesFlow,
    repository.customVectorAssetsFlow,
    packIconsFlow,
  ) { apps, project, prefs, customVecs, packIcons ->
    val target = apps.firstOrNull { it.packageName == packageName }
    AppDetailUiState(
      app = target,
      globalRecipe = project.globalRecipe,
      bakeShadow = prefs.bakeShadowOnExport,
      availableLibraryIcons = customVecs + packIcons + BuiltinCraftGlyphs.items,
    )
  }.stateIn(
    scope = viewModelScope,
    started = SharingStarted.WhileSubscribed(5000),
    initialValue = AppDetailUiState(),
  )

  init {
    viewModelScope.launch {
      repository.catalogVersionFlow.collect {
        packIconsFlow.value = repository.loadAllPackCatalogIcons()
      }
    }
  }

  fun selectCandidate(candidateId: String) {
    viewModelScope.launch {
      repository.selectCandidateForApp(packageName, candidateId)
    }
  }

  fun importVectorAndBind(uri: Uri) {
    viewModelScope.launch {
      repository.importVectorFromUri(uri, bindToAppPackage = packageName)
        .onSuccess { item ->
          _events.tryEmit("已导入「${item.name}」并设为当前图标")
        }
        .onFailure { err ->
          _events.tryEmit(err.message ?: "矢量文件导入失败")
        }
    }
  }

  fun attachLibraryItem(item: CatalogIconItem) {
    viewModelScope.launch {
      when (item.sourceType) {
        IconSourceType.INSTALLED_PACK -> {
          repository.attachPackIconToApp(
            packageName = packageName,
            packPackageName = item.packPackageName.orEmpty(),
            packLabel = item.category,
            drawableName = item.drawableName.orEmpty(),
          )
        }
        IconSourceType.IMPORTED_PACK -> {
          repository.attachImportedPackIconToApp(
            packageName = packageName,
            packName = item.category,
            packPackageName = item.packPackageName.orEmpty(),
            drawableName = item.drawableName.orEmpty(),
            imagePath = item.imagePath.orEmpty(),
            sha256 = item.sha256,
          )
        }
        IconSourceType.VECTOR_CUSTOM, IconSourceType.BUILTIN_GLYPH -> {
          repository.attachVectorToApp(
            packageName = packageName,
            vectorAssetId = item.id,
            title = item.name,
            sourceType = item.sourceType,
          )
        }
        else -> Unit
      }
      _events.tryEmit("已应用「${item.name}」")
    }
  }

  fun resetToAutoRule() {
    viewModelScope.launch {
      repository.resetAppToAutoRule(packageName)
      _events.tryEmit("已恢复为全局自动适配规则")
    }
  }

  class Factory(
    private val packageName: String,
    private val repository: CraftIconRepository,
  ) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
      return AppDetailViewModel(packageName, repository) as T
    }
  }
}
