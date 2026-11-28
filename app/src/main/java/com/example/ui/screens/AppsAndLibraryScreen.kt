package com.example.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.repository.CraftIconRepository
import com.example.domain.model.CatalogIconItem
import com.example.domain.model.IconSourceType
import com.example.ui.components.CatalogIconImage
import com.example.ui.components.CraftSegmentedSwitch
import com.example.ui.components.DualAppComparisonCard
import com.example.ui.theme.LocalCraftPalette
import com.example.ui.viewmodel.AppListFilter
import com.example.ui.viewmodel.AppsAndVaultUiState
import com.example.ui.viewmodel.AppsAndVaultViewModel
import com.example.ui.viewmodel.AppsTopSegment
import com.example.ui.viewmodel.LibrarySourceFilter
import kotlinx.coroutines.launch

@Composable
fun AppsAndLibraryScreen(
  uiState: AppsAndVaultUiState,
  viewModel: AppsAndVaultViewModel,
  repository: CraftIconRepository,
  onOpenAppDetail: (String) -> Unit,
  modifier: Modifier = Modifier,
) {
  val palette = LocalCraftPalette.current
  val scope = rememberCoroutineScope()
  val appListState = rememberLazyListState()
  val gridState = rememberLazyGridState()

  var selectedCatalogItem by remember { mutableStateOf<CatalogIconItem?>(null) }

  val vectorPicker = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.OpenDocument(),
  ) { uri ->
    uri?.let { viewModel.importVectorUri(it) }
  }

  val showScrollToTop by remember(uiState.segment) {
    derivedStateOf {
      if (uiState.segment == AppsTopSegment.DEVICE_APPS) {
        appListState.firstVisibleItemIndex > 4
      } else {
        gridState.firstVisibleItemIndex > 8
      }
    }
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
      // Top Bar (centered title "应用" + search action)
      Box(
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = 16.dp, vertical = 10.dp),
      ) {
        Text(
          text = "应用",
          style = MaterialTheme.typography.titleLarge,
          color = palette.textPrimary,
          modifier = Modifier.align(Alignment.Center),
        )
        Row(
          modifier = Modifier.align(Alignment.CenterEnd),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          IconButton(
            onClick = { viewModel.toggleSearch(!uiState.isSearchExpanded) },
            modifier = Modifier.testTag("toggle_search_btn"),
          ) {
            Icon(
              imageVector = if (uiState.isSearchExpanded) Icons.Rounded.Close else Icons.Rounded.Search,
              contentDescription = "搜索应用或图标",
              tint = palette.textPrimary,
            )
          }
        }
      }

      AnimatedVisibility(visible = uiState.isSearchExpanded) {
        OutlinedTextField(
          value = uiState.searchQuery,
          onValueChange = viewModel::updateSearchQuery,
          placeholder = { Text("搜索应用名、拼音首字母或包名") },
          singleLine = true,
          leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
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
            .padding(horizontal = 16.dp)
            .padding(bottom = 10.dp)
            .testTag("apps_search_input"),
        )
      }

      // Top Segmented Control ("手机应用 | 本地图标库")
      CraftSegmentedSwitch(
        options = AppsTopSegment.entries,
        selected = uiState.segment,
        labelOf = { it.label },
        onSelect = viewModel::selectSegment,
        modifier = Modifier.padding(horizontal = 16.dp),
        testTagPrefix = "apps_top_seg",
      )

      if (uiState.isRefreshing) {
        LinearProgressIndicator(
          modifier = Modifier
            .fillMaxWidth()
            .padding(top = 6.dp)
            .height(2.dp),
          color = palette.accent,
          trackColor = palette.segmentedTrack,
        )
      } else {
        Spacer(modifier = Modifier.height(8.dp))
      }

      when (uiState.segment) {
        AppsTopSegment.DEVICE_APPS -> {
          DeviceAppsSubHeader(
            selectedFilter = uiState.appFilter,
            count = uiState.apps.size,
            onSelectFilter = viewModel::selectAppFilter,
            onRefresh = viewModel::refreshAll,
          )
          if (uiState.apps.isEmpty()) {
            EmptyStateCard(
              title = "暂无匹配的应用",
              subtitle = "可尝试清除搜索关键词，或点击刷新重新扫描本机已安装应用。",
              actionLabel = "刷新扫描",
              onAction = viewModel::refreshAll,
            )
          } else {
            LazyColumn(
              state = appListState,
              contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 92.dp),
              verticalArrangement = Arrangement.spacedBy(10.dp),
              modifier = Modifier.fillMaxSize(),
            ) {
              items(
                items = uiState.apps,
                key = { it.packageName },
                contentType = { "app_row" },
              ) { entry ->
                DualAppComparisonCard(
                  entry = entry,
                  bakeShadow = uiState.bakeShadow,
                  repository = repository,
                  onClick = { onOpenAppDetail(entry.packageName) },
                )
              }
            }
          }
        }

        AppsTopSegment.LOCAL_LIBRARY -> {
          CraftSegmentedSwitch(
            options = LibrarySourceFilter.entries,
            selected = uiState.librarySourceFilter,
            labelOf = { it.label },
            onSelect = viewModel::selectLibrarySourceFilter,
            height = 36.dp,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            testTagPrefix = "lib_source_seg",
          )

          LocalLibrarySubHeader(
            totalCount = uiState.libraryIcons.size,
            selectedCategory = uiState.libraryCategory,
            categories = uiState.availableCategories,
            onSelectCategory = viewModel::selectLibraryCategory,
            onRefresh = viewModel::refreshAll,
          )

          if (uiState.libraryIcons.isEmpty()) {
            EmptyStateCard(
              title = "当前分类暂无图标",
              subtitle = "点击右下角按钮上传标准 .svg 或 VectorDrawable .xml，或安装第三方图标包后刷新提取。",
              actionLabel = "上传 SVG / XML",
              onAction = { vectorPicker.launch(arrayOf("image/svg+xml", "text/xml", "application/xml", "*/*")) },
            )
          } else {
            LazyVerticalGrid(
              state = gridState,
              columns = GridCells.Adaptive(minSize = 78.dp),
              contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 96.dp),
              verticalArrangement = Arrangement.spacedBy(14.dp),
              horizontalArrangement = Arrangement.spacedBy(12.dp),
              modifier = Modifier.fillMaxSize(),
            ) {
              items(
                items = uiState.libraryIcons,
                key = { it.id },
                contentType = { "catalog_icon" },
              ) { item ->
                Column(
                  horizontalAlignment = Alignment.CenterHorizontally,
                  modifier = Modifier
                    .clip(RoundedCornerShape(14.dp))
                    .clickable { selectedCatalogItem = item }
                    .padding(4.dp)
                    .testTag("catalog_item_${item.id}"),
                ) {
                  CatalogIconImage(
                    item = item,
                    recipe = uiState.globalRecipe,
                    applyCraftFrame = item.sourceType != IconSourceType.INSTALLED_PACK && item.sourceType != IconSourceType.IMPORTED_PACK,
                    repository = repository,
                    modifier = Modifier.size(64.dp),
                  )
                  Spacer(modifier = Modifier.height(4.dp))
                  Text(
                    text = item.name,
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                  )
                }
              }
            }
          }
        }
      }
    }

    // Floating Actions: Scroll-to-Top + Import Vector
    Column(
      modifier = Modifier
        .align(Alignment.BottomEnd)
        .padding(end = 16.dp, bottom = 16.dp),
      horizontalAlignment = Alignment.End,
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      if (showScrollToTop) {
        SmallFloatingActionButton(
          onClick = {
            scope.launch {
              if (uiState.segment == AppsTopSegment.DEVICE_APPS) {
                appListState.animateScrollToItem(0)
              } else {
                gridState.animateScrollToItem(0)
              }
            }
          },
          containerColor = palette.cardSurface,
          contentColor = palette.textPrimary,
        ) {
          Icon(Icons.Rounded.KeyboardArrowUp, contentDescription = "回到顶部")
        }
      }

      if (uiState.segment == AppsTopSegment.LOCAL_LIBRARY) {
        FloatingActionButton(
          onClick = {
            vectorPicker.launch(arrayOf("image/svg+xml", "text/xml", "application/xml", "*/*"))
          },
          containerColor = palette.accent,
          contentColor = Color.White,
          shape = CircleShape,
          modifier = Modifier.testTag("upload_vector_fab"),
        ) {
          Icon(Icons.Rounded.UploadFile, contentDescription = "上传 SVG 或矢量图")
        }
      }
    }

    selectedCatalogItem?.let { item ->
      CatalogItemInspectDialog(
        item = item,
        recipe = uiState.globalRecipe,
        repository = repository,
        onDismiss = { selectedCatalogItem = null },
        onDelete = if (item.sourceType == IconSourceType.VECTOR_CUSTOM) {
          {
            viewModel.deleteCustomVector(item.id)
            selectedCatalogItem = null
          }
        } else null,
      )
    }
  }
}

