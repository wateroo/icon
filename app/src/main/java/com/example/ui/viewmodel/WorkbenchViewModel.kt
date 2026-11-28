package com.example.ui.viewmodel

import android.net.Uri
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.repository.CraftIconRepository
import com.example.domain.engine.BuiltinCraftGlyphs
import com.example.domain.model.BadgeAccent
import com.example.domain.model.BaseShape
import com.example.domain.model.CatalogIconItem
import com.example.domain.model.CraftStyleRecipe
import com.example.domain.model.ForegroundFinish
import com.example.domain.model.IconLayerOverride
import com.example.domain.model.IconSourceType
import com.example.domain.model.IconStyleCandidate
import com.example.domain.model.SurfaceMaterial
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class WorkbenchTab(val label: String) {
  SOURCE("图标源"),
  PLATE("底板材质"),
  LIGHTING("光影浮雕"),
  TRANSFORM("构图饰面"),
}

@Immutable
data class WorkbenchUiState(
  val packageName: String = "",
  val appLabel: String = "",
  val activeTab: WorkbenchTab = WorkbenchTab.PLATE,
  val recipe: CraftStyleRecipe = CraftStyleRecipe(),
  val sourceType: IconSourceType = IconSourceType.AUTO_CRAFT,
  val sourceRef: String = "",
  val sourceLabel: String = "拟物自动规则",
  val packPackageName: String? = null,
  val drawableName: String? = null,
  val vectorAssetId: String? = null,
  val imagePath: String? = null,
  val previewBitmap: ImageBitmap? = null,
  val showSafeZone: Boolean = true,
  val darkWallpaperPreview: Boolean = false,
  val canUndo: Boolean = false,
  val canRedo: Boolean = false,
  val sourceItems: List<CatalogIconItem> = emptyList(),
  val isLoaded: Boolean = false,
)

