package com.example.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Redo
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.GridOn
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.repository.CraftIconRepository
import com.example.domain.engine.PinyinSearchUtil
import com.example.domain.model.BadgeAccent
import com.example.domain.model.BaseShape
import com.example.domain.model.ForegroundFinish
import com.example.domain.model.SurfaceMaterial
import com.example.ui.components.CatalogIconImage
import com.example.ui.components.CraftSegmentedSwitch
import com.example.ui.theme.LocalCraftPalette
import com.example.ui.viewmodel.WorkbenchTab
import com.example.ui.viewmodel.WorkbenchUiState
import com.example.ui.viewmodel.WorkbenchViewModel

@Composable
fun WorkbenchScreen(
  uiState: WorkbenchUiState,
  viewModel: WorkbenchViewModel,
  repository: CraftIconRepository,
  onBack: () -> Unit,
) {
  val palette = LocalCraftPalette.current
  val snackbarHostState = remember { SnackbarHostState() }

  val vectorPicker = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.OpenDocument(),
  ) { uri ->
    uri?.let { viewModel.importCustomVector(it) }
  }

  LaunchedEffect(Unit) {
    viewModel.events.collect { msg -> snackbarHostState.showSnackbar(msg) }
  }

  Scaffold(
    containerColor = palette.canvasBackground,
    snackbarHost = { SnackbarHost(snackbarHostState) },
    contentWindowInsets = WindowInsets(0, 0, 0, 0),
  ) { innerPadding ->
    Box(
      modifier = Modifier
        .fillMaxSize()
        .padding(innerPadding)
        .windowInsetsPadding(WindowInsets.statusBars)
        .navigationBarsPadding(),
    ) {
      Column(
        modifier = Modifier
          .fillMaxSize()
          .widthIn(max = 720.dp)
          .align(Alignment.TopCenter),
      ) {
        // Top Workbench Toolbar
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 6.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          IconButton(onClick = onBack, modifier = Modifier.testTag("workbench_back_btn")) {
            Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "返回")
          }
          Column(modifier = Modifier.weight(1f)) {
            Text(
              text = uiState.appLabel.ifEmpty { "拟物精修台" },
              style = MaterialTheme.typography.titleMedium,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
            Text(
              text = "当前源：${uiState.sourceLabel}",
              style = MaterialTheme.typography.bodySmall,
              color = palette.textSecondary,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          }
          IconButton(onClick = viewModel::undo, enabled = uiState.canUndo) {
            Icon(Icons.AutoMirrored.Rounded.Undo, contentDescription = "撤销")
          }
          IconButton(onClick = viewModel::redo, enabled = uiState.canRedo) {
            Icon(Icons.AutoMirrored.Rounded.Redo, contentDescription = "重做")
          }
          Button(
            onClick = { viewModel.saveChanges(onBack) },
            shape = RoundedCornerShape(10.dp),
            colors = ButtonDefaults.buttonColors(containerColor = palette.accent, contentColor = Color.White),
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
            modifier = Modifier.padding(end = 6.dp).testTag("workbench_save_btn"),
          ) {
            Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(modifier = Modifier.width(4.dp))
            Text("保存")
          }
        }

        // Live Interactive Canvas Stage
        Surface(
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
          shape = RoundedCornerShape(20.dp),
          color = if (uiState.darkWallpaperPreview) Color(0xFF1F2229) else Color(0xFFEAE7DF),
          border = BorderStroke(0.8.dp, palette.hairline),
        ) {
          Box(
            modifier = Modifier
              .fillMaxWidth()
              .height(228.dp),
            contentAlignment = Alignment.Center,
          ) {
            if (uiState.showSafeZone) {
              Canvas(modifier = Modifier.size(180.dp)) {
                val guideColor = if (uiState.darkWallpaperPreview) Color(0x33FFFFFF) else Color(0x28000000)
                drawLine(guideColor, Offset(size.width / 2f, 0f), Offset(size.width / 2f, size.height), 1f)
                drawLine(guideColor, Offset(0f, size.height / 2f), Offset(size.width, size.height / 2f), 1f)
                drawCircle(guideColor, radius = size.minDimension * 0.36f, style = androidx.compose.ui.graphics.drawscope.Stroke(1f))
              }
            }

            uiState.previewBitmap?.let { bmp ->
              Image(
                bitmap = bmp,
                contentDescription = "拟物图标实时预览",
                modifier = Modifier.size(164.dp),
                contentScale = ContentScale.Fit,
              )
            }

            Row(
              modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(8.dp),
            ) {
              IconButton(onClick = viewModel::toggleSafeZone, modifier = Modifier.size(36.dp)) {
                Icon(
                  imageVector = Icons.Rounded.GridOn,
                  contentDescription = "安全线开关",
                  tint = if (uiState.showSafeZone) palette.accent else palette.textTertiary,
                  modifier = Modifier.size(18.dp),
                )
              }
              IconButton(onClick = viewModel::toggleWallpaperMode, modifier = Modifier.size(36.dp)) {
                Icon(
                  imageVector = if (uiState.darkWallpaperPreview) Icons.Rounded.LightMode else Icons.Rounded.DarkMode,
                  contentDescription = "明暗背景切换",
                  tint = if (uiState.darkWallpaperPreview) Color.White else palette.textPrimary,
                  modifier = Modifier.size(18.dp),
                )
              }
            }
          }
        }

        Spacer(modifier = Modifier.height(10.dp))

        CraftSegmentedSwitch(
          options = WorkbenchTab.entries,
          selected = uiState.activeTab,
          labelOf = { it.label },
          onSelect = viewModel::selectTab,
          height = 38.dp,
          modifier = Modifier.padding(horizontal = 16.dp),
          testTagPrefix = "wb_tab",
        )

        Spacer(modifier = Modifier.height(8.dp))

        // Tab Content Area
        Surface(
          modifier = Modifier
            .fillMaxWidth()
            .weight(1f)
            .padding(horizontal = 16.dp)
            .padding(bottom = 12.dp),
          shape = RoundedCornerShape(18.dp),
          color = palette.cardSurface,
          border = BorderStroke(0.8.dp, palette.hairline),
        ) {
          when (uiState.activeTab) {
            WorkbenchTab.SOURCE -> WorkbenchSourcePanel(
              uiState = uiState,
              repository = repository,
              onUseOriginal = viewModel::useOriginalAppIcon,
              onSelectItem = viewModel::selectCatalogSource,
              onUploadVector = {
                vectorPicker.launch(arrayOf("image/svg+xml", "text/xml", "application/xml", "*/*"))
              },
            )
            WorkbenchTab.PLATE -> WorkbenchPlatePanel(uiState, viewModel)
            WorkbenchTab.LIGHTING -> WorkbenchLightingPanel(uiState, viewModel)
            WorkbenchTab.TRANSFORM -> WorkbenchTransformPanel(uiState, viewModel)
          }
        }
      }
    }
  }
}

