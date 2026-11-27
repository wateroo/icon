package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.repository.CraftIconRepository
import com.example.domain.model.BaseShape
import com.example.domain.model.BuiltInCraftPresets
import com.example.domain.model.ForegroundFinish
import com.example.domain.model.SurfaceMaterial
import com.example.ui.components.CraftCandidateIconImage
import com.example.ui.theme.LocalCraftPalette
import com.example.ui.viewmodel.StudioUiState
import com.example.ui.viewmodel.StudioViewModel

@Composable
fun StudioRulesScreen(
  uiState: StudioUiState,
  viewModel: StudioViewModel,
  repository: CraftIconRepository,
  onOpenAppDetail: (String) -> Unit,
  modifier: Modifier = Modifier,
) {
  val palette = LocalCraftPalette.current
  val recipe = uiState.activeProject.globalRecipe
  var showNewProjectDialog by remember { mutableStateOf(false) }

  Box(
    modifier = modifier
      .fillMaxSize()
      .background(palette.canvasBackground),
  ) {
    LazyColumn(
      contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 92.dp),
      verticalArrangement = Arrangement.spacedBy(14.dp),
      modifier = Modifier
        .fillMaxSize()
        .widthIn(max = 720.dp)
        .align(Alignment.TopCenter),
    ) {
      // Top Title & Project Switcher
      item(key = "header") {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Column {
            Text(
              text = "工坊规则",
              style = MaterialTheme.typography.titleLarge,
              color = palette.textPrimary,
            )
            Text(
              text = "${uiState.activeProject.name} · 全局拟物工艺配方",
              style = MaterialTheme.typography.bodyMedium,
              color = palette.textSecondary,
            )
          }
          OutlinedButton(
            onClick = { showNewProjectDialog = true },
            shape = RoundedCornerShape(12.dp),
            border = BorderStroke(1.dp, palette.hairline),
            modifier = Modifier.testTag("new_project_btn"),
          ) {
            Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.width(4.dp))
            Text("新工程")
          }
        }
      }

      // Simulated Tactile Desktop Preview Card
      item(key = "desktop_preview") {
        val wallpaperBrush = if (uiState.darkDesktopWallpaper) {
          Brush.linearGradient(listOf(Color(0xFF1E222A), Color(0xFF2B313C), Color(0xFF191C22)))
        } else {
          Brush.linearGradient(listOf(Color(0xFFE7E2D8), Color(0xFFD7D0C3), Color(0xFFCBC3B4)))
        }
        Surface(
          modifier = Modifier.fillMaxWidth(),
          shape = RoundedCornerShape(18.dp),
          border = BorderStroke(0.8.dp, palette.hairline),
        ) {
          Column(
            modifier = Modifier
              .background(wallpaperBrush)
              .padding(16.dp),
          ) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Text(
                text = "模拟桌面预览",
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                color = if (uiState.darkDesktopWallpaper) Color.White else Color(0xFF2B2926),
              )
              IconButton(
                onClick = viewModel::toggleDesktopWallpaper,
                modifier = Modifier.size(36.dp).testTag("toggle_wallpaper_btn"),
              ) {
                Icon(
                  imageVector = if (uiState.darkDesktopWallpaper) Icons.Rounded.LightMode else Icons.Rounded.DarkMode,
                  contentDescription = "切换壁纸明暗",
                  tint = if (uiState.darkDesktopWallpaper) Color.White else Color(0xFF2B2926),
                )
              }
            }
            Spacer(modifier = Modifier.height(10.dp))

            val previewItems = uiState.previewApps.take(8)
            if (previewItems.isEmpty()) {
              Box(
                modifier = Modifier.fillMaxWidth().height(110.dp),
                contentAlignment = Alignment.Center,
              ) {
                Text(
                  text = "点击下方「一键全机自动适配」即可预览拟物桌面效果",
                  style = MaterialTheme.typography.bodyMedium,
                  color = if (uiState.darkDesktopWallpaper) Color.LightGray else Color(0xFF55524D),
                )
              }
            } else {
              Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                previewItems.chunked(4).forEach { rowItems ->
                  Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                  ) {
                    rowItems.forEach { entry ->
                      val cand = entry.selectedCandidate
                      Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                          .weight(1f)
                          .clip(RoundedCornerShape(12.dp))
                          .clickable { onOpenAppDetail(entry.packageName) }
                          .padding(4.dp),
                      ) {
                        if (cand != null) {
                          CraftCandidateIconImage(
                            appPackageName = entry.packageName,
                            candidate = cand,
                            globalRecipe = entry.effectiveRecipe,
                            bakeShadow = uiState.bakeShadow,
                            contentDescription = entry.appLabel,
                            repository = repository,
                            showBoxBorder = false,
                            modifier = Modifier.size(58.dp),
                          )
                        }
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                          text = entry.appLabel,
                          style = MaterialTheme.typography.bodySmall,
                          color = if (uiState.darkDesktopWallpaper) Color(0xFFEDEBE6) else Color(0xFF2B2926),
                          maxLines = 1,
                          overflow = TextOverflow.Ellipsis,
                          textAlign = TextAlign.Center,
                        )
                      }
                    }
                    repeat(4 - rowItems.size) {
                      Spacer(modifier = Modifier.weight(1f))
                    }
                  }
                }
              }
            }
          }
        }
      }

      // Auto-adapt batch action button
      item(key = "auto_adapt_btn") {
        Button(
          onClick = { viewModel.runAutoAdaptAll(resetOverrides = false) },
          enabled = !uiState.isAdaptingAll,
          shape = RoundedCornerShape(14.dp),
          colors = ButtonDefaults.buttonColors(
            containerColor = palette.accent,
            contentColor = Color.White,
          ),
          modifier = Modifier
            .fillMaxWidth()
            .height(52.dp)
            .testTag("studio_auto_adapt_btn"),
        ) {
          Icon(Icons.Rounded.AutoAwesome, contentDescription = null, modifier = Modifier.size(20.dp))
          Spacer(modifier = Modifier.width(8.dp))
          Text(
            text = if (uiState.isAdaptingAll) "正在按规则适配全机应用…" else "按当前拟物规则一键自动适配全机应用",
            style = MaterialTheme.typography.labelLarge,
          )
        }
      }

      // Preset Gallery
      item(key = "presets") {
        Surface(
          modifier = Modifier.fillMaxWidth(),
          shape = RoundedCornerShape(16.dp),
          color = palette.cardSurface,
          border = BorderStroke(0.8.dp, palette.hairline),
        ) {
          Column(modifier = Modifier.padding(16.dp)) {
            Text(
              text = "经典拟物工艺预设",
              style = MaterialTheme.typography.titleMedium,
              color = palette.textPrimary,
            )
            Spacer(modifier = Modifier.height(10.dp))
            Row(
              modifier = Modifier.horizontalScroll(rememberScrollState()),
              horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              uiState.presets.forEach { preset ->
                val selected = recipe.material == preset.material && recipe.baseShape == preset.baseShape
                FilterChip(
                  selected = selected,
                  onClick = { viewModel.applyPreset(preset) },
                  label = { Text(preset.name) },
                  leadingIcon = {
                    Box(
                      modifier = Modifier
                        .size(14.dp)
                        .clip(CircleShape)
                        .background(Color(preset.baseColorArgb))
                        .border(0.8.dp, palette.hairline, CircleShape),
                    )
                  },
                  colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = palette.accentSoft,
                    selectedLabelColor = palette.accent,
                  ),
                )
              }
            }
          }
        }
      }

      // Shape, Material, Finish & Scale Controls
      item(key = "global_controls") {
        Surface(
          modifier = Modifier.fillMaxWidth(),
          shape = RoundedCornerShape(16.dp),
          color = palette.cardSurface,
          border = BorderStroke(0.8.dp, palette.hairline),
        ) {
          Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
          ) {
            Text(
              text = "底板器型",
              style = MaterialTheme.typography.titleSmall,
              color = palette.textPrimary,
            )
            Row(
              modifier = Modifier.horizontalScroll(rememberScrollState()),
              horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              BaseShape.entries.forEach { shape ->
                FilterChip(
                  selected = recipe.baseShape == shape,
                  onClick = { viewModel.updateShape(shape) },
                  label = { Text(shape.displayName) },
                  colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = palette.accentSoft,
                    selectedLabelColor = palette.accent,
                  ),
                )
              }
            }

            Text(
              text = "表面材质",
              style = MaterialTheme.typography.titleSmall,
              color = palette.textPrimary,
            )
            Row(
              modifier = Modifier.horizontalScroll(rememberScrollState()),
              horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              SurfaceMaterial.entries.forEach { mat ->
                FilterChip(
                  selected = recipe.material == mat,
                  onClick = { viewModel.updateMaterial(mat) },
                  label = { Text(mat.displayName) },
                  colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = palette.accentSoft,
                    selectedLabelColor = palette.accent,
                  ),
                )
              }
            }

            Text(
              text = "前景工艺饰面",
              style = MaterialTheme.typography.titleSmall,
              color = palette.textPrimary,
            )
            Row(
              modifier = Modifier.horizontalScroll(rememberScrollState()),
              horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              ForegroundFinish.entries.forEach { finish ->
                FilterChip(
                  selected = recipe.finish == finish,
                  onClick = { viewModel.updateFinish(finish) },
                  label = { Text(finish.displayName) },
                  colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = palette.accentSoft,
                    selectedLabelColor = palette.accent,
                  ),
                )
              }
            }

            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Text(
                text = "全局前景缩放比例",
                style = MaterialTheme.typography.titleSmall,
                color = palette.textPrimary,
              )
              Text(
                text = "${(recipe.foregroundScale * 100).toInt()}%",
                style = MaterialTheme.typography.labelMedium,
                color = palette.accent,
              )
            }
            Slider(
              value = recipe.foregroundScale,
              onValueChange = viewModel::updateForegroundScale,
              valueRange = 0.38f..0.92f,
              colors = SliderDefaults.colors(
                thumbColor = palette.accent,
                activeTrackColor = palette.accent,
              ),
            )

            Text(
              text = "底板色系微调",
              style = MaterialTheme.typography.titleSmall,
              color = palette.textPrimary,
            )
            val swatches = listOf(
              0xFFFCFBF8L, 0xFFE8E4DCL, 0xFFD9DCE0L, 0xFF25282EL,
              0xFF8A583BL, 0xFFC58A4BL, 0xFFB8382CL, 0xFF284866L,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
              swatches.forEach { hex ->
                val isCurrent = recipe.baseColorArgb == hex
                Box(
                  modifier = Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .background(Color(hex))
                    .border(
                      width = if (isCurrent) 2.5.dp else 1.dp,
                      color = if (isCurrent) palette.accent else palette.hairline,
                      shape = CircleShape,
                    )
                    .clickable { viewModel.updateBaseColor(hex) },
                )
              }
            }
          }
        }
      }
    }
  }

  if (showNewProjectDialog) {
    var nameInput by remember { mutableStateOf("") }
    var chosenPreset by remember { mutableStateOf(BuiltInCraftPresets.all.first()) }
    AlertDialog(
      onDismissRequest = { showNewProjectDialog = false },
      containerColor = palette.cardSurface,
      title = { Text("新建图标包工程") },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
          OutlinedTextField(
            value = nameInput,
            onValueChange = { nameInput = it },
            label = { Text("图标包名称") },
            placeholder = { Text("例如：匠心钛金图标包") },
            singleLine = true,
          )
          Text("初始拟物风格", style = MaterialTheme.typography.titleSmall)
          Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            BuiltInCraftPresets.all.forEach { p ->
              FilterChip(
                selected = chosenPreset.id == p.id,
                onClick = { chosenPreset = p },
                label = { Text(p.name) },
              )
            }
          }
        }
      },
      confirmButton = {
        TextButton(
          onClick = {
            viewModel.createProject(nameInput.ifBlank { "匠心新工程" }, chosenPreset)
            showNewProjectDialog = false
          },
        ) {
          Text("创建", color = palette.accent)
        }
      },
      dismissButton = {
        TextButton(onClick = { showNewProjectDialog = false }) {
          Text("取消")
        }
      },
    )
  }
}
