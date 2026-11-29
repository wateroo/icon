package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.FilterNone
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.repository.CraftIconRepository
import com.example.domain.engine.PinyinSearchUtil
import com.example.domain.model.CatalogIconItem
import com.example.domain.model.CraftStyleRecipe
import com.example.domain.model.DuplicateIconGroup
import com.example.domain.model.DuplicateIconMember
import com.example.domain.model.DuplicateReason
import com.example.domain.model.IconSourceType
import com.example.domain.model.ManagedIconPackSummary
import com.example.ui.components.CatalogIconImage
import com.example.ui.theme.LocalCraftPalette
import com.example.ui.viewmodel.DeduplicateCenterUiState
import com.example.ui.viewmodel.IconPackManagerViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DeduplicateCenterSheet(
  state: DeduplicateCenterUiState,
  localPacks: List<ManagedIconPackSummary>,
  repository: CraftIconRepository,
  viewModel: IconPackManagerViewModel,
  onDismiss: () -> Unit,
) {
  val palette = LocalCraftPalette.current
  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
  var reasonFilter by remember { mutableStateOf<DuplicateReason?>(null) }

  val filteredGroups = remember(state.groups, reasonFilter) {
    when (reasonFilter) {
      null -> state.groups
      DuplicateReason.EXACT_HASH -> state.groups.filter {
        it.reason == DuplicateReason.EXACT_HASH || it.reason == DuplicateReason.VISUAL_SIMILAR
      }
      DuplicateReason.VISUAL_SIMILAR -> state.groups.filter { it.reason == DuplicateReason.VISUAL_SIMILAR }
      DuplicateReason.SAME_APP_MULTIPLE -> state.groups.filter { it.reason == DuplicateReason.SAME_APP_MULTIPLE }
    }
  }

  val exactOrVisualCount = remember(state.groups) {
    state.groups.count { it.reason == DuplicateReason.EXACT_HASH || it.reason == DuplicateReason.VISUAL_SIMILAR }
  }
  val sameAppCount = remember(state.groups) {
    state.groups.count { it.reason == DuplicateReason.SAME_APP_MULTIPLE }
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
            text = "合并去重中心 · 图片去重",
            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold),
            color = palette.textPrimary,
          )
          Text(
            text = "基于 DCT 感知哈希 (pHash) 与 SHA-256 剔除重复图片，同时通过元数据保留同一应用的不同风格图标",
            style = MaterialTheme.typography.labelSmall,
            color = palette.textSecondary,
          )
        }
      }

      Spacer(modifier = Modifier.height(10.dp))

      Row(
        modifier = Modifier
          .fillMaxWidth()
          .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        FilterChip(
          selected = state.selectedPackId == null,
          onClick = { viewModel.switchDeduplicatePack(null) },
          label = { Text("全部已启用包") },
          colors = FilterChipDefaults.filterChipColors(
            selectedContainerColor = palette.accentSoft,
            selectedLabelColor = palette.accent,
          ),
        )
        localPacks.forEach { pack ->
          FilterChip(
            selected = state.selectedPackId == pack.packId,
            onClick = { viewModel.switchDeduplicatePack(pack.packId) },
            label = { Text(pack.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            colors = FilterChipDefaults.filterChipColors(
              selectedContainerColor = palette.accentSoft,
              selectedLabelColor = palette.accent,
            ),
          )
        }
      }

      Spacer(modifier = Modifier.height(6.dp))

      Row(
        modifier = Modifier
          .fillMaxWidth()
          .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        FilterChip(
          selected = reasonFilter == null,
          onClick = { reasonFilter = null },
          label = { Text("全部 (${state.groups.size})") },
          colors = FilterChipDefaults.filterChipColors(
            selectedContainerColor = palette.accentSoft,
            selectedLabelColor = palette.accent,
          ),
        )
        FilterChip(
          selected = reasonFilter == DuplicateReason.EXACT_HASH,
          onClick = { reasonFilter = DuplicateReason.EXACT_HASH },
          label = { Text("同图/视觉相似 ($exactOrVisualCount)") },
          colors = FilterChipDefaults.filterChipColors(
            selectedContainerColor = palette.accentSoft,
            selectedLabelColor = palette.accent,
          ),
        )
        FilterChip(
          selected = state.includeSameAppMultiple,
          onClick = {
            if (state.includeSameAppMultiple && reasonFilter == DuplicateReason.SAME_APP_MULTIPLE) {
              reasonFilter = null
            }
            viewModel.toggleIncludeSameAppMultiple()
          },
          label = {
            Text(
              if (state.includeSameAppMultiple) "已显示同应用多款 ($sameAppCount)" else "排查同应用多款(默认保留)",
            )
          },
          colors = FilterChipDefaults.filterChipColors(
            selectedContainerColor = palette.accentSoft,
            selectedLabelColor = palette.accent,
          ),
        )
        if (state.includeSameAppMultiple && sameAppCount > 0) {
          FilterChip(
            selected = reasonFilter == DuplicateReason.SAME_APP_MULTIPLE,
            onClick = { reasonFilter = DuplicateReason.SAME_APP_MULTIPLE },
            label = { Text("仅看同应用多款 ($sameAppCount)") },
            colors = FilterChipDefaults.filterChipColors(
              selectedContainerColor = palette.accentSoft,
              selectedLabelColor = palette.accent,
            ),
          )
        }
      }

      if (state.groups.isNotEmpty() && !state.isScanning) {
        Spacer(modifier = Modifier.height(10.dp))
        Button(
          onClick = { viewModel.applyAllDuplicateCleanup() },
          enabled = state.selectedRemoveEntryIds.isNotEmpty(),
          colors = ButtonDefaults.buttonColors(containerColor = palette.accent),
          shape = RoundedCornerShape(12.dp),
          modifier = Modifier
            .fillMaxWidth()
            .height(48.dp)
            .testTag("dedup_apply_all_btn"),
        ) {
          Icon(Icons.Rounded.AutoFixHigh, contentDescription = null, modifier = Modifier.size(18.dp))
          Spacer(modifier = Modifier.width(6.dp))
          Text("一键合并包名并去重 (清理 ${state.selectedRemoveEntryIds.size} 枚重复)")
        }
      }

      Spacer(modifier = Modifier.height(10.dp))

      if (state.isScanning) {
        Box(
          modifier = Modifier
            .fillMaxWidth()
            .height(220.dp),
          contentAlignment = Alignment.Center,
        ) {
          Column(horizontalAlignment = Alignment.CenterHorizontally) {
            CircularProgressIndicator(color = palette.accent)
            Spacer(modifier = Modifier.height(10.dp))
            Text("正在多线程计算图标哈希与视觉指纹...", style = MaterialTheme.typography.bodySmall, color = palette.textSecondary)
          }
        }
      } else if (filteredGroups.isEmpty()) {
        Box(
          modifier = Modifier
            .fillMaxWidth()
            .height(220.dp),
          contentAlignment = Alignment.Center,
        ) {
          Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = palette.accent, modifier = Modifier.size(44.dp))
            Spacer(modifier = Modifier.height(10.dp))
            Text("未发现重复图片", style = MaterialTheme.typography.titleMedium, color = palette.textPrimary)
            Spacer(modifier = Modifier.height(4.dp))
            Text(
              text = "当前图标包无相同或视觉相似的冗余图片，同应用的不同样式图标均已完整保留。",
              style = MaterialTheme.typography.bodySmall,
              color = palette.textSecondary,
            )
          }
        }
      } else {
        LazyColumn(
          modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 180.dp, max = 420.dp),
          verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          items(filteredGroups, key = { it.groupId }) { group ->
            DuplicateGroupCard(
              group = group,
              selectedRemoveIds = state.selectedRemoveEntryIds,
              repository = repository,
              onToggleRemove = { viewModel.toggleDuplicateEntryRemoval(it) },
              onCleanGroup = { viewModel.applySingleGroupDuplicateCleanup(group) },
            )
          }
        }
      }
    }
  }
}