@Composable
private fun WorkbenchSourcePanel(
  uiState: WorkbenchUiState,
  repository: CraftIconRepository,
  onUseOriginal: () -> Unit,
  onSelectItem: (com.example.domain.model.CatalogIconItem) -> Unit,
  onUploadVector: () -> Unit,
) {
  val palette = LocalCraftPalette.current
  var query by remember { mutableStateOf("") }
  val filteredItems = remember(uiState.sourceItems, query) {
    if (query.isBlank()) uiState.sourceItems
    else uiState.sourceItems.filter { PinyinSearchUtil.matches(it.pinyinKey, query) }
  }

  Column(modifier = Modifier.fillMaxSize().padding(14.dp)) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      OutlinedButton(
        onClick = onUseOriginal,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.weight(1f).height(44.dp),
      ) {
        Icon(Icons.Rounded.Apps, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(modifier = Modifier.width(6.dp))
        Text("应用原图")
      }
      OutlinedButton(
        onClick = onUploadVector,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.weight(1f).height(44.dp),
      ) {
        Icon(Icons.Rounded.UploadFile, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(modifier = Modifier.width(6.dp))
        Text("上传 SVG/XML")
      }
    }
    Spacer(modifier = Modifier.height(8.dp))
    OutlinedTextField(
      value = query,
      onValueChange = { query = it },
      placeholder = { Text("搜索图标包或矢量资源 (${filteredItems.size})") },
      singleLine = true,
      leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null, modifier = Modifier.size(18.dp)) },
      trailingIcon = {
        if (query.isNotEmpty()) {
          IconButton(onClick = { query = "" }) {
            Icon(Icons.Rounded.Close, contentDescription = "清除")
          }
        }
      },
      shape = RoundedCornerShape(12.dp),
      colors = OutlinedTextFieldDefaults.colors(
        focusedContainerColor = palette.canvasBackground,
        unfocusedContainerColor = palette.canvasBackground,
        focusedBorderColor = palette.accent,
        unfocusedBorderColor = palette.hairline,
      ),
      modifier = Modifier.fillMaxWidth(),
    )
    Spacer(modifier = Modifier.height(8.dp))
    LazyVerticalGrid(
      columns = GridCells.Adaptive(minSize = 68.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      modifier = Modifier.fillMaxSize(),
    ) {
      items(filteredItems, key = { it.id }) { item ->
        val selected = uiState.sourceRef == item.sourceRef || uiState.vectorAssetId == item.id
        Column(
          horizontalAlignment = Alignment.CenterHorizontally,
          modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .background(if (selected) palette.accentSoft else Color.Transparent)
            .border(
              width = if (selected) 1.dp else 0.dp,
              color = if (selected) palette.accent else Color.Transparent,
              shape = RoundedCornerShape(12.dp),
            )
            .clickable { onSelectItem(item) }
            .padding(6.dp),
        ) {
          CatalogIconImage(
            item = item,
            recipe = uiState.recipe,
            applyCraftFrame = false,
            repository = repository,
            modifier = Modifier.size(44.dp),
          )
          Spacer(modifier = Modifier.height(4.dp))
          Text(
            text = item.name,
            style = MaterialTheme.typography.bodySmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }
      }
    }
  }
}

