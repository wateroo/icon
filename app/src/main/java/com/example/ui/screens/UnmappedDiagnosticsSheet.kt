package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Verified
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.repository.CraftIconRepository
import com.example.domain.engine.PinyinSearchUtil
import com.example.domain.model.AppAdaptationEntry
import com.example.domain.model.CatalogIconItem
import com.example.domain.model.CraftStyleRecipe
import com.example.domain.model.IconSourceType
import com.example.domain.model.ManagedIconPackSummary
import com.example.domain.model.UnmappedIconDiagnosticItem
import com.example.ui.components.CatalogIconImage
import com.example.ui.theme.LocalCraftPalette
import com.example.ui.viewmodel.IconPackManagerViewModel
import com.example.ui.viewmodel.UnmappedDiagnosticsUiState
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UnmappedDiagnosticsSheet(
  state: UnmappedDiagnosticsUiState,
  localPacks: List<ManagedIconPackSummary>,
  installedApps: List<AppAdaptationEntry>,
  repository: CraftIconRepository,
  viewModel: IconPackManagerViewModel,
  onDismiss: () -> Unit,
) {
  val palette = LocalCraftPalette.current
  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
  var query by remember { mutableStateOf("") }
  var filterTab by remember { mutableIntStateOf(0) } // 0: 全部, 1: 有推测, 2: 无推测
  var manualTargetItem by remember { mutableStateOf<UnmappedIconDiagnosticItem?>(null) }
  var pendingBulkCleanMode by remember { mutableStateOf<Int?>(null) } // 1 = no suggestion, 2 = all

  val withSuggestion = remember(state.items) { state.items.filter { it.suggestions.isNotEmpty() } }
  val highConfidence = remember(state.items) { state.items.filter { it.hasHighConfidence } }
  val noSuggestion = remember(state.items) { state.items.filter { it.suggestions.isEmpty() } }

  val filtered = remember(state.items, withSuggestion, noSuggestion, filterTab, query) {
    val base = when (filterTab) {
      1 -> withSuggestion
      2 -> noSuggestion
      else -> state.items
    }
    if (query.isBlank()) base
    else {
      val q = query.lowercase(Locale.ROOT)
      base.filter { item ->
        item.title.lowercase(Locale.ROOT).contains(q) ||
          item.drawableName.lowercase(Locale.ROOT).contains(q) ||
          item.packName.lowercase(Locale.ROOT).contains(q) ||
          item.suggestions.any {
            it.appLabel.lowercase(Locale.ROOT).contains(q) ||
              it.packageName.lowercase(Locale.ROOT).contains(q)
          }
      }
    }
  }

  ModalBottomSheet(
    onDismissRequest = onDismiss,
    sheetState = sheetState,
    containerColor = palette.cardSurface,
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .navigationBarsPadding()
        .padding(horizontal = 16.dp)
        .padding(bottom = 20.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Column(modifier = Modifier.weight(1f)) {
          Text(
            text = "未匹配图标诊断",
            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold),
            color = palette.textPrimary,
          )
          Text(
            text = "智能推测所属包名 · 手动搜应用绑定或批量清理无效素材",
            style = MaterialTheme.typography.labelSmall,
            color = palette.textSecondary,
          )
        }
        IconButton(
          onClick = onDismiss,
          modifier = Modifier.minimumInteractiveComponentSize().testTag("diagnostics_close_btn"),
        ) {
          Icon(Icons.Rounded.Close, contentDescription = "关闭诊断面板", tint = palette.textSecondary)
        }
      }

      Spacer(modifier = Modifier.height(10.dp))

      // Pack Scope Selector
      if (localPacks.isNotEmpty()) {
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          FilterChip(
            selected = state.selectedPackId == null,
            onClick = { viewModel.switchDiagnosticsPack(null) },
            label = { Text("全部已启用导入包") },
            colors = FilterChipDefaults.filterChipColors(
              selectedContainerColor = palette.accentSoft,
              selectedLabelColor = palette.accent,
            ),
            modifier = Modifier.testTag("diag_scope_all"),
          )
          localPacks.forEach { p ->
            FilterChip(
              selected = state.selectedPackId == p.packId,
              onClick = { viewModel.switchDiagnosticsPack(p.packId) },
              label = { Text(p.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
              colors = FilterChipDefaults.filterChipColors(
                selectedContainerColor = palette.accentSoft,
                selectedLabelColor = palette.accent,
              ),
            )
          }
        }
        Spacer(modifier = Modifier.height(8.dp))
      }

      // Summary & Batch Actions Card
      Surface(
        shape = RoundedCornerShape(14.dp),
        color = palette.canvasBackground,
        border = BorderStroke(0.8.dp, palette.accent.copy(alpha = 0.25f)),
        modifier = Modifier.fillMaxWidth(),
      ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Text(
              text = "待诊断 ${state.items.size} 枚",
              style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
              color = palette.textPrimary,
            )
            Text(
              text = "可推测 ${withSuggestion.size} (高置信 ${highConfidence.size}) · 无线索 ${noSuggestion.size}",
              style = MaterialTheme.typography.labelSmall,
              color = palette.textSecondary,
            )
          }

          Row(
            modifier = Modifier
              .fillMaxWidth()
              .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            Button(
              onClick = { viewModel.applyHighConfidenceDiagnostics() },
              enabled = !state.isLoading && highConfidence.isNotEmpty(),
              colors = ButtonDefaults.buttonColors(containerColor = palette.accent),
              contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
              modifier = Modifier.testTag("diag_apply_high_confidence_btn"),
            ) {
              Icon(Icons.Rounded.AutoFixHigh, contentDescription = null, modifier = Modifier.size(16.dp))
              Spacer(modifier = Modifier.width(6.dp))
              Text("一键绑定高置信 (${highConfidence.size})", style = MaterialTheme.typography.labelMedium)
            }

            OutlinedButton(
              onClick = { pendingBulkCleanMode = 1 },
              enabled = !state.isLoading && noSuggestion.isNotEmpty(),
              contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
              modifier = Modifier.testTag("diag_clean_no_clue_btn"),
            ) {
              Icon(Icons.Rounded.DeleteOutline, contentDescription = null, modifier = Modifier.size(16.dp))
              Spacer(modifier = Modifier.width(4.dp))
              Text("剔除无线索 (${noSuggestion.size})", style = MaterialTheme.typography.labelMedium)
            }

            if (state.items.isNotEmpty()) {
              TextButton(
                onClick = { pendingBulkCleanMode = 2 },
                enabled = !state.isLoading,
                modifier = Modifier.testTag("diag_clean_all_btn"),
              ) {
                Text("清空全部未绑定", style = MaterialTheme.typography.labelMedium, color = palette.textTertiary)
              }
            }
          }
        }
      }

      Spacer(modifier = Modifier.height(8.dp))

      // Filter Chips & Search Bar
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        FilterChip(
          selected = filterTab == 0,
          onClick = { filterTab = 0 },
          label = { Text("全部 (${state.items.size})") },
          colors = FilterChipDefaults.filterChipColors(
            selectedContainerColor = palette.accentSoft,
            selectedLabelColor = palette.accent,
          ),
        )
        FilterChip(
          selected = filterTab == 1,
          onClick = { filterTab = 1 },
          label = { Text("有智能推测 (${withSuggestion.size})") },
          colors = FilterChipDefaults.filterChipColors(
            selectedContainerColor = palette.accentSoft,
            selectedLabelColor = palette.accent,
          ),
        )
        FilterChip(
          selected = filterTab == 2,
          onClick = { filterTab = 2 },
          label = { Text("无推测线索 (${noSuggestion.size})") },
          colors = FilterChipDefaults.filterChipColors(
            selectedContainerColor = palette.accentSoft,
            selectedLabelColor = palette.accent,
          ),
        )
      }

      Spacer(modifier = Modifier.height(6.dp))

      OutlinedTextField(
        value = query,
        onValueChange = { query = it },
        placeholder = { Text("搜索图标名称、文件名或推测应用包名") },
        singleLine = true,
        leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
        trailingIcon = {
          if (query.isNotEmpty()) {
            IconButton(onClick = { query = "" }) {
              Icon(Icons.Rounded.Close, contentDescription = "清除搜索")
            }
          }
        },
        shape = RoundedCornerShape(12.dp),
        colors = OutlinedTextFieldDefaults.colors(
          focusedBorderColor = palette.accent,
          unfocusedBorderColor = palette.hairline,
        ),
        modifier = Modifier.fillMaxWidth().testTag("diag_search_input"),
      )

      Spacer(modifier = Modifier.height(10.dp))

      when {
        state.isLoading -> {
          Box(
            modifier = Modifier.fillMaxWidth().height(320.dp),
            contentAlignment = Alignment.Center,
          ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
              CircularProgressIndicator(color = palette.accent)
              Spacer(modifier = Modifier.height(12.dp))
              Text("正在分析图标特征与跨包映射指纹...", style = MaterialTheme.typography.bodyMedium, color = palette.textSecondary)
            }
          }
        }
        filtered.isEmpty() -> {
          Box(
            modifier = Modifier.fillMaxWidth().height(280.dp).padding(24.dp),
            contentAlignment = Alignment.Center,
          ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
              Icon(
                imageVector = Icons.Rounded.CheckCircle,
                contentDescription = null,
                tint = palette.accent,
                modifier = Modifier.size(44.dp),
              )
              Spacer(modifier = Modifier.height(10.dp))
              Text(
                text = if (state.items.isEmpty()) "诊断完成，暂无未绑定图标！" else "当前筛选下没有匹配的图标项",
                style = MaterialTheme.typography.titleMedium,
                color = palette.textPrimary,
              )
              Spacer(modifier = Modifier.height(4.dp))
              Text(
                text = if (state.items.isEmpty()) "该范围内的所有图标均已完成包名绑定或已清理。" else "可切换上方的筛选条件或清空搜索关键词查看其他项。",
                style = MaterialTheme.typography.bodySmall,
                color = palette.textSecondary,
                textAlign = TextAlign.Center,
              )
            }
          }
        }
        else -> {
          LazyColumn(
            modifier = Modifier.fillMaxWidth().heightIn(min = 240.dp, max = 380.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            items(filtered, key = { it.entryId }) { item ->
              DiagnosticItemCard(
                item = item,
                repository = repository,
                onAcceptSuggestion = { pkg ->
                  viewModel.bindDiagnosticIcon(item.entryId, item.packId, pkg)
                },
                onManualBind = { manualTargetItem = item },
                onDeleteItem = {
                  viewModel.deleteDiagnosticIcon(item.entryId, item.packId)
                },
              )
            }
          }
        }
      }
    }
  }

  // Manual Search & Bind Dialog
  manualTargetItem?.let { targetItem ->
    ManualBindAppDialog(
      item = targetItem,
      installedApps = installedApps,
      onBindPackage = { pkg ->
        viewModel.bindDiagnosticIcon(targetItem.entryId, targetItem.packId, pkg)
        manualTargetItem = null
      },
      onDismiss = { manualTargetItem = null },
    )
  }

  // Bulk Clean Confirmation Dialog
  pendingBulkCleanMode?.let { mode ->
    val isAll = mode == 2
    val targetCount = if (isAll) state.items.size else noSuggestion.size
    AlertDialog(
      onDismissRequest = { pendingBulkCleanMode = null },
      containerColor = palette.cardSurface,
      title = { Text(if (isAll) "清空全部未绑定图标" else "剔除无线索无效图标") },
      text = {
        Text(
          text = if (isAll) {
            "确定从当前诊断范围移除全部 $targetCount 枚未绑定包名的图标吗？清理后图标包将仅保留已绑定应用的有效图标。"
          } else {
            "确定一键剔除 $targetCount 枚未能推测出任何应用线索的废弃/孤立图标吗？有推测线索的图标将保留供您核对。"
          },
          style = MaterialTheme.typography.bodyMedium,
          color = palette.textSecondary,
        )
      },
      confirmButton = {
        Button(
          onClick = {
            if (isAll) viewModel.deleteAllDiagnosticItems() else viewModel.deleteNoSuggestionDiagnostics()
            pendingBulkCleanMode = null
          },
          colors = ButtonDefaults.buttonColors(containerColor = palette.accent),
        ) {
          Text("确认剔除")
        }
      },
      dismissButton = {
        TextButton(onClick = { pendingBulkCleanMode = null }) { Text("取消") }
      },
    )
  }
}