@Composable
private fun DeviceAppsSubHeader(
  selectedFilter: AppListFilter,
  count: Int,
  onSelectFilter: (AppListFilter) -> Unit,
  onRefresh: () -> Unit,
) {
  val palette = LocalCraftPalette.current
  var menuOpen by remember { mutableStateOf(false) }

  Row(
    modifier = Modifier
      .fillMaxWidth()
      .padding(horizontal = 16.dp, vertical = 6.dp),
    horizontalArrangement = Arrangement.SpaceBetween,
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Box {
      Row(
        modifier = Modifier
          .clip(RoundedCornerShape(8.dp))
          .clickable { menuOpen = true }
          .padding(vertical = 4.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          text = selectedFilter.label,
          style = MaterialTheme.typography.titleSmall,
          color = palette.textPrimary,
        )
        Icon(
          imageVector = Icons.Rounded.ArrowDropDown,
          contentDescription = null,
          tint = palette.textPrimary,
          modifier = Modifier.size(18.dp),
        )
      }
      DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
        AppListFilter.entries.forEach { filter ->
          DropdownMenuItem(
            text = { Text(filter.label) },
            onClick = {
              onSelectFilter(filter)
              menuOpen = false
            },
          )
        }
      }
    }

    Row(verticalAlignment = Alignment.CenterVertically) {
      Text(
        text = "$count 个应用",
        style = MaterialTheme.typography.bodyMedium,
        color = palette.textSecondary,
      )
      Spacer(modifier = Modifier.width(10.dp))
      Text(
        text = "刷新",
        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
        color = palette.accent,
        modifier = Modifier
          .clip(RoundedCornerShape(6.dp))
          .clickable(onClick = onRefresh)
          .padding(horizontal = 6.dp, vertical = 4.dp),
      )
    }
  }
}