@Composable
private fun WorkbenchPlatePanel(uiState: WorkbenchUiState, viewModel: WorkbenchViewModel) {
  val palette = LocalCraftPalette.current
  val r = uiState.recipe
  Column(
    modifier = Modifier
      .fillMaxSize()
      .verticalScroll(rememberScrollState())
      .padding(16.dp),
    verticalArrangement = Arrangement.spacedBy(14.dp),
  ) {
    Text("底板器型", style = MaterialTheme.typography.titleSmall)
    Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      BaseShape.entries.forEach { shape ->
        FilterChip(
          selected = r.baseShape == shape,
          onClick = { viewModel.selectShape(shape) },
          label = { Text(shape.displayName) },
          colors = FilterChipDefaults.filterChipColors(selectedContainerColor = palette.accentSoft, selectedLabelColor = palette.accent),
        )
      }
    }

    Text("实体材质", style = MaterialTheme.typography.titleSmall)
    Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      SurfaceMaterial.entries.forEach { mat ->
        FilterChip(
          selected = r.material == mat,
          onClick = { viewModel.selectMaterial(mat) },
          label = { Text(mat.displayName) },
          colors = FilterChipDefaults.filterChipColors(selectedContainerColor = palette.accentSoft, selectedLabelColor = palette.accent),
        )
      }
    }

    Text("底板色彩", style = MaterialTheme.typography.titleSmall)
    val swatches = listOf(
      0xFFFCFBF8L, 0xFFEAE5DBL, 0xFFD9DCE0L, 0xFF25282EL,
      0xFF8A583BL, 0xFFC58A4BL, 0xFFB8382CL, 0xFF284866L,
      0xFF2E6B52L, 0xFF5A4E6CL,
    )
    Row(
      modifier = Modifier.horizontalScroll(rememberScrollState()),
      horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      swatches.forEach { hex ->
        val selected = r.baseColorArgb == hex
        Box(
          modifier = Modifier
            .size(34.dp)
            .clip(CircleShape)
            .background(Color(hex))
            .border(if (selected) 2.5.dp else 1.dp, if (selected) palette.accent else palette.hairline, CircleShape)
            .clickable { viewModel.updateRecipe { it.copy(baseColorArgb = hex) } },
        )
      }
    }
  }
}