@Composable
private fun DuplicateGroupCard(
  group: DuplicateIconGroup,
  selectedRemoveIds: Set<String>,
  repository: CraftIconRepository,
  onToggleRemove: (String) -> Unit,
  onCleanGroup: () -> Unit,
) {
  val palette = LocalCraftPalette.current
  Surface(
    shape = RoundedCornerShape(14.dp),
    color = palette.canvasBackground,
    border = BorderStroke(0.8.dp, palette.hairline),
    modifier = Modifier.fillMaxWidth(),
  ) {
    Column(modifier = Modifier.padding(12.dp)) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
          Icon(Icons.Rounded.FilterNone, contentDescription = null, tint = palette.accent, modifier = Modifier.size(16.dp))
          Spacer(modifier = Modifier.width(6.dp))
          Column {
            Text(
              text = group.reason.label,
              style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
              color = palette.accent,
            )
            Text(
              text = group.detailLabel,
              style = MaterialTheme.typography.labelSmall,
              color = palette.textSecondary,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          }
        }
        TextButton(onClick = onCleanGroup) {
          Icon(Icons.Rounded.DeleteSweep, contentDescription = null, modifier = Modifier.size(16.dp), tint = palette.accent)
          Spacer(modifier = Modifier.width(4.dp))
          Text("清理本组", style = MaterialTheme.typography.labelSmall, color = palette.accent)
        }
      }

      Spacer(modifier = Modifier.height(6.dp))

      DuplicateMemberRow(
        member = group.primary,
        isPrimary = true,
        isCheckedForRemoval = false,
        repository = repository,
        onToggle = {},
      )

      group.duplicates.forEach { dup ->
        Spacer(modifier = Modifier.height(4.dp))
        DuplicateMemberRow(
          member = dup,
          isPrimary = false,
          isCheckedForRemoval = selectedRemoveIds.contains(dup.entryId),
          repository = repository,
          onToggle = { onToggleRemove(dup.entryId) },
        )
      }
    }
  }
}

