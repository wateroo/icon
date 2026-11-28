package com.example.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Collections
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.repository.CraftIconRepository
import com.example.domain.engine.PinyinSearchUtil
import com.example.domain.model.AdaptationStatus
import com.example.ui.components.CatalogIconImage
import com.example.ui.components.OriginalAppIconImage
import com.example.ui.components.StyleCandidateCard
import com.example.ui.theme.LocalCraftPalette
import com.example.ui.viewmodel.AppDetailUiState
import com.example.ui.viewmodel.AppDetailViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppIconDetailScreen(
  uiState: AppDetailUiState,
  viewModel: AppDetailViewModel,
  repository: CraftIconRepository,
  onBack: () -> Unit,
  onOpenWorkbench: (String) -> Unit,
) {
  val palette = LocalCraftPalette.current
  val snackbarHostState = remember { SnackbarHostState() }
  var showLibraryPickerSheet by remember { mutableStateOf(false) }

  val vectorPicker = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.OpenDocument(),
  ) { uri ->
    uri?.let { viewModel.importVectorAndBind(it) }
  }

  LaunchedEffect(Unit) {
    viewModel.events.collect { msg ->
      snackbarHostState.showSnackbar(msg)
    }
  }

  Scaffold(
    containerColor = palette.canvasBackground,
    snackbarHost = { SnackbarHost(snackbarHostState) },
    contentWindowInsets = WindowInsets(0, 0, 0, 0),
  ) { innerPadding ->
    val app = uiState.app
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
        // Top App Bar matching Screenshot 2
        Box(
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 6.dp),
        ) {
          IconButton(
            onClick = onBack,
            modifier = Modifier.align(Alignment.CenterStart).testTag("detail_back_btn"),
          ) {
            Icon(
              imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
              contentDescription = "返回",
              tint = palette.textPrimary,
            )
          }
          Text(
            text = "应用图标",
            style = MaterialTheme.typography.titleLarge,
            color = palette.textPrimary,
            modifier = Modifier.align(Alignment.Center),
          )
          if (app != null && app.status == AdaptationStatus.CUSTOM_OVERRIDDEN) {
            IconButton(
              onClick = viewModel::resetToAutoRule,
              modifier = Modifier.align(Alignment.CenterEnd).testTag("reset_auto_btn"),
            ) {
              Icon(
                imageVector = Icons.Rounded.RestartAlt,
                contentDescription = "恢复自动规则",
                tint = palette.accent,
              )
            }
          }
        }

        if (app == null) {
          Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("正在读取应用信息…", color = palette.textSecondary)
          }
        } else {
          LazyColumn(
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.fillMaxSize(),
          ) {
            // App Hero Card (Screenshot 2)
            item(key = "hero") {
              Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                color = palette.cardSurface,
                border = BorderStroke(0.8.dp, palette.hairline),
              ) {
                Row(
                  modifier = Modifier.padding(16.dp),
                  verticalAlignment = Alignment.CenterVertically,
                ) {
                  OriginalAppIconImage(
                    packageName = app.packageName,
                    contentDescription = app.appLabel,
                    repository = repository,
                    modifier = Modifier.size(64.dp),
                  )
                  Spacer(modifier = Modifier.width(16.dp))
                  Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                      Text(
                        text = app.appLabel,
                        style = MaterialTheme.typography.headlineSmall,
                        color = palette.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                      )
                      Spacer(modifier = Modifier.width(8.dp))
                      Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = palette.accentSoft,
                      ) {
                        Text(
                          text = app.status.label,
                          style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                          color = palette.accent,
                          modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                        )
                      }
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                      text = app.packageName,
                      style = MaterialTheme.typography.labelMedium,
                      color = palette.textSecondary,
                      maxLines = 1,
                      overflow = TextOverflow.Ellipsis,
                    )
                  }
                }
              }
            }

            // Section Header ("可选图标样式" | "共 N 款样式")
            item(key = "header") {
              Row(
                modifier = Modifier
                  .fillMaxWidth()
                  .padding(top = 6.dp, bottom = 2.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
              ) {
                Text(
                  text = "可选图标样式",
                  style = MaterialTheme.typography.titleMedium,
                  color = palette.textPrimary,
                )
                Text(
                  text = "共 ${app.candidates.size} 款样式",
                  style = MaterialTheme.typography.bodyMedium,
                  color = palette.textSecondary,
                )
              }
            }

            // Candidate style cards with red checkmark
            items(
              items = app.candidates,
              key = { it.candidateId },
            ) { candidate ->
              StyleCandidateCard(
                appPackageName = app.packageName,
                candidate = candidate,
                globalRecipe = uiState.globalRecipe,
                bakeShadow = uiState.bakeShadow,
                isSelected = candidate.candidateId == app.selectedCandidateId,
                repository = repository,
                onClick = { viewModel.selectCandidate(candidate.candidateId) },
              )
            }

            // Bottom Customize Action Card (matching Screenshot 2 bottom box)
            item(key = "custom_card") {
              Surface(
                modifier = Modifier
                  .fillMaxWidth()
                  .padding(top = 4.dp, bottom = 20.dp),
                shape = RoundedCornerShape(16.dp),
                color = palette.cardSurface,
                border = BorderStroke(0.8.dp, palette.hairline),
              ) {
                Column(modifier = Modifier.padding(18.dp)) {
                  Text(
                    text = "定制更多拟物样式",
                    style = MaterialTheme.typography.titleMedium,
                    color = palette.textPrimary,
                  )
                  Spacer(modifier = Modifier.height(6.dp))
                  Text(
                    text = "可在工作台对当前图标调整底板材质、光影倒角与浮雕饰面，或直接上传标准 SVG / Vector XML 矢量图覆盖。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = palette.textSecondary,
                  )
                  Spacer(modifier = Modifier.height(14.dp))
                  Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                  ) {
                    OutlinedButton(
                      onClick = { onOpenWorkbench(app.packageName) },
                      shape = RoundedCornerShape(12.dp),
                      border = BorderStroke(1.dp, palette.hairline),
                      modifier = Modifier.weight(1f).height(48.dp).testTag("open_workbench_btn"),
                    ) {
                      Icon(Icons.Rounded.AutoFixHigh, contentDescription = null, modifier = Modifier.size(18.dp))
                      Spacer(modifier = Modifier.width(6.dp))
                      Text("工作台精修", maxLines = 1)
                    }
                    OutlinedButton(
                      onClick = {
                        vectorPicker.launch(arrayOf("image/svg+xml", "text/xml", "application/xml", "*/*"))
                      },
                      shape = RoundedCornerShape(12.dp),
                      border = BorderStroke(1.dp, palette.hairline),
                      modifier = Modifier.weight(1f).height(48.dp).testTag("detail_upload_svg_btn"),
                    ) {
                      Icon(Icons.Rounded.UploadFile, contentDescription = null, modifier = Modifier.size(18.dp))
                      Spacer(modifier = Modifier.width(6.dp))
                      Text("上传矢量图", maxLines = 1)
                    }
                  }
                  Spacer(modifier = Modifier.height(10.dp))
                  OutlinedButton(
                    onClick = { showLibraryPickerSheet = true },
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, palette.hairline),
                    modifier = Modifier.fillMaxWidth().height(46.dp).testTag("pick_from_vault_btn"),
                  ) {
                    Icon(Icons.Rounded.Collections, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("从图标包 / 本地矢量库选用")
                  }
                }
              }
            }
          }
        }
      }
    }
  }

  if (showLibraryPickerSheet) {
    var pickerQuery by remember { mutableStateOf("") }
    var selectedSourceFilter by remember { mutableStateOf<com.example.domain.model.IconSourceType?>(null) }
    var selectedCategory by remember { mutableStateOf("全部") }
    val sourceFilteredIcons = remember(uiState.availableLibraryIcons, selectedSourceFilter) {
      val f = selectedSourceFilter
      if (f == null) {
        uiState.availableLibraryIcons
      } else if (f == com.example.domain.model.IconSourceType.VECTOR_CUSTOM) {
        uiState.availableLibraryIcons.filter {
          it.sourceType == com.example.domain.model.IconSourceType.VECTOR_CUSTOM ||
            it.sourceType == com.example.domain.model.IconSourceType.BUILTIN_GLYPH
        }
      } else {
        uiState.availableLibraryIcons.filter { it.sourceType == f }
      }
    }
    val categories = remember(sourceFilteredIcons) {
      listOf("全部") + sourceFilteredIcons.map { it.category }.distinct()
    }
    val currentPkg = uiState.app?.packageName
    val filteredIcons = remember(sourceFilteredIcons, pickerQuery, selectedCategory, currentPkg) {
      sourceFilteredIcons.filter { item ->
        val catOk = selectedCategory == "全部" || item.category == selectedCategory
        val qOk = pickerQuery.isBlank() || PinyinSearchUtil.matches(item.pinyinKey, pickerQuery)
        catOk && qOk
      }.sortedByDescending { item ->
        if (currentPkg != null && item.mappedPackages.contains(currentPkg)) 1 else 0
      }
    }

    ModalBottomSheet(
      onDismissRequest = { showLibraryPickerSheet = false },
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
          Text(
            text = "从图库挑选图标资源",
            style = MaterialTheme.typography.titleLarge,
            color = palette.textPrimary,
          )
          Text(
            text = "共 ${filteredIcons.size} 枚",
            style = MaterialTheme.typography.labelMedium,
            color = palette.textSecondary,
          )
        }
        Spacer(modifier = Modifier.height(10.dp))
        OutlinedTextField(
          value = pickerQuery,
          onValueChange = { pickerQuery = it },
          placeholder = { Text("搜索应用名、图标名或图标包") },
          singleLine = true,
          leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
          trailingIcon = {
            if (pickerQuery.isNotEmpty()) {
              IconButton(onClick = { pickerQuery = "" }) {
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
          modifier = Modifier.fillMaxWidth().testTag("detail_picker_search"),
        )
        Spacer(modifier = Modifier.height(8.dp))
        val sourceOptions = remember {
          listOf(
            null to "全部来源",
            com.example.domain.model.IconSourceType.IMPORTED_PACK to "导入图标包",
            com.example.domain.model.IconSourceType.INSTALLED_PACK to "已安装图标包",
            com.example.domain.model.IconSourceType.VECTOR_CUSTOM to "矢量/匠心库",
          )
        }
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          sourceOptions.forEach { (srcType, label) ->
            FilterChip(
              selected = selectedSourceFilter == srcType,
              onClick = {
                selectedSourceFilter = srcType
                selectedCategory = "全部"
              },
              label = { Text(label, maxLines = 1) },
              colors = FilterChipDefaults.filterChipColors(
                selectedContainerColor = palette.accentSoft,
                selectedLabelColor = palette.accent,
              ),
            )
          }
        }
        Spacer(modifier = Modifier.height(4.dp))
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          categories.forEach { cat ->
            FilterChip(
              selected = selectedCategory == cat,
              onClick = { selectedCategory = cat },
              label = { Text(cat, maxLines = 1) },
              colors = FilterChipDefaults.filterChipColors(
                selectedContainerColor = palette.accentSoft,
                selectedLabelColor = palette.accent,
              ),
            )
          }
        }
        Spacer(modifier = Modifier.height(10.dp))
        if (filteredIcons.isEmpty()) {
          Box(
            modifier = Modifier.fillMaxWidth().height(260.dp),
            contentAlignment = Alignment.Center,
          ) {
            Text("暂无匹配的图标资源", color = palette.textSecondary)
          }
        } else {
          LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = 76.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.height(340.dp),
          ) {
            items(filteredIcons, key = { it.id }) { item ->
              Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                  .clip(RoundedCornerShape(12.dp))
                  .clickable {
                    viewModel.attachLibraryItem(item)
                    showLibraryPickerSheet = false
                  }
                  .padding(6.dp),
              ) {
                CatalogIconImage(
                  item = item,
                  recipe = uiState.globalRecipe,
                  applyCraftFrame = false,
                  repository = repository,
                  modifier = Modifier.size(54.dp),
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                  text = item.name,
                  style = MaterialTheme.typography.bodySmall,
                  color = palette.textSecondary,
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
}