@Composable
private fun WorkbenchLightingPanel(uiState: WorkbenchUiState, viewModel: WorkbenchViewModel) {
  val r = uiState.recipe
  Column(
    modifier = Modifier
      .fillMaxSize()
      .verticalScroll(rememberScrollState())
      .padding(16.dp),
    verticalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    WorkbenchSlider("高光倒角强度", r.bevelIntensity, 0f..1f) { v ->
      viewModel.updateRecipe(pushHistory = false) { it.copy(bevelIntensity = v) }
    }
    WorkbenchSlider("内凹/浮雕边缘", r.embossDepth, 0f..1f) { v ->
      viewModel.updateRecipe(pushHistory = false) { it.copy(embossDepth = v) }
    }
    WorkbenchSlider("前景落影深度", r.foregroundShadow, 0f..1f) { v ->
      viewModel.updateRecipe(pushHistory = false) { it.copy(foregroundShadow = v) }
    }
    WorkbenchSlider("表面材质纹理", r.textureGrain, 0f..1f) { v ->
      viewModel.updateRecipe(pushHistory = false) { it.copy(textureGrain = v) }
    }
  }
}

@Composable
private fun WorkbenchTransformPanel(uiState: WorkbenchUiState, viewModel: WorkbenchViewModel) {
  val palette = LocalCraftPalette.current
  val r = uiState.recipe
  Column(
    modifier = Modifier
      .fillMaxSize()
      .verticalScroll(rememberScrollState())
      .padding(16.dp),
    verticalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    Text("前景饰面模式", style = MaterialTheme.typography.titleSmall)
    Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      ForegroundFinish.entries.forEach { finish ->
        FilterChip(
          selected = r.finish == finish,
          onClick = { viewModel.selectFinish(finish) },
          label = { Text(finish.displayName) },
          colors = FilterChipDefaults.filterChipColors(selectedContainerColor = palette.accentSoft, selectedLabelColor = palette.accent),
        )
      }
    }

    Text("角落工艺铭牌", style = MaterialTheme.typography.titleSmall)
    Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      BadgeAccent.entries.forEach { badge ->
        FilterChip(
          selected = r.badgeAccent == badge,
          onClick = { viewModel.selectBadge(badge) },
          label = { Text(badge.displayName) },
          colors = FilterChipDefaults.filterChipColors(selectedContainerColor = palette.accentSoft, selectedLabelColor = palette.accent),
        )
      }
    }

    WorkbenchSlider("前景缩放", r.foregroundScale, 0.35f..0.95f) { v ->
      viewModel.updateRecipe(pushHistory = false) { it.copy(foregroundScale = v) }
    }
    WorkbenchSlider("水平偏移 X", r.offsetX, -0.4f..0.4f) { v ->
      viewModel.updateRecipe(pushHistory = false) { it.copy(offsetX = v) }
    }
    WorkbenchSlider("垂直偏移 Y", r.offsetY, -0.4f..0.4f) { v ->
      viewModel.updateRecipe(pushHistory = false) { it.copy(offsetY = v) }
    }
    WorkbenchSlider("旋转角度", r.rotationDegrees, -45f..45f, suffix = "°", scaleFactor = 1f) { v ->
      viewModel.updateRecipe(pushHistory = false) { it.copy(rotationDegrees = v) }
    }
  }
}

@Composable
private fun WorkbenchSlider(
  label: String,
  value: Float,
  range: ClosedFloatingPointRange<Float>,
  suffix: String = "%",
  scaleFactor: Float = 100f,
  onValueChange: (Float) -> Unit,
) {
  val palette = LocalCraftPalette.current
  Column {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Text(text = label, style = MaterialTheme.typography.titleSmall, color = palette.textPrimary)
      Text(
        text = "${(value * scaleFactor).toInt()}$suffix",
        style = MaterialTheme.typography.labelMedium,
        color = palette.accent,
      )
    }
    Slider(
      value = value,
      onValueChange = onValueChange,
      valueRange = range,
      colors = SliderDefaults.colors(
        thumbColor = palette.accent,
        activeTrackColor = palette.accent,
      ),
    )
  }
}
