package com.example.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.FilterList
import androidx.compose.material.icons.rounded.Merge
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.repository.CraftIconRepository
import com.example.domain.model.ManagedIconPackSummary
import com.example.ui.theme.LocalCraftPalette
import com.example.ui.viewmodel.IconPackManagerUiState
import com.example.ui.viewmodel.IconPackManagerViewModel
import com.example.ui.viewmodel.PackSourceFilter
import kotlinx.coroutines.launch

@Composable
fun IconPackManagerScreen(
  uiState: IconPackManagerUiState,
  viewModel: IconPackManagerViewModel,
  repository: CraftIconRepository,
  modifier: Modifier = Modifier,
) {
  val palette = LocalCraftPalette.current
  var showSearch by remember { mutableStateOf(false) }
  var showMakerDialog by remember { mutableStateOf(false) }

  val packPicker = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.OpenDocument(),
  ) { uri ->
    uri?.let { viewModel.importPack(it) }
  }

  Box(
    modifier = modifier
      .fillMaxSize()
      .background(palette.canvasBackground),
  ) {
    Column(
      modifier = Modifier
        .fillMaxSize()
        .widthIn(max = 720.dp)
        .align(Alignment.TopCenter),
    ) {
      Box(
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = 16.dp, vertical = 10.dp),
      ) {
        Text(
          text = "图标包管理",
          style = MaterialTheme.typography.titleLarge,
          color = palette.textPrimary,
          modifier = Modifier.align(Alignment.Center),
        )
        IconButton(
          onClick = { showSearch = !showSearch },
          modifier = Modifier.align(Alignment.CenterEnd).testTag("pack_search_toggle"),
        ) {
          Icon(Icons.Rounded.Search, contentDescription = "搜索图标包", tint = palette.textPrimary)
        }
      }

      AnimatedVisibility(visible = showSearch) {
        OutlinedTextField(
          value = uiState.searchQuery,
          onValueChange = viewModel::updateSearchQuery,
          placeholder = { Text("搜索图标包名称或包名") },
          singleLine = true,
          shape = RoundedCornerShape(14.dp),
          colors = OutlinedTextFieldDefaults.colors(
            focusedContainerColor = palette.cardSurface,
            unfocusedContainerColor = palette.cardSurface,
            focusedBorderColor = palette.accent,
            unfocusedBorderColor = palette.hairline,
          ),
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
        )
      }

      Row(
        modifier = Modifier
          .fillMaxWidth()
          .horizontalScroll(rememberScrollState())
          .padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        QuickActionCapsule(
          icon = Icons.Rounded.UploadFile,
          label = "导入 APK/ZIP",
          onClick = { packPicker.launch(arrayOf("application/vnd.android.package-archive", "application/zip", "application/octet-stream", "*/*")) },
          testTag = "action_import_pack",
        )
        QuickActionCapsule(
          icon = Icons.Rounded.Merge,
          label = "多包合并",
          onClick = { },
          testTag = "action_merge_packs",
        )
        QuickActionCapsule(
          icon = Icons.Rounded.AutoFixHigh,
          label = "自制图标",
          onClick = { showMakerDialog = true },
          testTag = "action_custom_maker",
        )
      }

      Row(
        modifier = Modifier
          .fillMaxWidth()
          .horizontalScroll(rememberScrollState())
          .padding(horizontal = 16.dp, vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        PackSourceFilter.entries.forEach { f ->
          FilterChip(
            selected = uiState.sourceFilter == f,
            onClick = { viewModel.selectSourceFilter(f) },
            label = { Text(f.label) },
            colors = FilterChipDefaults.filterChipColors(
              selectedContainerColor = palette.accentSoft,
              selectedLabelColor = palette.accent,
            ),
          )
        }
        FilterChip(
          selected = uiState.onlyEnabled,
          onClick = { viewModel.toggleOnlyEnabled(!uiState.onlyEnabled) },
          label = { Text("仅已启用") },
        )
        FilterChip(
          selected = uiState.onlyHighMatch,
          onClick = { viewModel.toggleOnlyHighMatch(!uiState.onlyHighMatch) },
          label = { Text("高匹配≥40%") },
        )
        FilterChip(
          selected = uiState.onlyRedundant,
          onClick = { viewModel.toggleOnlyRedundant(!uiState.onlyRedundant) },
          label = { Text("含冗余") },
        )
      }

      if (uiState.isImporting) {
        LinearProgressIndicator(
          modifier = Modifier.fillMaxWidth().padding(top = 4.dp).height(2.dp),
          color = palette.accent,
        )
      }

      Spacer(modifier = Modifier.height(4.dp))

      if (uiState.packs.isEmpty()) {
        Box(
          modifier = Modifier.fillMaxSize().padding(32.dp),
          contentAlignment = Alignment.Center,
        ) {
          Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(Icons.Rounded.FilterList, contentDescription = null, tint = palette.textTertiary, modifier = Modifier.size(48.dp))
            Spacer(modifier = Modifier.height(12.dp))
            Text("暂无符合条件的图标包", style = MaterialTheme.typography.titleMedium, color = palette.textPrimary)
            Spacer(modifier = Modifier.height(6.dp))
            Text("点击上方「导入 APK/ZIP」按钮导入外部图标包，或刷新管理列表。", style = MaterialTheme.typography.bodyMedium, color = palette.textSecondary, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
          }
        }
      } else {
        LazyColumn(
          contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 96.dp),
          verticalArrangement = Arrangement.spacedBy(12.dp),
          modifier = Modifier.fillMaxSize(),
        ) {
          items(uiState.packs, key = { it.packId }) { pack ->
            ManagedPackCard(
              pack = pack,
              onToggleEnabled = { viewModel.togglePackEnabled(pack.packId, it) },
              onSetPreferred = { viewModel.setPreferred(pack.packId) },
              onPrune = { viewModel.pruneRedundant(pack.packId) },
              onDelete = { viewModel.deletePack(pack.packId) },
            )
          }
        }
      }
    }
  }

  if (showMakerDialog) {
    QuickIconMakerDialog(
      repository = repository,
      onDismiss = { showMakerDialog = false },
      onSuccess = { showMakerDialog = false },
    )
  }
}