@Composable
private fun DuplicateMemberRow(
  member: DuplicateIconMember,
  isPrimary: Boolean,
  isCheckedForRemoval: Boolean,
  repository: CraftIconRepository,
  onToggle: () -> Unit,
) {
  val palette = LocalCraftPalette.current
  val catalogItem = remember(member.entryId) {
    CatalogIconItem(
      id = "dup_${member.entryId}",
      name = member.title,
      category = member.packName,
      pinyinKey = PinyinSearchUtil.buildSearchKey(member.title, member.drawableName),
      sourceType = IconSourceType.IMPORTED_PACK,
      sourceRef = "${member.packName}/${member.drawableName}",
      packPackageName = "",
      drawableName = member.drawableName,
      imagePath = member.imagePath,
    )
  }

  Surface(
    shape = RoundedCornerShape(10.dp),
    color = if (isPrimary) palette.accentSoft.copy(alpha = 0.45f) else palette.cardSurface,
    border = BorderStroke(0.6.dp, if (isPrimary) palette.accent.copy(alpha = 0.35f) else palette.hairline),
    modifier = Modifier
      .fillMaxWidth()
      .then(if (!isPrimary) Modifier.clickable(onClick = onToggle) else Modifier),
  ) {
    Row(
      modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      if (!isPrimary) {
        Checkbox(
          checked = isCheckedForRemoval,
          onCheckedChange = { onToggle() },
        )
      }
      CatalogIconImage(
        item = catalogItem,
        recipe = CraftStyleRecipe(),
        applyCraftFrame = false,
        repository = repository,
        modifier = Modifier.size(38.dp),
      )
      Spacer(modifier = Modifier.width(10.dp))
      Column(modifier = Modifier.weight(1f)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
          Text(
            text = member.title,
            style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
            color = palette.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
          )
          if (member.styleTag.isNotBlank() && member.styleTag != member.packName) {
            Spacer(modifier = Modifier.width(6.dp))
            Surface(
              shape = RoundedCornerShape(4.dp),
              color = palette.accentSoft,
            ) {
              Text(
                text = member.styleTag,
                style = MaterialTheme.typography.labelSmall,
                color = palette.accent,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
              )
            }
          }
          Spacer(modifier = Modifier.width(6.dp))
          Surface(
            shape = RoundedCornerShape(4.dp),
            color = if (isPrimary) palette.accent else palette.segmentedTrack,
          ) {
            Text(
              text = if (isPrimary) "保留首选" else "待移除",
              style = MaterialTheme.typography.labelSmall,
              color = if (isPrimary) palette.cardSurface else palette.textSecondary,
              modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
            )
          }
        }
        val sizeText = if (member.widthPx > 0) "${member.widthPx}×${member.heightPx}px · " else ""
        val originText = if (member.sourcePackName.isNotBlank() && member.sourcePackName != member.packName) {
          "${member.sourcePackName} · "
        } else {
          ""
        }
        val pHashText = if (member.pHashHex.isNotBlank()) " · pHash:${member.pHashHex.take(8)}" else ""
        val pkgsText = if (member.mappedPackages.isNotEmpty()) member.mappedPackages.joinToString(", ") else "未绑定包名"
        Text(
          text = "$sizeText$originText${member.packName} · $pkgsText$pHashText",
          style = MaterialTheme.typography.labelSmall,
          color = palette.textTertiary,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
    }
  }
}