@Composable
private fun LocalLibrarySubHeader(
  totalCount: Int,
  selectedCategory: String,
  categories: List<String>,
  onSelectCategory: (String) -> Unit,
  onRefresh: () -> Unit,
) {
  val palette = LocalCraftPalette.current
  var catMenuOpen by remember { mutableStateOf(false) }

  Row(
    modifier = Modifier
      .fillMaxWidth()
      .padding(horizontal = 16.dp, vertical = 6.dp),
    horizontalArrangement = Arrangement.SpaceBetween,
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Text(
      text = "全部图标 · $totalCount 枚",
      style = MaterialTheme.typography.titleSmall,
      color = palette.textPrimary,
    )

    Row(verticalAlignment = Alignment.CenterVertically) {
      Box {
        Row(
          modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable { catMenuOpen = true }
            .padding(horizontal = 6.dp, vertical = 4.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Text(
            text = selectedCategory,
            style = MaterialTheme.typography.bodyMedium,
            color = palette.textSecondary,
          )
          Icon(
            imageVector = Icons.Rounded.ArrowDropDown,
            contentDescription = null,
            tint = palette.textSecondary,
            modifier = Modifier.size(16.dp),
          )
        }
        DropdownMenu(expanded = catMenuOpen, onDismissRequest = { catMenuOpen = false }) {
          categories.forEach { cat ->
            DropdownMenuItem(
              text = { Text(cat) },
              onClick = {
                onSelectCategory(cat)
                catMenuOpen = false
              },
            )
          }
        }
      }
      Spacer(modifier = Modifier.width(6.dp))
      Text(
        text = "刷新",
        style = MaterialTheme.typography.bodyMedium,
        color = palette.textSecondary,
        modifier = Modifier
          .clip(RoundedCornerShape(6.dp))
          .clickable(onClick = onRefresh)
          .padding(horizontal = 6.dp, vertical = 4.dp),
      )
    }
  }
}

@Composable
private fun EmptyStateCard(
  title: String,
  subtitle: String,
  actionLabel: String,
  onAction: () -> Unit,
) {
  val palette = LocalCraftPalette.current
  Surface(
    modifier = Modifier
      .fillMaxWidth()
      .padding(20.dp),
    shape = RoundedCornerShape(18.dp),
    color = palette.cardSurface,
    border = BorderStroke(0.8.dp, palette.hairline),
  ) {
    Column(
      modifier = Modifier.padding(24.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
    ) {
      Icon(
        imageVector = Icons.Rounded.Refresh,
        contentDescription = null,
        tint = palette.accent,
        modifier = Modifier.size(36.dp),
      )
      Spacer(modifier = Modifier.height(10.dp))
      Text(text = title, style = MaterialTheme.typography.titleMedium, color = palette.textPrimary)
      Spacer(modifier = Modifier.height(6.dp))
      Text(
        text = subtitle,
        style = MaterialTheme.typography.bodyMedium,
        color = palette.textSecondary,
        textAlign = TextAlign.Center,
      )
      Spacer(modifier = Modifier.height(16.dp))
      Surface(
        modifier = Modifier
          .clip(RoundedCornerShape(12.dp))
          .clickable(onClick = onAction),
        shape = RoundedCornerShape(12.dp),
        color = palette.accent,
      ) {
        Text(
          text = actionLabel,
          style = MaterialTheme.typography.labelLarge,
          color = Color.White,
          modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
        )
      }
    }
  }
}

@Composable
private fun CatalogItemInspectDialog(
  item: CatalogIconItem,
  recipe: com.example.domain.model.CraftStyleRecipe,
  repository: CraftIconRepository,
  onDismiss: () -> Unit,
  onDelete: (() -> Unit)?,
) {
  val palette = LocalCraftPalette.current
  androidx.compose.material3.AlertDialog(
    onDismissRequest = onDismiss,
    containerColor = palette.cardSurface,
    title = {
      Text(text = item.name, style = MaterialTheme.typography.titleLarge)
    },
    text = {
      Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.fillMaxWidth(),
      ) {
        CatalogIconImage(
          item = item,
          recipe = recipe,
          applyCraftFrame = true,
          repository = repository,
          sizePx = 240,
          modifier = Modifier.size(120.dp),
        )
        Spacer(modifier = Modifier.height(12.dp))
        Text(
          text = "来源：${item.sourceType.label} · 分类：${item.category}",
          style = MaterialTheme.typography.bodyMedium,
          color = palette.textSecondary,
        )
        if (item.sha256.isNotEmpty()) {
          Spacer(modifier = Modifier.height(4.dp))
          Text(
            text = "SHA-256: ${item.sha256.take(16)}…",
            style = MaterialTheme.typography.labelSmall,
            color = palette.textTertiary,
          )
        }
      }
    },
    confirmButton = {
      androidx.compose.material3.TextButton(onClick = onDismiss) {
        Text("关闭")
      }
    },
    dismissButton = if (onDelete != null) {
      {
        androidx.compose.material3.TextButton(onClick = onDelete) {
          Text("删除矢量", color = palette.accent)
        }
      }
    } else null,
  )
}