@Composable
private fun QuickActionCapsule(
  icon: androidx.compose.ui.graphics.vector.ImageVector,
  label: String,
  onClick: () -> Unit,
  testTag: String,
) {
  val palette = LocalCraftPalette.current
  Surface(
    modifier = Modifier
      .clip(RoundedCornerShape(12.dp))
      .clickable(onClick = onClick)
      .testTag(testTag),
    shape = RoundedCornerShape(12.dp),
    color = palette.cardSurface,
    border = BorderStroke(0.8.dp, palette.hairline),
  ) {
    Row(
      modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Icon(imageVector = icon, contentDescription = null, tint = palette.accent, modifier = Modifier.size(18.dp))
      Spacer(modifier = Modifier.width(6.dp))
      Text(text = label, style = MaterialTheme.typography.labelLarge, color = palette.textPrimary)
    }
  }
}

@Composable
private fun ManagedPackCard(
  pack: ManagedIconPackSummary,
  onToggleEnabled: (Boolean) -> Unit,
  onSetPreferred: () -> Unit,
  onPrune: () -> Unit,
  onDelete: () -> Unit,
) {
  val palette = LocalCraftPalette.current
  Surface(
    modifier = Modifier.fillMaxWidth(),
    shape = RoundedCornerShape(16.dp),
    color = palette.cardSurface,
    border = BorderStroke(0.8.dp, palette.hairline),
  ) {
    Column(modifier = Modifier.padding(16.dp)) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
          Box(
            modifier = Modifier
              .size(40.dp)
              .clip(RoundedCornerShape(10.dp))
              .background(if (pack.isPreferred) palette.accentSoft else palette.segmentedTrack),
            contentAlignment = Alignment.Center,
          ) {
            Icon(
              imageVector = if (pack.isPreferred) Icons.Rounded.Star else Icons.Rounded.CheckCircle,
              contentDescription = null,
              tint = if (pack.isPreferred) palette.accent else palette.textSecondary,
              modifier = Modifier.size(20.dp),
            )
          }
          Spacer(modifier = Modifier.width(12.dp))
          Column {
            Text(
              text = pack.name,
              style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
              color = palette.textPrimary,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
              text = "${pack.sourceType} · ${pack.iconCount} 枚图标 · 匹配 ${pack.matchedAppCount} 个应用",
              style = MaterialTheme.typography.bodySmall,
              color = palette.textSecondary,
            )
          }
        }
        Switch(
          checked = pack.isEnabled,
          onCheckedChange = onToggleEnabled,
          colors = SwitchDefaults.colors(
            checkedThumbColor = Color.White,
            checkedTrackColor = palette.accent,
          ),
        )
      }

      Spacer(modifier = Modifier.height(10.dp))
      LinearProgressIndicator(
        progress = { pack.matchRatio },
        modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)),
        color = palette.accent,
        trackColor = palette.segmentedTrack,
      )
      Spacer(modifier = Modifier.height(8.dp))

      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          text = "覆盖率 ${(pack.matchRatio * 100).toInt()}% · 冗余未匹配 ${pack.redundantCount} · 重复 ${pack.duplicateCount}",
          style = MaterialTheme.typography.labelSmall,
          color = palette.textTertiary,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
          if (!pack.isPreferred) {
            TextButton(onClick = onSetPreferred) {
              Text("设为首选", style = MaterialTheme.typography.labelMedium, color = palette.accent)
            }
          }
          if (pack.redundantCount > 0) {
            TextButton(onClick = onPrune) {
              Text("一键瘦身", style = MaterialTheme.typography.labelMedium, color = palette.accent)
            }
          }
          TextButton(onClick = onDelete) {
            Text("删除", style = MaterialTheme.typography.labelMedium, color = palette.textTertiary)
          }
        }
      }
    }
  }
}

