package com.example.ui.viewmodel

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.repository.CraftIconRepository
import com.example.domain.model.AppAdaptationEntry
import com.example.domain.model.BaseShape
import com.example.domain.model.BuiltInCraftPresets
import com.example.domain.model.CraftStyleRecipe
import com.example.domain.model.ForegroundFinish
import com.example.domain.model.IconPackProject
import com.example.domain.model.SurfaceMaterial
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
data class StudioUiState(
  val activeProject: IconPackProject = IconPackProject(),
  val projects: List<IconPackProject> = emptyList(),
  val presets: List<CraftStyleRecipe> = BuiltInCraftPresets.all,
  val previewApps: List<AppAdaptationEntry> = emptyList(),
  val bakeShadow: Boolean = true,
  val darkDesktopWallpaper: Boolean = false,
  val isAdaptingAll: Boolean = false,
)

class StudioViewModel(
  private val repository: CraftIconRepository,
) : ViewModel() {

  private val darkWallpaperFlow = MutableStateFlow(false)
  private val adaptingFlow = MutableStateFlow(false)

  private val _events = MutableSharedFlow<String>(extraBufferCapacity = 4)
  val events: SharedFlow<String> = _events.asSharedFlow()

  val uiState: StateFlow<StudioUiState> = combine(
    repository.activeProjectFlow,
    repository.allProjectsFlow,
    repository.appAdaptationsFlow,
    repository.preferencesFlow,
    combine(darkWallpaperFlow, adaptingFlow) { wall, adapt -> wall to adapt },
  ) { active, allProjects, apps, prefs, (darkWall, adapting) ->
    StudioUiState(
      activeProject = active,
      projects = allProjects,
      previewApps = apps.take(12),
      bakeShadow = prefs.bakeShadowOnExport,
      darkDesktopWallpaper = darkWall,
      isAdaptingAll = adapting,
    )
  }.stateIn(
    scope = viewModelScope,
    started = SharingStarted.WhileSubscribed(5000),
    initialValue = StudioUiState(),
  )

  fun applyPreset(preset: CraftStyleRecipe) {
    viewModelScope.launch {
      repository.updateGlobalRecipe(preset)
      _events.tryEmit("已切换全局规则「${preset.name}」")
    }
  }

  fun updateShape(shape: BaseShape) {
    val current = uiState.value.activeProject.globalRecipe
    viewModelScope.launch {
      repository.updateGlobalRecipe(current.copy(baseShape = shape))
    }
  }

  fun updateMaterial(material: SurfaceMaterial) {
    val current = uiState.value.activeProject.globalRecipe
    viewModelScope.launch {
      repository.updateGlobalRecipe(
        current.copy(
          material = material,
          baseColorArgb = material.defaultBaseHex,
          tintColorArgb = material.defaultTintHex,
        ),
      )
    }
  }

  fun updateFinish(finish: ForegroundFinish) {
    val current = uiState.value.activeProject.globalRecipe
    viewModelScope.launch {
      repository.updateGlobalRecipe(current.copy(finish = finish))
    }
  }

  fun updateBaseColor(colorArgb: Long) {
    val current = uiState.value.activeProject.globalRecipe
    viewModelScope.launch {
      repository.updateGlobalRecipe(current.copy(baseColorArgb = colorArgb))
    }
  }

  fun updateForegroundScale(scale: Float) {
    val current = uiState.value.activeProject.globalRecipe
    viewModelScope.launch {
      repository.updateGlobalRecipe(current.copy(foregroundScale = scale))
    }
  }

  fun toggleDesktopWallpaper() {
    darkWallpaperFlow.value = !darkWallpaperFlow.value
  }

  fun runAutoAdaptAll(resetOverrides: Boolean = false) {
    if (adaptingFlow.value) return
    viewModelScope.launch {
      adaptingFlow.value = true
      val count = repository.syncAndAutoAdaptApps(forceResetAuto = resetOverrides)
      adaptingFlow.value = false
      _events.tryEmit("已完成全机 $count 个应用的拟物自动适配")
    }
  }

  fun createProject(name: String, preset: CraftStyleRecipe) {
    viewModelScope.launch {
      repository.createProject(name, preset)
      _events.tryEmit("已新建图标包工程「$name」")
    }
  }

  fun switchProject(id: String) {
    viewModelScope.launch {
      repository.switchActiveProject(id)
    }
  }

  class Factory(private val repository: CraftIconRepository) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
      return StudioViewModel(repository) as T
    }
  }
}