@Composable
private fun DiagnosticItemCard(
  item: UnmappedIconDiagnosticItem,
  repository: CraftIconRepository,
  onAcceptSuggestion: (String) -> Unit,
  onManualBind: () -> Unit,
  onDeleteItem: () -> Unit,
) {
  val palette = LocalCraftPalette.current
  val catalogItem = remember(item.entryId) {
    CatalogIconItem(
      id = "diag_${item.entryId}",
      name = item.title,
      category = item.packName,
      pinyinKey = PinyinSearchUtil.buildSearchKey(item.title, item.drawableName),
      sourceType = IconSourceType.IMPORTED_PACK,
      sourceRef = "${item.packName}/${item.drawableName}",
      packPackageName = item.packPackageName,
      drawableName = item.drawableName,
      imagePath = item.imagePath,
    )
  }

  Surface(
    shape = RoundedCornerShape(14.dp),
    color = palette.canvasBackground,
    border = BorderStroke(0.7.dp, if (item.hasHighConfidence) palette.accent.copy(alpha = 0.35f) else palette.hairline),
    modifier = Modifier.fillMaxWidth().testTag("diag_item_card_${item.drawableName}"),
  ) {
    Column(
      modifier = Modifier.padding(12.dp),
      verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        CatalogIconImage(
          item = catalogItem,
          recipe = CraftStyleRecipe(),
          applyCraftFrame = false,
          repository = repository,
          modifier = Modifier.size(46.dp),
        )
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
          Text(
            text = item.title,
            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
            color = palette.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
          Text(
            text = "${item.drawableName} · ${item.packName}",
            style = MaterialTheme.typography.labelSmall,
            color = palette.textTertiary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }
        IconButton(
          onClick = onManualBind,
          modifier = Modifier.minimumInteractiveComponentSize().testTag("diag_manual_bind_${item.drawableName}"),
        ) {
          Icon(Icons.Rounded.Link, contentDescription = "手动搜索绑定包名", tint = palette.accent, modifier = Modifier.size(20.dp))
        }
        IconButton(
          onClick = onDeleteItem,
          modifier = Modifier.minimumInteractiveComponentSize().testTag("diag_delete_${item.drawableName}"),
        ) {
          Icon(Icons.Rounded.DeleteOutline, contentDescription = "剔除无效图标", tint = palette.textTertiary, modifier = Modifier.size(20.dp))
        }
      }

      if (item.suggestions.isNotEmpty()) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
          item.suggestions.take(2).forEachIndexed { idx, sug ->
            val isPrimary = idx == 0 && sug.confidenceScore >= 80
            Surface(
              shape = RoundedCornerShape(10.dp),
              color = if (isPrimary) palette.accentSoft else palette.cardSurface,
              border = BorderStroke(
                width = 0.6.dp,
                color = if (isPrimary) palette.accent.copy(alpha = 0.4f) else palette.hairline,
              ),
              modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .clickable { onAcceptSuggestion(sug.packageName) },
            ) {
              Row(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
              ) {
                Icon(
                  imageVector = if (isPrimary) Icons.Rounded.Verified else Icons.Rounded.AutoFixHigh,
                  contentDescription = null,
                  tint = if (isPrimary) palette.accent else palette.textSecondary,
                  modifier = Modifier.size(16.dp),
                )
                Spacer(modifier = Modifier.width(8.dp))
                Column(modifier = Modifier.weight(1f)) {
                  Text(
                    text = "推测: ${sug.appLabel} (${sug.confidenceScore}%)",
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                    color = palette.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                  )
                  Text(
                    text = "${sug.reason} · ${sug.packageName}",
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.textTertiary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                  )
                }
                Spacer(modifier = Modifier.width(6.dp))
                Surface(
                  shape = RoundedCornerShape(8.dp),
                  color = if (isPrimary) palette.accent else palette.segmentedTrack,
                ) {
                  Text(
                    text = "确认绑定",
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                    color = if (isPrimary) Color.White else palette.textPrimary,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                  )
                }
              }
            }
          }
        }
      } else {
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(palette.segmentedTrack.copy(alpha = 0.55f))
            .clickable { onManualBind() }
            .padding(horizontal = 10.dp, vertical = 6.dp),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Text(
            text = "未发现自动匹配线索（可能为废弃/备用图标）",
            style = MaterialTheme.typography.labelSmall,
            color = palette.textTertiary,
            modifier = Modifier.weight(1f),
          )
          Text(
            text = "手动搜索绑定 →",
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
            color = palette.accent,
          )
        }
      }
    }
  }
}

