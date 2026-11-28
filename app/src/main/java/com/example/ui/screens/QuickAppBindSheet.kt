package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material3.AlertDialog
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
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.repository.CraftIconRepository
import com.example.domain.engine.PinyinSearchUtil
import com.example.domain.model.AdaptationStatus
import com.example.domain.model.AppAdaptationEntry
import com.example.domain.model.CraftStyleRecipe
import com.example.domain.model.ManagedIconPackSummary
import com.example.ui.components.CatalogIconImage
import com.example.ui.components.OriginalAppIconImage
import com.example.ui.theme.LocalCraftPalette
import com.example.ui.viewmodel.IconPackManagerViewModel
import com.example.ui.viewmodel.QuickAppBindUiState

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QuickAppBindSheet(
  state: QuickAppBindUiState,
  allPacks: List<ManagedIconPackSummary>,
  installedApps: List<AppAdaptationEntry>,
  repository: CraftIconRepository,
  viewModel: IconPackManagerViewModel,
  onDismiss: () -> Unit,
) {
  val palette = LocalCraftPalette.current
  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
  var showAppSelectorDialog by remember { mutableStateOf(false) }
  var iconQuery by remember { mutableStateOf("") }
  var selectedCategoryGroup by remember { mutableStateOf("全部") }

  val targetApp = remember(installedApps, state.targetAppPackage) {
    installedApps.firstOrNull { it.packageName == state.targetAppPackage }
      ?: installedApps.firstOrNull()
  }

  val packCategories = remember(allPacks) {
    listOf("全部") + allPacks.mapNotNull { it.categoryTag.takeIf(String::isNotBlank) }.distinct()
  }

  val displayedIcons = remember(state.loadedIcons, iconQuery, targetApp) {
    val targetLabel = targetApp?.appLabel.orEmpty()
    val targetPkg = targetApp?.packageName.orEmpty()
    val tailToken = targetPkg.substringAfterLast('.').lowercase()

    val base = if (iconQuery.isBlank()) {
      state.loadedIcons
    } else {
      state.loadedIcons.filter { PinyinSearchUtil.matches(it.pinyinKey, iconQuery) }
    }

    // Prioritize icons already mapped to target app or matching app name / package token
    base.sortedByDescending { item ->
      var score = 0
      if (targetPkg.isNotEmpty() && item.mappedPackages.contains(targetPkg)) score += 100
      if (targetLabel.isNotBlank() && item.name.contains(targetLabel, ignoreCase = true)) score += 50
      if (tailToken.length >= 3 && (item.drawableName?.contains(tailToken, ignoreCase = true) == true || item.name.contains(tailToken, ignoreCase = true))) {
        score += 30
      }
      score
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
            text = "多包快绑指定 App",
            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold),
            color = palette.textPrimary,
          )
          Text(
            text = "选定目标应用后，点击图标即可追加绑定并设为当前显示（同一应用可保留多款不重复图标）",
            style = MaterialTheme.typography.labelSmall,
            color = palette.textSecondary,
          )
        }
      }

      Spacer(modifier = Modifier.height(10.dp))

      // Target App Card
      Surface(
        shape = RoundedCornerShape(14.dp),
        color = palette.canvasBackground,
        border = BorderStroke(1.dp, palette.accent.copy(alpha = 0.45f)),
        modifier = Modifier
          .fillMaxWidth()
          .clickable { showAppSelectorDialog = true }
          .testTag("quick_bind_pick_app"),
      ) {
        Row(
          modifier = Modifier.padding(12.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          if (targetApp != null) {
            OriginalAppIconImage(
              packageName = targetApp.packageName,
              contentDescription = targetApp.appLabel,
              repository = repository,
              modifier = Modifier.size(40.dp),
            )
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
              Text(
                text = "目标应用：${targetApp.appLabel}",
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                color = palette.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
              Text(
                text = targetApp.packageName,
                style = MaterialTheme.typography.labelSmall,
                color = palette.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
            }
          } else {
            Icon(Icons.Rounded.Apps, contentDescription = null, tint = palette.accent)
            Spacer(modifier = Modifier.width(10.dp))
            Text("选择目标应用", modifier = Modifier.weight(1f))
          }
          OutlinedButton(onClick = { showAppSelectorDialog = true }) {
            Icon(Icons.Rounded.SwapHoriz, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(modifier = Modifier.width(4.dp))
            Text("切换 App")
          }
        }
      }

      Spacer(modifier = Modifier.height(8.dp))

      // Category quick filter for packs
      if (packCategories.size > 1) {
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          packCategories.forEach { cat ->
            FilterChip(
              selected = selectedCategoryGroup == cat,
              onClick = {
                selectedCategoryGroup = cat
                val packIdsForCat = if (cat == "全部") {
                  emptySet()
                } else {
                  allPacks.filter { it.categoryTag == cat }.map { it.packId }.toSet()
                }
                viewModel.setQuickBindPackIds(packIdsForCat)
              },
              label = { Text("归类：$cat", maxLines = 1) },
              colors = FilterChipDefaults.filterChipColors(
                selectedContainerColor = palette.accentSoft,
                selectedLabelColor = palette.accent,
              ),
            )
          }
        }
      }

      // Specific pack chips
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        FilterChip(
          selected = state.selectedPackIds.isEmpty(),
          onClick = {
            selectedCategoryGroup = "全部"
            viewModel.setQuickBindPackIds(emptySet())
          },
          label = { Text("全部已启用包") },
          colors = FilterChipDefaults.filterChipColors(
            selectedContainerColor = palette.accentSoft,
            selectedLabelColor = palette.accent,
          ),
        )
        allPacks.forEach { pack ->
          val checked = state.selectedPackIds.contains(pack.packId)
          FilterChip(
            selected = checked,
            onClick = {
              val next = state.selectedPackIds.toMutableSet()
              if (!next.add(pack.packId)) next.remove(pack.packId)
              viewModel.setQuickBindPackIds(next)
            },
            label = { Text(pack.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            colors = FilterChipDefaults.filterChipColors(
              selectedContainerColor = palette.accentSoft,
              selectedLabelColor = palette.accent,
            ),
          )
        }
      }

      Spacer(modifier = Modifier.height(6.dp))

      OutlinedTextField(
        value = iconQuery,
        onValueChange = { iconQuery = it },
        placeholder = { Text("搜索图标关键词 / 拼音 / 原生包名（支持多包联合搜索）") },
        singleLine = true,
        leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
        trailingIcon = {
          if (iconQuery.isNotEmpty()) {
            IconButton(onClick = { iconQuery = "" }) {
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

      if (state.isLoadingIcons) {
        Box(
          modifier = Modifier
            .fillMaxWidth()
            .height(260.dp),
          contentAlignment = Alignment.Center,
        ) {
          CircularProgressIndicator(color = palette.accent)
        }
      } else if (displayedIcons.isEmpty()) {
        Box(
          modifier = Modifier
            .fillMaxWidth()
            .height(260.dp),
          contentAlignment = Alignment.Center,
        ) {
          Text("所选图标包内暂无匹配图标", color = palette.textSecondary)
        }
      } else {
        LazyVerticalGrid(
          columns = GridCells.Adaptive(minSize = 80.dp),
          verticalArrangement = Arrangement.spacedBy(10.dp),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
          modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 200.dp, max = 360.dp),
        ) {
          items(displayedIcons.take(240), key = { it.id }) { item ->
            val isBoundToTarget = targetApp != null &&
              (item.mappedPackages.contains(targetApp.packageName) || state.justBoundIconId == item.id)
            Box(
              modifier = Modifier
                .clip(RoundedCornerShape(12.dp))
                .border(
                  width = if (isBoundToTarget) 1.5.dp else 0.6.dp,
                  color = if (isBoundToTarget) palette.accent else palette.hairline,
                  shape = RoundedCornerShape(12.dp),
                )
                .background(if (isBoundToTarget) palette.accentSoft.copy(alpha = 0.45f) else palette.canvasBackground)
                .clickable(enabled = targetApp != null) { viewModel.quickBindCatalogItem(item) }
                .padding(6.dp),
            ) {
              Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.fillMaxWidth(),
              ) {
                Box {
                  CatalogIconImage(
                    item = item,
                    recipe = CraftStyleRecipe(),
                    applyCraftFrame = false,
                    repository = repository,
                    modifier = Modifier.size(48.dp),
                  )
                  if (isBoundToTarget) {
                    Icon(
                      imageVector = Icons.Rounded.CheckCircle,
                      contentDescription = "已关联",
                      tint = palette.accent,
                      modifier = Modifier
                        .size(16.dp)
                        .align(Alignment.TopEnd)
                        .background(palette.cardSurface, CircleShape),
                    )
                  }
                }
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                  text = item.name,
                  style = MaterialTheme.typography.labelSmall,
                  color = palette.textPrimary,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
                Text(
                  text = item.category,
                  style = MaterialTheme.typography.labelSmall,
                  color = palette.textTertiary,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
              }
            }
          }
        }
      }
    }
  }

  if (showAppSelectorDialog) {
    var appQuery by remember { mutableStateOf("") }
    var onlyUnadapted by remember { mutableStateOf(false) }

    val matchingApps = remember(installedApps, appQuery, onlyUnadapted) {
      val base = if (onlyUnadapted) {
        installedApps.filter { it.status != AdaptationStatus.CUSTOM_OVERRIDDEN }
      } else {
        installedApps
      }
      if (appQuery.isBlank()) base.take(50)
      else base.filter { PinyinSearchUtil.matches(it.pinyinKey, appQuery) }.take(50)
    }

    AlertDialog(
      onDismissRequest = { showAppSelectorDialog = false },
      containerColor = palette.cardSurface,
      title = { Text("选择要关联的目标 App") },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          OutlinedTextField(
            value = appQuery,
            onValueChange = { appQuery = it },
            label = { Text("搜索应用名、拼音或包名") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
          )
          FilterChip(
            selected = onlyUnadapted,
            onClick = { onlyUnadapted = !onlyUnadapted },
            label = { Text("仅看尚未单独定制的应用") },
            colors = FilterChipDefaults.filterChipColors(
              selectedContainerColor = palette.accentSoft,
              selectedLabelColor = palette.accent,
            ),
          )
          LazyColumn(modifier = Modifier.height(260.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            items(matchingApps, key = { it.packageName }) { app ->
              Row(
                modifier = Modifier
                  .fillMaxWidth()
                  .clip(RoundedCornerShape(8.dp))
                  .clickable {
                    viewModel.selectQuickBindTargetApp(app.packageName)
                    showAppSelectorDialog = false
                  }
                  .padding(vertical = 6.dp, horizontal = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
              ) {
                OriginalAppIconImage(
                  packageName = app.packageName,
                  contentDescription = app.appLabel,
                  repository = repository,
                  modifier = Modifier.size(30.dp),
                )
                Spacer(modifier = Modifier.width(8.dp))
                Column(modifier = Modifier.weight(1f)) {
                  Text(app.appLabel, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                  Text(app.packageName, style = MaterialTheme.typography.labelSmall, color = palette.textTertiary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
              }
            }
          }
        }
      },
      confirmButton = {
        TextButton(onClick = { showAppSelectorDialog = false }) { Text("关闭") }
      },
    )
  }
}