@Composable
private fun QuickIconMakerDialog(
  repository: CraftIconRepository,
  onDismiss: () -> Unit,
  onSuccess: (String) -> Unit,
) {
  val palette = LocalCraftPalette.current
  val scope = rememberCoroutineScope()
  var textInput by remember { mutableStateOf("") }
  var chosenBg by remember { mutableStateOf(0xFF284866L) }

  AlertDialog(
    onDismissRequest = onDismiss,
    containerColor = palette.cardSurface,
    title = { Text("极简造图器（文字徽章）") },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("输入 1~2 个字符或汉字，瞬间生成精致的莫兰迪/工坊风字标图标。", style = MaterialTheme.typography.bodyMedium, color = palette.textSecondary)
        OutlinedTextField(
          value = textInput,
          onValueChange = { textInput = it },
          label = { Text("图标文案（如 AI、Tool）") },
          singleLine = true,
        )
        Text("选择底板色系", style = MaterialTheme.typography.titleSmall)
        val swatches = listOf(0xFF284866L, 0xFFB8382CL, 0xFFB8863BL, 0xFF2E7D5BL, 0xFF4A3B6BL)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
          swatches.forEach { hex ->
            Box(
              modifier = Modifier
                .size(32.dp)
                .clip(CircleShape)
                .background(Color(hex))
                .border(BorderStroke(if (chosenBg == hex) 2.dp else 0.8.dp, palette.accent), CircleShape)
                .clickable { chosenBg = hex },
            )
          }
        }
      }
    },
    confirmButton = {
      Button(
        onClick = {
          if (textInput.isNotBlank()) {
            scope.launch {
              repository.createCustomTextBadge(textInput, chosenBg, null)
              onSuccess(textInput)
            }
          }
        },
        colors = ButtonDefaults.buttonColors(containerColor = palette.accent),
      ) {
        Text("生成并存入图库")
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss) { Text("取消") }
    },
  )
}