@Composable
private fun ManualBindAppDialog(
  item: UnmappedIconDiagnosticItem,
  installedApps: List<AppAdaptationEntry>,
  onBindPackage: (String) -> Unit,
  onDismiss: () -> Unit,
) {
  val palette = LocalCraftPalette.current
  var appQuery by remember { mutableStateOf("") }
  var manualPkg by remember { mutableStateOf(item.topSuggestion?.packageName ?: "") }

  val matchingApps = remember(installedApps, appQuery) {
    if (appQuery.isBlank()) installedApps.take(40)
    else installedApps.filter {
      PinyinSearchUtil.matches(it.pinyinKey, appQuery) ||
        it.appLabel.lowercase(Locale.ROOT).contains(appQuery.lowercase(Locale.ROOT)) ||
        it.packageName.lowercase(Locale.ROOT).contains(appQuery.lowercase(Locale.ROOT))
    }.take(40)
  }

  AlertDialog(
    onDismissRequest = onDismiss,
    containerColor = palette.cardSurface,
    title = { Text("为「${item.title}」手动绑定应用") },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
          text = "资源名：${item.drawableName}",
          style = MaterialTheme.typography.labelSmall,
          color = palette.textTertiary,
        )
        OutlinedTextField(
          value = appQuery,
          onValueChange = { appQuery = it },
          label = { Text("搜索本机应用名、拼音或包名") },
          singleLine = true,
          leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
          modifier = Modifier.fillMaxWidth().testTag("manual_bind_app_search"),
        )
        LazyColumn(
          modifier = Modifier.fillMaxWidth().height(190.dp),
          verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
          items(matchingApps, key = { it.packageName }) { app ->
            Row(
              modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .clickable { onBindPackage(app.packageName) }
                .padding(vertical = 8.dp, horizontal = 6.dp),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Text(
                text = app.appLabel,
                style = MaterialTheme.typography.bodyMedium,
                color = palette.textPrimary,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
              Spacer(modifier = Modifier.width(8.dp))
              Text(
                text = app.packageName,
                style = MaterialTheme.typography.labelSmall,
                color = palette.textTertiary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
            }
          }
        }
        OutlinedTextField(
          value = manualPkg,
          onValueChange = { manualPkg = it },
          label = { Text("或直接填写目标包名 (如 com.tencent.mm)") },
          singleLine = true,
          modifier = Modifier.fillMaxWidth().testTag("manual_bind_pkg_input"),
        )
      }
    },
    confirmButton = {
      Button(
        onClick = {
          if (manualPkg.isNotBlank()) {
            onBindPackage(manualPkg.trim())
          }
        },
        enabled = manualPkg.isNotBlank(),
        colors = ButtonDefaults.buttonColors(containerColor = palette.accent),
      ) {
        Text("确认绑定")
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss) { Text("取消") }
    },
  )
}