class WorkbenchViewModel(
  private val packageName: String,
  private val repository: CraftIconRepository,
) : ViewModel() {

  private data class Snapshot(
    val recipe: CraftStyleRecipe,
    val sourceType: IconSourceType,
    val sourceRef: String,
    val sourceLabel: String,
    val packPackageName: String?,
    val drawableName: String?,
    val vectorAssetId: String?,
    val imagePath: String?,
  )

  private val undoStack = ArrayDeque<Snapshot>()
  private val redoStack = ArrayDeque<Snapshot>()
  private var renderJob: Job? = null

  private val _uiState = MutableStateFlow(WorkbenchUiState(packageName = packageName))
  val uiState: StateFlow<WorkbenchUiState> = _uiState

  private val _events = MutableSharedFlow<String>(extraBufferCapacity = 4)
  val events: SharedFlow<String> = _events.asSharedFlow()

  init {
    loadInitial()
  }

  private fun loadInitial() {
    viewModelScope.launch {
      val apps = repository.appAdaptationsFlow.first()
      val project = repository.activeProjectFlow.first()
      val customVectors = repository.customVectorAssetsFlow.first()
      val packIcons = repository.loadAllPackCatalogIcons()
      val entry = apps.firstOrNull { it.packageName == packageName }
      val cand = entry?.selectedCandidate
      val initialRecipe = cand?.override?.applyTo(project.globalRecipe) ?: project.globalRecipe

      _uiState.value = WorkbenchUiState(
        packageName = packageName,
        appLabel = entry?.appLabel ?: packageName,
        recipe = initialRecipe,
        sourceType = cand?.sourceType ?: IconSourceType.AUTO_CRAFT,
        sourceRef = cand?.sourceRef ?: packageName,
        sourceLabel = cand?.sourceLabel ?: "拟物自动规则",
        packPackageName = cand?.packPackageName,
        drawableName = cand?.drawableName,
        vectorAssetId = cand?.vectorAssetId,
        imagePath = cand?.imagePath,
        sourceItems = customVectors + packIcons + BuiltinCraftGlyphs.items,
        isLoaded = true,
      )
      schedulePreviewRender()
    }
  }

  fun selectTab(tab: WorkbenchTab) {
    _uiState.update { it.copy(activeTab = tab) }
  }

  fun toggleSafeZone() {
    _uiState.update { it.copy(showSafeZone = !it.showSafeZone) }
  }

  fun toggleWallpaperMode() {
    _uiState.update { it.copy(darkWallpaperPreview = !it.darkWallpaperPreview) }
  }

  fun updateRecipe(pushHistory: Boolean = true, transform: (CraftStyleRecipe) -> CraftStyleRecipe) {
    if (pushHistory) pushUndoSnapshot()
    _uiState.update { state -> state.copy(recipe = transform(state.recipe)) }
    schedulePreviewRender()
  }

  fun selectShape(shape: BaseShape) {
    updateRecipe { it.copy(baseShape = shape) }
  }

  fun selectMaterial(material: SurfaceMaterial) {
    updateRecipe {
      it.copy(
        material = material,
        baseColorArgb = material.defaultBaseHex,
        tintColorArgb = material.defaultTintHex,
      )
    }
  }

  fun selectFinish(finish: ForegroundFinish) {
    updateRecipe { it.copy(finish = finish) }
  }

  fun selectBadge(badge: BadgeAccent) {
    updateRecipe { it.copy(badgeAccent = badge) }
  }

  fun useOriginalAppIcon() {
    pushUndoSnapshot()
    _uiState.update {
      it.copy(
        sourceType = IconSourceType.AUTO_CRAFT,
        sourceRef = packageName,
        sourceLabel = "应用原图",
        packPackageName = null,
        drawableName = null,
        vectorAssetId = null,
        imagePath = null,
      )
    }
    schedulePreviewRender()
  }

  fun selectCatalogSource(item: CatalogIconItem) {
    pushUndoSnapshot()
    _uiState.update {
      it.copy(
        sourceType = item.sourceType,
        sourceRef = item.sourceRef,
        sourceLabel = item.name,
        packPackageName = item.packPackageName,
        drawableName = item.drawableName,
        vectorAssetId = if (item.sourceType == IconSourceType.VECTOR_CUSTOM || item.sourceType == IconSourceType.BUILTIN_GLYPH) item.id else null,
        imagePath = item.imagePath,
      )
    }
    schedulePreviewRender()
  }

  fun importCustomVector(uri: Uri) {
    viewModelScope.launch {
      repository.importVectorFromUri(uri)
        .onSuccess { item ->
          pushUndoSnapshot()
          _uiState.update { state ->
            state.copy(
              sourceType = IconSourceType.VECTOR_CUSTOM,
              sourceRef = item.id,
              sourceLabel = item.name,
              packPackageName = null,
              drawableName = null,
              vectorAssetId = item.id,
              imagePath = null,
              sourceItems = listOf(item) + state.sourceItems.filterNot { it.id == item.id },
            )
          }
          schedulePreviewRender()
          _events.tryEmit("已上传矢量图「${item.name}」")
        }
        .onFailure { err ->
          _events.tryEmit(err.message ?: "矢量图导入失败")
        }
    }
  }

  fun undo() {
    val prev = undoStack.removeLastOrNull() ?: return
    redoStack.addLast(currentSnapshot())
    applySnapshot(prev)
  }

  fun redo() {
    val next = redoStack.removeLastOrNull() ?: return
    undoStack.addLast(currentSnapshot())
    applySnapshot(next)
  }

  fun saveChanges(onSaved: () -> Unit) {
    viewModelScope.launch {
      val s = _uiState.value
      val r = s.recipe
      val override = IconLayerOverride(
        baseShape = r.baseShape,
        material = r.material,
        baseColorArgb = r.baseColorArgb,
        bevelIntensity = r.bevelIntensity,
        embossDepth = r.embossDepth,
        foregroundShadow = r.foregroundShadow,
        textureGrain = r.textureGrain,
        foregroundScale = r.foregroundScale,
        offsetX = r.offsetX,
        offsetY = r.offsetY,
        rotationDegrees = r.rotationDegrees,
        finish = r.finish,
        tintColorArgb = r.tintColorArgb,
        badgeAccent = r.badgeAccent,
      )
      repository.saveAppWorkbenchOverride(
        packageName = s.packageName,
        sourceType = s.sourceType,
        sourceRef = s.sourceRef,
        sourceLabel = s.sourceLabel,
        packPackageName = s.packPackageName,
        drawableName = s.drawableName,
        vectorAssetId = s.vectorAssetId,
        override = override,
        imagePath = s.imagePath,
      )
      _events.tryEmit("已保存「${s.appLabel}」精修方案")
      onSaved()
    }
  }

  private fun currentSnapshot(): Snapshot {
    val s = _uiState.value
    return Snapshot(
      recipe = s.recipe,
      sourceType = s.sourceType,
      sourceRef = s.sourceRef,
      sourceLabel = s.sourceLabel,
      packPackageName = s.packPackageName,
      drawableName = s.drawableName,
      vectorAssetId = s.vectorAssetId,
      imagePath = s.imagePath,
    )
  }

  private fun pushUndoSnapshot() {
    undoStack.addLast(currentSnapshot())
    if (undoStack.size > 30) undoStack.removeFirst()
    redoStack.clear()
    _uiState.update { it.copy(canUndo = undoStack.isNotEmpty(), canRedo = false) }
  }

  private fun applySnapshot(snap: Snapshot) {
    _uiState.update {
      it.copy(
        recipe = snap.recipe,
        sourceType = snap.sourceType,
        sourceRef = snap.sourceRef,
        sourceLabel = snap.sourceLabel,
        packPackageName = snap.packPackageName,
        drawableName = snap.drawableName,
        vectorAssetId = snap.vectorAssetId,
        imagePath = snap.imagePath,
        canUndo = undoStack.isNotEmpty(),
        canRedo = redoStack.isNotEmpty(),
      )
    }
    schedulePreviewRender()
  }

  private fun schedulePreviewRender() {
    renderJob?.cancel()
    renderJob = viewModelScope.launch(Dispatchers.Default) {
      val s = _uiState.value
      val cand = IconStyleCandidate(
        candidateId = "wb_preview",
        title = s.appLabel,
        sourceType = s.sourceType,
        sourceRef = s.sourceRef,
        sourceLabel = s.sourceLabel,
        packPackageName = s.packPackageName,
        drawableName = s.drawableName,
        vectorAssetId = s.vectorAssetId,
        imagePath = s.imagePath,
      )
      val bmp = repository.renderCandidateBitmap(
        appPackageName = s.packageName,
        candidate = cand,
        effectiveRecipe = s.recipe,
        sizePx = 320,
        bakeShadow = true,
      )
      if (bmp != null) {
        _uiState.update { it.copy(previewBitmap = bmp.asImageBitmap()) }
      }
    }
  }

  class Factory(
    private val packageName: String,
    private val repository: CraftIconRepository,
  ) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
      return WorkbenchViewModel(packageName, repository) as T
    }
  }
}
