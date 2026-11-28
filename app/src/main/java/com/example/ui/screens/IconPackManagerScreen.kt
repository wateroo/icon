package com.example.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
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
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.FilterList
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.ManageSearch
import androidx.compose.material.icons.rounded.Merge
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.local.db.ManagedPackIconEntity
import com.example.data.repository.CraftIconRepository
import com.example.domain.engine.PinyinSearchUtil
import com.example.domain.model.AppAdaptationEntry
import com.example.domain.model.CatalogIconItem
import com.example.domain.model.CraftStyleRecipe
import com.example.domain.model.IconSourceType
import com.example.domain.model.ManagedIconPackSummary
import com.example.ui.components.CatalogIconImage
import com.example.ui.theme.LocalCraftPalette
import com.example.ui.viewmodel.IconPackManagerUiState
import com.example.ui.viewmodel.IconPackManagerViewModel
import com.example.ui.viewmodel.PackSortBy
import com.example.ui.viewmodel.PackSourceFilter
import kotlinx.coroutines.launch
import java.util.Locale

@Composable
fun IconPackManagerScreen(
  uiState: IconPackManagerUiState,
  viewModel: IconPackManagerViewModel,
  repository: CraftIconRepository,
  modifier: Modifier = Modifier,
) {
  val palette = LocalCraftPalette.current
  val importProgress by viewModel.importProgressState.collectAsStateWithLifecycle()
  val diagnosticState by viewModel.diagnosticState.collectAsStateWithLifecycle()
  var showSearch by remember { mutableStateOf(false) }
  var showMakerDialog by remember { mutableStateOf(false) }
  var showMergeDialog by remember { mutableStateOf(false) }
  var sortMenuOpen by remember { mutableStateOf(false) }
  var browsingPack by remember { mutableStateOf<ManagedIconPackSummary?>(null) }

  val packPicker = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.OpenDocument(),
  ) { uri ->
    uri?.let { viewModel.importPack(it) }
  }

  val folderPicker = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.OpenDocumentTree(),
  ) { uri ->
    uri?.let { viewModel.importFolder(it) }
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
        Row(
          modifier = Modifier.align(Alignment.CenterEnd),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          IconButton(
            onClick = viewModel::refreshInstalledPacks,
            modifier = Modifier.testTag("pack_refresh_btn"),
          ) {
            Icon(Icons.Rounded.Refresh, contentDescription = "扫描本机图标包", tint = palette.textPrimary)
          }
          IconButton(
            onClick = { showSearch = !showSearch },
            modifier = Modifier.testTag("pack_search_toggle"),
          ) {
            Icon(
              imageVector = if (showSearch) Icons.Rounded.Close else Icons.Rounded.Search,
              contentDescription = "搜索图标包",
              tint = palette.textPrimary,
            )
          }
        }
      }

      AnimatedVisibility(visible = showSearch) {
        OutlinedTextField(
          value = uiState.searchQuery,
          onValueChange = viewModel::updateSearchQuery,
          placeholder = { Text("搜索图标包名称或包名") },
          singleLine = true,
          trailingIcon = {
            if (uiState.searchQuery.isNotEmpty()) {
              IconButton(onClick = { viewModel.updateSearchQuery("") }) {
                Icon(Icons.Rounded.Close, contentDescription = "清除")
              }
            }
          },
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
          label = "导入文件",
          onClick = { packPicker.launch(arrayOf("application/vnd.android.package-archive", "application/zip", "application/octet-stream", "*/*")) },
          testTag = "action_import_pack",
        )
        QuickActionCapsule(
          icon = Icons.Rounded.FolderOpen,
          label = "导入文件夹",
          onClick = { folderPicker.launch(null) },
          testTag = "action_import_folder",
        )
        QuickActionCapsule(
          icon = Icons.Rounded.Merge,
          label = "多包合并",
          onClick = { showMergeDialog = true },
          testTag = "action_merge_packs",
        )
        QuickActionCapsule(
          icon = Icons.Rounded.ManageSearch,
          label = "未匹配诊断",
          onClick = { viewModel.openDiagnostics(null) },
          testTag = "action_unmapped_diagnostics",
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
          colors = FilterChipDefaults.filterChipColors(
            selectedContainerColor = palette.accentSoft,
            selectedLabelColor = palette.accent,
          ),
        )
        FilterChip(
          selected = uiState.onlyHighMatch,
          onClick = { viewModel.toggleOnlyHighMatch(!uiState.onlyHighMatch) },
          label = { Text("高匹配≥40%") },
          colors = FilterChipDefaults.filterChipColors(
            selectedContainerColor = palette.accentSoft,
            selectedLabelColor = palette.accent,
          ),
        )
        FilterChip(
          selected = uiState.onlyRedundant,
          onClick = { viewModel.toggleOnlyRedundant(!uiState.onlyRedundant) },
          label = { Text("含冗余") },
          colors = FilterChipDefaults.filterChipColors(
            selectedContainerColor = palette.accentSoft,
            selectedLabelColor = palette.accent,
          ),
        )
        Box {
          FilterChip(
            selected = true,
            onClick = { sortMenuOpen = true },
            label = {
              Row(verticalAlignment = Alignment.CenterVertically) {
                Text("${uiState.sortBy.label}${if (uiState.isAscending) "↑" else "↓"}")
                Icon(Icons.Rounded.ArrowDropDown, contentDescription = null, modifier = Modifier.size(16.dp))
              }
            },
            colors = FilterChipDefaults.filterChipColors(
              selectedContainerColor = palette.segmentedTrack,
              selectedLabelColor = palette.textPrimary,
            ),
          )
          DropdownMenu(expanded = sortMenuOpen, onDismissRequest = { sortMenuOpen = false }) {
            PackSortBy.entries.forEach { s ->
              DropdownMenuItem(
                text = { Text(s.label) },
                onClick = {
                  viewModel.setSortBy(s)
                  sortMenuOpen = false
                },
              )
            }
          }
        }
      }

      if (importProgress.isBusy) {
        Column(
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
        ) {
          val msg = importProgress.message
          if (!msg.isNullOrBlank()) {
            Text(
              text = msg,
              style = MaterialTheme.typography.labelSmall,
              color = palette.accent,
              modifier = Modifier.padding(bottom = 4.dp),
            )
          }
          val prog = importProgress.progress
          if (prog != null) {
            LinearProgressIndicator(
              progress = { prog },
              modifier = Modifier.fillMaxWidth().height(3.dp),
              color = palette.accent,
            )
          } else {
            LinearProgressIndicator(
              modifier = Modifier.fillMaxWidth().height(2.dp),
              color = palette.accent,
            )
          }
        }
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
            Text(
              text = "可点击右上角刷新扫描设备已安装图标包，或点击「导入 APK/ZIP」从本地解包入库。",
              style = MaterialTheme.typography.bodyMedium,
              color = palette.textSecondary,
              textAlign = TextAlign.Center,
            )
            Spacer(modifier = Modifier.height(14.dp))
            OutlinedButton(onClick = viewModel::refreshInstalledPacks) {
              Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
              Spacer(modifier = Modifier.width(6.dp))
              Text("重新扫描本机图标包")
            }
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
              onCloneInstalled = { viewModel.cloneInstalledPack(pack.packageName) },
              onBrowseIcons = { browsingPack = pack },
              onDiagnose = { viewModel.openDiagnostics(pack.packId) },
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

  if (showMergeDialog) {
    MergePacksDialog(
      allPacks = uiState.allPacks,
      onDismiss = { showMergeDialog = false },
      onConfirmMerge = { ids, name, dedup, keepOnlyMapped, prune, disableSrc, deleteSrc, setPref ->
        viewModel.mergePacks(ids, name, dedup, keepOnlyMapped, prune, disableSrc, deleteSrc, setPref)
        showMergeDialog = false
      },
    )
  }

  browsingPack?.let { targetPack ->
    PackIconsBrowserSheet(
      pack = targetPack,
      viewModel = viewModel,
      repository = repository,
      installedApps = uiState.installedApps,
      onDismiss = { browsingPack = null },
    )
  }

  if (diagnosticState.isOpen) {
    UnmappedDiagnosticsSheet(
      state = diagnosticState,
      localPacks = uiState.allPacks.filter { !it.isInstalledSystemPack },
      installedApps = uiState.installedApps,
      repository = repository,
      viewModel = viewModel,
      onDismiss = { viewModel.closeDiagnostics() },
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
  onCloneInstalled: () -> Unit,
  onBrowseIcons: () -> Unit,
  onDiagnose: () -> Unit,
  onPrune: () -> Unit,
  onDelete: () -> Unit,
) {
  val palette = LocalCraftPalette.current
  val sourceLabel = when (pack.sourceType) {
    "INSTALLED" -> "设备已安装"
    "IMPORTED_APK" -> "APK/ZIP 导入"
    "CLONED_INSTALLED" -> "本地可编辑副本"
    "MERGED_PACK" -> "多包整合"
    "CUSTOM_STUDIO" -> "工坊自制"
    else -> pack.sourceType
  }

  Surface(
    modifier = Modifier
      .fillMaxWidth()
      .testTag("pack_card_${pack.packId}"),
    shape = RoundedCornerShape(16.dp),
    color = palette.cardSurface,
    border = BorderStroke(
      width = if (pack.isPreferred) 1.2.dp else 0.8.dp,
      color = if (pack.isPreferred) palette.accent.copy(alpha = 0.55f) else palette.hairline,
    ),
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
            Row(verticalAlignment = Alignment.CenterVertically) {
              Text(
                text = pack.name,
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                color = palette.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
              )
              Spacer(modifier = Modifier.width(6.dp))
              Surface(
                shape = RoundedCornerShape(6.dp),
                color = if (pack.isInstalledSystemPack) palette.segmentedTrack else palette.accentSoft,
              ) {
                Text(
                  text = sourceLabel,
                  style = MaterialTheme.typography.labelSmall,
                  color = if (pack.isInstalledSystemPack) palette.textSecondary else palette.accent,
                  modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                )
              }
            }
            Spacer(modifier = Modifier.height(2.dp))
            Text(
              text = "${pack.packageName} · ${pack.iconCount} 枚图标 · 匹配 ${pack.matchedAppCount} 个应用",
              style = MaterialTheme.typography.bodySmall,
              color = palette.textSecondary,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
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
          text = "匹配率 ${(pack.matchRatio * 100).toInt()}% · 未匹配 ${pack.redundantCount} · 重复 ${pack.duplicateCount}",
          style = MaterialTheme.typography.labelSmall,
          color = palette.textTertiary,
        )
      }

      Row(
        modifier = Modifier
          .fillMaxWidth()
          .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.End,
      ) {
        if (!pack.isPreferred) {
          TextButton(onClick = onSetPreferred) {
            Text("设为首选", style = MaterialTheme.typography.labelMedium, color = palette.accent)
          }
        } else {
          TextButton(onClick = onSetPreferred) {
            Text("首选生效中", style = MaterialTheme.typography.labelMedium, color = palette.accent)
          }
        }
        if (pack.isInstalledSystemPack) {
          TextButton(onClick = onCloneInstalled) {
            Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(14.dp), tint = palette.textPrimary)
            Spacer(modifier = Modifier.width(4.dp))
            Text("克隆可编辑", style = MaterialTheme.typography.labelMedium, color = palette.textPrimary)
          }
        } else {
          TextButton(onClick = onBrowseIcons) {
            Icon(Icons.Rounded.FolderOpen, contentDescription = null, modifier = Modifier.size(14.dp), tint = palette.textPrimary)
            Spacer(modifier = Modifier.width(4.dp))
            Text("管理图标", style = MaterialTheme.typography.labelMedium, color = palette.textPrimary)
          }
          if (pack.redundantCount > 0) {
            TextButton(onClick = onDiagnose) {
              Icon(Icons.Rounded.ManageSearch, contentDescription = null, modifier = Modifier.size(14.dp), tint = palette.accent)
              Spacer(modifier = Modifier.width(4.dp))
              Text("诊断修复", style = MaterialTheme.typography.labelMedium, color = palette.accent)
            }
            TextButton(onClick = onPrune) {
              Text("一键瘦身", style = MaterialTheme.typography.labelMedium, color = palette.textSecondary)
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
private fun MergePacksDialog(
  allPacks: List<ManagedIconPackSummary>,
  onDismiss: () -> Unit,
  onConfirmMerge: (
    selectedIds: List<String>,
    mergedName: String,
    dedupByHash: Boolean,
    keepOnlyMapped: Boolean,
    pruneUnmatched: Boolean,
    disableSourcePacks: Boolean,
    deleteSourcePacks: Boolean,
    setAsPreferred: Boolean,
  ) -> Unit,
) {
  val palette = LocalCraftPalette.current
  val selectedOrder = remember { mutableStateListOf<String>() }
  var mergedName by remember { mutableStateOf("匠心整合图标包") }
  var dedupByHash by remember { mutableStateOf(true) }
  var keepOnlyMapped by remember { mutableStateOf(true) }
  var pruneUnmatched by remember { mutableStateOf(false) }
  var setAsPreferred by remember { mutableStateOf(true) }
  var disableSourcePacks by remember { mutableStateOf(true) }
  var deleteSourcePacks by remember { mutableStateOf(false) }

  AlertDialog(
    onDismissRequest = onDismiss,
    containerColor = palette.cardSurface,
    title = { Text("多包优先级合并与去重") },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
          value = mergedName,
          onValueChange = { mergedName = it },
          label = { Text("整合包名称") },
          singleLine = true,
          modifier = Modifier.fillMaxWidth(),
        )
        Text(
          text = "勾选要合并的图标包（排名靠前优先覆盖同包名应用）：",
          style = MaterialTheme.typography.bodySmall,
          color = palette.textSecondary,
        )
        if (allPacks.size < 2) {
          Text("至少需要 2 个图标包（可先导入 APK 或保留已安装图标包）", color = palette.accent, style = MaterialTheme.typography.bodySmall)
        } else {
          LazyColumn(modifier = Modifier.height(180.dp)) {
            items(allPacks, key = { it.packId }) { p ->
              val idx = selectedOrder.indexOf(p.packId)
              val checked = idx >= 0
              Row(
                modifier = Modifier
                  .fillMaxWidth()
                  .clickable {
                    if (checked) selectedOrder.remove(p.packId) else selectedOrder.add(p.packId)
                  }
                  .padding(vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
              ) {
                Checkbox(
                  checked = checked,
                  onCheckedChange = {
                    if (it) selectedOrder.add(p.packId) else selectedOrder.remove(p.packId)
                  },
                )
                Column(modifier = Modifier.weight(1f)) {
                  Text(
                    text = if (checked) "${idx + 1}. ${p.name}" else p.name,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                  )
                  Text(
                    text = "${p.iconCount} 枚 · 匹配 ${p.matchedAppCount} 个应用",
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.textTertiary,
                  )
                }
                if (checked) {
                  IconButton(
                    onClick = {
                      if (idx > 0) {
                        val moved = selectedOrder.removeAt(idx)
                        selectedOrder.add(idx - 1, moved)
                      }
                    },
                    enabled = idx > 0,
                    modifier = Modifier.size(30.dp),
                  ) {
                    Icon(Icons.Rounded.ArrowUpward, contentDescription = "提高优先级", modifier = Modifier.size(16.dp))
                  }
                  IconButton(
                    onClick = {
                      if (idx < selectedOrder.lastIndex) {
                        val moved = selectedOrder.removeAt(idx)
                        selectedOrder.add(idx + 1, moved)
                      }
                    },
                    enabled = idx < selectedOrder.lastIndex,
                    modifier = Modifier.size(30.dp),
                  ) {
                    Icon(Icons.Rounded.ArrowDownward, contentDescription = "降低优先级", modifier = Modifier.size(16.dp))
                  }
                }
              }
            }
          }
        }

        Row(
          verticalAlignment = Alignment.CenterVertically,
          modifier = Modifier.fillMaxWidth().clickable { setAsPreferred = !setAsPreferred },
        ) {
          Checkbox(checked = setAsPreferred, onCheckedChange = { setAsPreferred = it })
          Spacer(modifier = Modifier.width(4.dp))
          Text("合并后自动设为首选图标包", style = MaterialTheme.typography.bodySmall, color = palette.textPrimary)
        }

        Row(
          verticalAlignment = Alignment.CenterVertically,
          modifier = Modifier.fillMaxWidth().clickable {
            if (!deleteSourcePacks) {
              disableSourcePacks = !disableSourcePacks
            }
          },
        ) {
          Checkbox(
            checked = disableSourcePacks || deleteSourcePacks,
            onCheckedChange = { if (!deleteSourcePacks) disableSourcePacks = it },
            enabled = !deleteSourcePacks,
          )
          Spacer(modifier = Modifier.width(4.dp))
          Text(
            "自动关闭被合并源包的启用开关",
            style = MaterialTheme.typography.bodySmall,
            color = if (!deleteSourcePacks) palette.textPrimary else palette.textTertiary,
          )
        }

        Row(
          verticalAlignment = Alignment.CenterVertically,
          modifier = Modifier.fillMaxWidth().clickable {
            deleteSourcePacks = !deleteSourcePacks
            if (deleteSourcePacks) disableSourcePacks = true
          },
        ) {
          Checkbox(
            checked = deleteSourcePacks,
            onCheckedChange = {
              deleteSourcePacks = it
              if (it) disableSourcePacks = true
            },
          )
          Spacer(modifier = Modifier.width(4.dp))
          Text("彻底移除被合并的源图标包 (本地导入包)", style = MaterialTheme.typography.bodySmall, color = palette.accent)
        }

        Row(
          verticalAlignment = Alignment.CenterVertically,
          modifier = Modifier.fillMaxWidth().clickable { dedupByHash = !dedupByHash },
        ) {
          Checkbox(checked = dedupByHash, onCheckedChange = { dedupByHash = it })
          Spacer(modifier = Modifier.width(4.dp))
          Text("跨包比对图片 SHA-256 去重并合并包名映射", style = MaterialTheme.typography.bodySmall)
        }

        Row(
          verticalAlignment = Alignment.CenterVertically,
          modifier = Modifier.fillMaxWidth().clickable { keepOnlyMapped = !keepOnlyMapped },
        ) {
          Checkbox(checked = keepOnlyMapped, onCheckedChange = { keepOnlyMapped = it })
          Spacer(modifier = Modifier.width(4.dp))
          Column {
            Text("仅保留有对应包名的有效图标 (推荐)", style = MaterialTheme.typography.bodySmall, color = palette.textPrimary)
            Text("自动过滤第三方包内置的无包名废弃素材，让图标包纯净高效", style = MaterialTheme.typography.labelSmall, color = palette.textTertiary)
          }
        }

        Row(
          verticalAlignment = Alignment.CenterVertically,
          modifier = Modifier.fillMaxWidth().clickable { pruneUnmatched = !pruneUnmatched },
        ) {
          Checkbox(checked = pruneUnmatched, onCheckedChange = { pruneUnmatched = it })
          Spacer(modifier = Modifier.width(4.dp))
          Text("进一步按本机已安装应用精简 (仅保留本机拥有的应用)", style = MaterialTheme.typography.bodySmall)
        }
      }
    },
    confirmButton = {
      Button(
        onClick = {
          onConfirmMerge(
            selectedOrder.toList(),
            mergedName,
            dedupByHash,
            keepOnlyMapped,
            pruneUnmatched,
            disableSourcePacks,
            deleteSourcePacks,
            setAsPreferred,
          )
        },
        enabled = selectedOrder.size >= 2,
        colors = ButtonDefaults.buttonColors(containerColor = palette.accent),
      ) {
        Text("开始合并")
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss) { Text("取消") }
    },
  )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PackIconsBrowserSheet(
  pack: ManagedIconPackSummary,
  viewModel: IconPackManagerViewModel,
  repository: CraftIconRepository,
  installedApps: List<AppAdaptationEntry>,
  onDismiss: () -> Unit,
) {
  val palette = LocalCraftPalette.current
  val icons by remember(pack.packId) { viewModel.observePackIcons(pack.packId) }
    .collectAsStateWithLifecycle(initialValue = emptyList())
  var query by remember { mutableStateOf("") }
  var filterTab by remember { mutableStateOf(0) } // 0: 全部, 1: 已绑定, 2: 未绑定
  var remappingIcon by remember { mutableStateOf<ManagedPackIconEntity?>(null) }
  var showCleanUnmappedConfirm by remember { mutableStateOf(false) }

  val mappedIcons = remember(icons) {
    icons.filter { it.mappedPackagesJson.isNotBlank() && it.mappedPackagesJson != "[]" }
  }
  val unmappedIcons = remember(icons) {
    icons.filter { it.mappedPackagesJson.isBlank() || it.mappedPackagesJson == "[]" }
  }

  val filtered = remember(icons, query, filterTab, mappedIcons, unmappedIcons) {
    val base = when (filterTab) {
      1 -> mappedIcons
      2 -> unmappedIcons
      else -> icons
    }
    if (query.isBlank()) base
    else {
      val q = query.lowercase(Locale.ROOT)
      base.filter {
        it.title.lowercase(Locale.ROOT).contains(q) ||
          it.drawableName.lowercase(Locale.ROOT).contains(q) ||
          it.mappedPackagesJson.lowercase(Locale.ROOT).contains(q)
      }
    }
  }

  ModalBottomSheet(
    onDismissRequest = onDismiss,
    containerColor = palette.cardSurface,
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 16.dp)
        .padding(bottom = 24.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Column(modifier = Modifier.weight(1f)) {
          Text(
            text = "${pack.name} · 图标管理",
            style = MaterialTheme.typography.titleMedium,
            color = palette.textPrimary,
          )
          Text(
            text = "共 ${icons.size} 枚 (已绑定 ${mappedIcons.size} · 未绑定 ${unmappedIcons.size})",
            style = MaterialTheme.typography.labelSmall,
            color = palette.textSecondary,
          )
        }
        if (unmappedIcons.isNotEmpty()) {
          Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            TextButton(
              onClick = {
                onDismiss()
                viewModel.openDiagnostics(pack.packId)
              },
              colors = ButtonDefaults.textButtonColors(contentColor = palette.accent),
            ) {
              Icon(Icons.Rounded.ManageSearch, contentDescription = null, modifier = Modifier.size(14.dp))
              Spacer(modifier = Modifier.width(2.dp))
              Text("诊断修复", style = MaterialTheme.typography.labelSmall)
            }
            TextButton(
              onClick = { showCleanUnmappedConfirm = true },
              colors = ButtonDefaults.textButtonColors(contentColor = palette.textTertiary),
            ) {
              Icon(Icons.Rounded.DeleteOutline, contentDescription = null, modifier = Modifier.size(14.dp))
              Spacer(modifier = Modifier.width(2.dp))
              Text("清理未绑定", style = MaterialTheme.typography.labelSmall)
            }
          }
        }
      }

      Spacer(modifier = Modifier.height(8.dp))

      Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        FilterChip(
          selected = filterTab == 0,
          onClick = { filterTab = 0 },
          label = { Text("全部 (${icons.size})") },
          colors = FilterChipDefaults.filterChipColors(
            selectedContainerColor = palette.accent.copy(alpha = 0.15f),
            selectedLabelColor = palette.accent,
          ),
        )
        FilterChip(
          selected = filterTab == 1,
          onClick = { filterTab = 1 },
          label = { Text("已绑定应用 (${mappedIcons.size})") },
          colors = FilterChipDefaults.filterChipColors(
            selectedContainerColor = palette.accent.copy(alpha = 0.15f),
            selectedLabelColor = palette.accent,
          ),
        )
        FilterChip(
          selected = filterTab == 2,
          onClick = { filterTab = 2 },
          label = { Text("未绑定包名 (${unmappedIcons.size})") },
          colors = FilterChipDefaults.filterChipColors(
            selectedContainerColor = palette.accent.copy(alpha = 0.15f),
            selectedLabelColor = palette.accent,
          ),
        )
      }

      Spacer(modifier = Modifier.height(8.dp))
      OutlinedTextField(
        value = query,
        onValueChange = { query = it },
        placeholder = { Text("搜索图标名称或已绑定包名") },
        singleLine = true,
        leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth(),
      )
      Spacer(modifier = Modifier.height(10.dp))
      LazyColumn(
        modifier = Modifier.height(360.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        items(filtered, key = { it.entryId }) { icon ->
          val catalogItem = remember(icon) {
            CatalogIconItem(
              id = "browse_${icon.entryId}",
              name = icon.title,
              category = pack.name,
              pinyinKey = PinyinSearchUtil.buildSearchKey(icon.title, icon.drawableName),
              sourceType = IconSourceType.IMPORTED_PACK,
              sourceRef = "${pack.name}/${icon.drawableName}",
              packPackageName = pack.packageName,
              drawableName = icon.drawableName,
              imagePath = icon.imagePath,
            )
          }
          Surface(
            shape = RoundedCornerShape(12.dp),
            color = palette.canvasBackground,
            border = BorderStroke(0.6.dp, palette.hairline),
          ) {
            Row(
              modifier = Modifier.fillMaxWidth().padding(10.dp),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              CatalogIconImage(
                item = catalogItem,
                recipe = CraftStyleRecipe(),
                applyCraftFrame = false,
                repository = repository,
                modifier = Modifier.size(44.dp),
              )
              Spacer(modifier = Modifier.width(12.dp))
              Column(modifier = Modifier.weight(1f)) {
                Text(icon.title, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                  text = icon.mappedPackagesJson.removePrefix("[").removeSuffix("]").replace("\"", "").ifBlank { "未绑定包名（可手动绑定）" },
                  style = MaterialTheme.typography.labelSmall,
                  color = palette.textTertiary,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
              }
              IconButton(onClick = { remappingIcon = icon }) {
                Icon(Icons.Rounded.Edit, contentDescription = "修改包名映射", tint = palette.accent, modifier = Modifier.size(18.dp))
              }
              IconButton(onClick = { viewModel.deletePackIcon(icon.entryId, pack.packId) }) {
                Icon(Icons.Rounded.DeleteOutline, contentDescription = "删除图标", tint = palette.textTertiary, modifier = Modifier.size(18.dp))
              }
            }
          }
        }
      }
    }
  }

  if (showCleanUnmappedConfirm) {
    AlertDialog(
      onDismissRequest = { showCleanUnmappedConfirm = false },
      containerColor = palette.cardSurface,
      title = { Text("清理未绑定包名图标") },
      text = {
        Text(
          "确定从该图标包中移除所有未绑定包名的 ${unmappedIcons.size} 枚图标吗？移除后图标包将仅保留已映射到应用的有效图标，包体积与列表都会更加轻快。",
          style = MaterialTheme.typography.bodyMedium,
          color = palette.textSecondary,
        )
      },
      confirmButton = {
        Button(
          onClick = {
            viewModel.cleanUnmappedIcons(pack.packId)
            showCleanUnmappedConfirm = false
          },
          colors = ButtonDefaults.buttonColors(containerColor = palette.accent),
        ) {
          Text("确认清理")
        }
      },
      dismissButton = {
        TextButton(onClick = { showCleanUnmappedConfirm = false }) { Text("取消") }
      },
    )
  }

  remappingIcon?.let { targetIcon ->
    var appQuery by remember { mutableStateOf("") }
    var manualPkg by remember { mutableStateOf("") }
    val matchingApps = remember(installedApps, appQuery) {
      if (appQuery.isBlank()) installedApps.take(25)
      else installedApps.filter { PinyinSearchUtil.matches(it.pinyinKey, appQuery) }.take(25)
    }

    AlertDialog(
      onDismissRequest = { remappingIcon = null },
      containerColor = palette.cardSurface,
      title = { Text("为「${targetIcon.title}」绑定应用") },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          OutlinedTextField(
            value = appQuery,
            onValueChange = { appQuery = it },
            label = { Text("搜索本机应用快速绑定") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
          )
          LazyColumn(modifier = Modifier.height(160.dp)) {
            items(matchingApps, key = { it.packageName }) { app ->
              Row(
                modifier = Modifier
                  .fillMaxWidth()
                  .clip(RoundedCornerShape(8.dp))
                  .clickable {
                    viewModel.remapIconTarget(targetIcon.entryId, pack.packId, app.packageName)
                    remappingIcon = null
                  }
                  .padding(vertical = 6.dp, horizontal = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
              ) {
                Text(app.appLabel, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                Text(app.packageName, style = MaterialTheme.typography.labelSmall, color = palette.textTertiary, maxLines = 1, overflow = TextOverflow.Ellipsis)
              }
            }
          }
          OutlinedTextField(
            value = manualPkg,
            onValueChange = { manualPkg = it },
            label = { Text("或直接输入包名（如 com.tencent.mm）") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
          )
        }
      },
      confirmButton = {
        TextButton(
          onClick = {
            if (manualPkg.isNotBlank()) {
              viewModel.remapIconTarget(targetIcon.entryId, pack.packId, manualPkg)
              remappingIcon = null
            }
          },
        ) {
          Text("绑定包名", color = palette.accent)
        }
      },
      dismissButton = {
        TextButton(onClick = { remappingIcon = null }) { Text("关闭") }
      },
    )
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
  var mode by remember { mutableStateOf(0) } // 0 = 文字徽章, 1 = 相册图片
  var textInput by remember { mutableStateOf("") }
  var chosenBg by remember { mutableStateOf(0xFF284866L) }
  var photoTitle by remember { mutableStateOf("相册定制图标") }
  var pickedUri by remember { mutableStateOf<Uri?>(null) }

  val photoPicker = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.PickVisualMedia(),
  ) { uri ->
    pickedUri = uri
  }

  AlertDialog(
    onDismissRequest = onDismiss,
    containerColor = palette.cardSurface,
    title = { Text("极简造图器") },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          FilterChip(
            selected = mode == 0,
            onClick = { mode = 0 },
            label = { Text("文字徽章") },
            colors = FilterChipDefaults.filterChipColors(selectedContainerColor = palette.accentSoft, selectedLabelColor = palette.accent),
          )
          FilterChip(
            selected = mode == 1,
            onClick = { mode = 1 },
            label = { Text("相册图片转图标") },
            colors = FilterChipDefaults.filterChipColors(selectedContainerColor = palette.accentSoft, selectedLabelColor = palette.accent),
          )
        }

        if (mode == 0) {
          Text("输入 1~2 个字符或汉字，生成工坊风文字图标并存入图库。", style = MaterialTheme.typography.bodySmall, color = palette.textSecondary)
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
                  .border(BorderStroke(if (chosenBg == hex) 2.5.dp else 0.8.dp, palette.accent), CircleShape)
                  .clickable { chosenBg = hex },
              )
            }
          }
        } else {
          Text("使用零权限系统相册选图，自动裁切留白并存入「工坊自制图标」供随时选用。", style = MaterialTheme.typography.bodySmall, color = palette.textSecondary)
          OutlinedButton(
            onClick = {
              photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            },
            modifier = Modifier.fillMaxWidth(),
          ) {
            Icon(Icons.Rounded.PhotoLibrary, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.width(6.dp))
            Text(if (pickedUri != null) "已选好图片（点击重选）" else "从相册挑选 PNG / JPG")
          }
          OutlinedTextField(
            value = photoTitle,
            onValueChange = { photoTitle = it },
            label = { Text("图标名称") },
            singleLine = true,
          )
        }
      }
    },
    confirmButton = {
      Button(
        onClick = {
          scope.launch {
            if (mode == 0 && textInput.isNotBlank()) {
              repository.createCustomTextBadge(textInput, chosenBg, null)
              onSuccess(textInput)
            } else if (mode == 1 && pickedUri != null) {
              repository.createCustomPhotoIcon(pickedUri!!, photoTitle, null)
              onSuccess(photoTitle)
            }
          }
        },
        enabled = (mode == 0 && textInput.isNotBlank()) || (mode == 1 && pickedUri != null),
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
