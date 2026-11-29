package com.example.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.FolderZip
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.domain.model.ApkBuildStage
import com.example.ui.components.CraftPillSwitch
import com.example.ui.theme.LocalCraftPalette
import com.example.ui.viewmodel.MyPackExportUiState
import com.example.ui.viewmodel.MyPackExportViewModel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun MyPackExportScreen(
  uiState: MyPackExportUiState,
  viewModel: MyPackExportViewModel,
  modifier: Modifier = Modifier,
) {
  val palette = LocalCraftPalette.current
  val context = LocalContext.current
  var showConfigDialog by remember { mutableStateOf(false) }

  val createApkLauncher = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.CreateDocument("application/vnd.android.package-archive"),
  ) { uri ->
    uri?.let { viewModel.exportApk(it) }
  }

  val createZipLauncher = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.CreateDocument("application/zip"),
  ) { uri ->
    uri?.let { viewModel.exportZip(it) }
  }

  val isBuilding = uiState.buildProgress.stage != ApkBuildStage.IDLE &&
    uiState.buildProgress.stage != ApkBuildStage.SUCCESS &&
    uiState.buildProgress.stage != ApkBuildStage.ERROR

  Box(
    modifier = modifier
      .fillMaxSize()
      .background(palette.canvasBackground),
  ) {
    LazyColumn(
      contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 92.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp),
      modifier = Modifier
        .fillMaxSize()
        .widthIn(max = 720.dp)
        .align(Alignment.TopCenter),
    ) {
      // Top Title ("我的图标包") matching Screenshot 4
      item(key = "title") {
        Box(
          modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        ) {
          Text(
            text = "我的图标包",
            style = MaterialTheme.typography.titleLarge,
            color = palette.textPrimary,
            modifier = Modifier.align(Alignment.Center),
          )
          Text(
            text = "配置",
            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
            color = palette.accent,
            modifier = Modifier
              .align(Alignment.CenterEnd)
              .clip(RoundedCornerShape(8.dp))
              .clickable { showConfigDialog = true }
              .padding(horizontal = 8.dp, vertical = 4.dp)
              .testTag("pack_config_btn"),
          )
        }
      }

      // Summary Stats & Build Timestamp matching Screenshot 4
      item(key = "stats_header") {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
          Text(
            text = "本机 ${uiState.totalApps} 个应用 · 已适配 ${uiState.adaptedCount} · 未适配 ${uiState.unadaptedCount}",
            style = MaterialTheme.typography.titleMedium,
            color = palette.textPrimary,
          )
          val verText = if (uiState.buildSnapshot.buildVersion > 0) {
            val fmt = SimpleDateFormat("yyyy年MM月dd日 HH:mm:ss", Locale.CHINA)
            "已生成 v${uiState.buildSnapshot.buildVersion} · ${fmt.format(Date(uiState.buildSnapshot.lastBuiltAtMillis))}"
          } else {
            "尚未生成快照 · 点击下方按钮立即生成"
          }
          Text(
            text = verText,
            style = MaterialTheme.typography.bodyMedium,
            color = palette.textSecondary,
          )
          Text(
            text = "包名 ${uiState.project.outputPackageName} · 自定义精修 ${uiState.overriddenCount} 枚",
            style = MaterialTheme.typography.labelMedium,
            color = palette.textTertiary,
          )
        }
      }

      // Delta / Newly Adapted Detection Card (Screenshot 4)
      item(key = "delta_card") {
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
            Box(
              modifier = Modifier
                .size(44.dp)
                .clip(CircleShape)
                .background(palette.accentSoft),
              contentAlignment = Alignment.Center,
            ) {
              Icon(
                imageVector = if (uiState.deltaUpdatedCount > 0) Icons.Rounded.Refresh else Icons.Rounded.CheckCircle,
                contentDescription = null,
                tint = palette.accent,
                modifier = Modifier.size(22.dp),
              )
            }
            Spacer(modifier = Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
              Text(
                text = if (uiState.deltaUpdatedCount > 0) {
                  "检测到新增或变更 ${uiState.deltaUpdatedCount} 个已适配应用"
                } else {
                  "当前图标包已同步全部 ${uiState.adaptedCount} 个应用"
                },
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                color = palette.textPrimary,
              )
              Spacer(modifier = Modifier.height(3.dp))
              Text(
                text = "本机当前共有 ${uiState.adaptedCount} 个应用已适配（已构建快照包含 ${uiState.previousBuiltCount} 个）。建议重新生成以应用最新拟物图标。",
                style = MaterialTheme.typography.bodyMedium,
                color = palette.textSecondary,
              )
            }
          }
        }
      }

      // "导出时烘焙投影" & "导出同应用多款备选图标" Toggle Switch Cards
      item(key = "bake_shadow_card") {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
          Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            color = palette.cardSurface,
            border = BorderStroke(0.8.dp, palette.hairline),
          ) {
            Row(
              modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Column(modifier = Modifier.weight(1f)) {
                Text(
                  text = "导出时烘焙投影",
                  style = MaterialTheme.typography.titleMedium,
                  color = palette.textPrimary,
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                  text = "将柔和投影直接烘焙进 PNG，不改变包名匹配",
                  style = MaterialTheme.typography.bodyMedium,
                  color = palette.textSecondary,
                )
              }
              Spacer(modifier = Modifier.width(12.dp))
              CraftPillSwitch(
                checked = uiState.bakeShadowOnExport,
                onCheckedChange = viewModel::setBakeShadow,
                testTag = "bake_shadow_switch",
              )
            }
          }

          Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            color = palette.cardSurface,
            border = BorderStroke(0.8.dp, palette.hairline),
          ) {
            Row(
              modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Column(modifier = Modifier.weight(1f)) {
                Text(
                  text = "导出同应用多款备选图标",
                  style = MaterialTheme.typography.titleMedium,
                  color = palette.textPrimary,
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                  text = "聚合多个图标包中同一应用的不重复图标并写入 drawable.xml，方便桌面切换",
                  style = MaterialTheme.typography.bodyMedium,
                  color = palette.textSecondary,
                )
              }
              Spacer(modifier = Modifier.width(12.dp))
              CraftPillSwitch(
                checked = uiState.includeAlternateIconsOnExport,
                onCheckedChange = viewModel::setIncludeAlternateIcons,
                testTag = "include_alternate_icons_switch",
              )
            }
          }
        }
      }

      // Primary Actions matching Screenshot 4
      item(key = "primary_actions") {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
          Button(
            onClick = viewModel::regenerateAndUpdatePack,
            enabled = !isBuilding,
            shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.buttonColors(
              containerColor = palette.accent,
              contentColor = Color.White,
            ),
            modifier = Modifier
              .fillMaxWidth()
              .height(52.dp)
              .testTag("regenerate_pack_btn"),
          ) {
            Text(
              text = if (uiState.buildSnapshot.buildVersion > 0) "重新生成并更新图标包" else "生成并构建图标包",
              style = MaterialTheme.typography.titleMedium.copy(color = Color.White),
            )
          }

          Surface(
            modifier = Modifier
              .fillMaxWidth()
              .height(52.dp)
              .clip(RoundedCornerShape(14.dp))
              .clickable(enabled = !isBuilding) { viewModel.exportApk(null) }
              .testTag("export_apk_btn"),
            shape = RoundedCornerShape(14.dp),
            color = palette.cardSurface,
            border = BorderStroke(0.9.dp, palette.hairline),
          ) {
            Box(contentAlignment = Alignment.Center) {
              Text(
                text = "导出 APK（保存到下载目录）",
                style = MaterialTheme.typography.titleMedium,
                color = palette.textPrimary,
              )
            }
          }

          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
          ) {
            OutlinedButton(
              onClick = {
                createApkLauncher.launch("${uiState.project.name}_v${uiState.project.versionCode}.apk")
              },
              enabled = !isBuilding,
              shape = RoundedCornerShape(12.dp),
              border = BorderStroke(0.8.dp, palette.hairline),
              modifier = Modifier.weight(1f).height(46.dp).testTag("export_apk_saf_btn"),
            ) {
              Text("另存 APK 到…", maxLines = 1)
            }
            OutlinedButton(
              onClick = {
                createZipLauncher.launch("${uiState.project.name}_source_v${uiState.project.versionCode}.zip")
              },
              enabled = !isBuilding,
              shape = RoundedCornerShape(12.dp),
              border = BorderStroke(0.8.dp, palette.hairline),
              modifier = Modifier.weight(1f).height(46.dp).testTag("export_zip_btn"),
            ) {
              Icon(Icons.Rounded.FolderZip, contentDescription = null, modifier = Modifier.size(16.dp))
              Spacer(modifier = Modifier.width(6.dp))
              Text("工程包 .zip", maxLines = 1)
            }
          }
        }
      }

      // Launcher Usage Note
      item(key = "launcher_note") {
        Surface(
          shape = RoundedCornerShape(12.dp),
          color = palette.accentSoft.copy(alpha = 0.35f),
          border = BorderStroke(0.6.dp, palette.accent.copy(alpha = 0.3f)),
          modifier = Modifier.fillMaxWidth(),
        ) {
          Column(modifier = Modifier.padding(12.dp)) {
            Text(
              text = "关于直出 APK 无法安装的说明",
              style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
              color = palette.accent,
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
              text = "由于 Android 13/14+ 对直接在手机端动态生成的自签名 APK 施加了极其严格的操作系统安全校验，部分系统安装器可能会提示「安装包无效或不兼容」。\n\n建议点击「工程包 .zip」导出完整的 Android Studio 项目源码，在电脑端或通过 AStudio 编译签名，即可 100% 完美安装并发布！",
              style = MaterialTheme.typography.bodySmall,
              color = palette.textSecondary,
            )
          }
        }
      }

      // Export Resolution, Theme & Installed Icon Packs Summary
      item(key = "settings_section") {
        Surface(
          modifier = Modifier.fillMaxWidth(),
          shape = RoundedCornerShape(16.dp),
          color = palette.cardSurface,
          border = BorderStroke(0.8.dp, palette.hairline),
        ) {
          Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
          ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
              Icon(Icons.Rounded.Tune, contentDescription = null, tint = palette.accent, modifier = Modifier.size(18.dp))
              Spacer(modifier = Modifier.width(8.dp))
              Text("导出规格与显示设置", style = MaterialTheme.typography.titleMedium, color = palette.textPrimary)
            }

            Text("导出图标分辨率", style = MaterialTheme.typography.bodyMedium, color = palette.textSecondary)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              listOf(192 to "192px 标准", 288 to "288px 高清", 512 to "512px 超清").forEach { (sz, label) ->
                FilterChip(
                  selected = uiState.exportIconSizePx == sz,
                  onClick = { viewModel.setExportSize(sz) },
                  label = { Text(label) },
                  colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = palette.accentSoft,
                    selectedLabelColor = palette.accent,
                  ),
                )
              }
            }

            Text("工坊外观主题", style = MaterialTheme.typography.bodyMedium, color = palette.textSecondary)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              listOf("system" to "跟随系统", "light" to "暖瓷浅色", "dark" to "黑曜深色").forEach { (mode, label) ->
                FilterChip(
                  selected = uiState.themeMode == mode,
                  onClick = { viewModel.setThemeMode(mode) },
                  label = { Text(label) },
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
              Column(modifier = Modifier.weight(1f)) {
                Text("已检测设备第三方图标包", style = MaterialTheme.typography.titleSmall)
                Text(
                  text = if (uiState.installedIconPacks.isEmpty()) {
                    "当前未检测到其他图标包，将使用本机应用原图与上传矢量"
                  } else {
                    uiState.installedIconPacks.joinToString("、") { "${it.label}(${it.iconCount})" }
                  },
                  style = MaterialTheme.typography.bodySmall,
                  color = palette.textSecondary,
                  maxLines = 2,
                  overflow = TextOverflow.Ellipsis,
                )
              }
              TextButton(onClick = viewModel::refreshEnvironmentStats) {
                Text("重扫")
              }
            }

            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Text(
                text = "缩略图磁盘缓存 (${uiState.cacheSizeKb} KB)",
                style = MaterialTheme.typography.bodyMedium,
                color = palette.textSecondary,
              )
              TextButton(onClick = viewModel::clearCache) {
                Icon(Icons.Rounded.CleaningServices, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text("清理")
              }
            }
          }
        }
      }
    }
  }

  // APK Build Progress Modal
  if (uiState.buildProgress.stage != ApkBuildStage.IDLE) {
    val p = uiState.buildProgress
    AlertDialog(
      onDismissRequest = {
        if (!isBuilding) viewModel.dismissBuildProgress()
      },
      containerColor = palette.cardSurface,
      title = { Text(p.stage.label) },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
          if (isBuilding) {
            LinearProgressIndicator(
              progress = { p.fraction },
              modifier = Modifier.fillMaxWidth(),
              color = palette.accent,
              trackColor = palette.segmentedTrack,
            )
            Text(
              text = "${p.processedCount} / ${p.totalCount} · ${p.currentAppName}",
              style = MaterialTheme.typography.labelMedium,
              color = palette.textSecondary,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          } else if (p.stage == ApkBuildStage.SUCCESS) {
            Text(
              text = "已成功生成并写入：\n${p.outputPathLabel}\n\n可在系统文件管理器打开下载目录点击安装使用。",
              style = MaterialTheme.typography.bodyMedium,
              color = palette.textPrimary,
            )
          } else if (p.stage == ApkBuildStage.ERROR) {
            Text(
              text = p.errorMessage ?: "导出过程中发生错误",
              style = MaterialTheme.typography.bodyMedium,
              color = palette.accent,
            )
          }
        }
      },
      confirmButton = {
        if (!isBuilding) {
          TextButton(onClick = viewModel::dismissBuildProgress) {
            Text("完成", color = palette.accent)
          }
        }
      },
      dismissButton = {
        val outUri = p.outputContentUri
        if (!isBuilding && p.stage == ApkBuildStage.SUCCESS && !outUri.isNullOrBlank()) {
          Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            TextButton(
              onClick = {
                runCatching {
                  val installIntent = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(Uri.parse(outUri), "application/vnd.android.package-archive")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                  }
                  context.startActivity(installIntent)
                }
              },
              modifier = Modifier.testTag("install_exported_apk_btn"),
            ) {
              Text("安装 APK", color = palette.accent)
            }
            TextButton(
              onClick = {
                runCatching {
                  val shareIntent = Intent(Intent.ACTION_SEND).apply {
                    type = "application/vnd.android.package-archive"
                    putExtra(Intent.EXTRA_STREAM, Uri.parse(outUri))
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                  }
                  context.startActivity(Intent.createChooser(shareIntent, "分享或使用其他应用打开 APK"))
                }
              },
              modifier = Modifier.testTag("share_exported_apk_btn"),
            ) {
              Text("分享", color = palette.textPrimary)
            }
          }
        }
      },
    )
  }

  if (showConfigDialog) {
    var name by remember(uiState.project) { mutableStateOf(uiState.project.name) }
    var pkg by remember(uiState.project) { mutableStateOf(uiState.project.outputPackageName) }
    var ver by remember(uiState.project) { mutableStateOf(uiState.project.versionName) }
    AlertDialog(
      onDismissRequest = { showConfigDialog = false },
      containerColor = palette.cardSurface,
      title = { Text("图标包导出配置") },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
          OutlinedTextField(
            value = name,
            onValueChange = { name = it },
            label = { Text("图标包显示名称") },
            singleLine = true,
          )
          OutlinedTextField(
            value = pkg,
            onValueChange = { pkg = it },
            label = { Text("独立 APK 包名") },
            singleLine = true,
          )
          OutlinedTextField(
            value = ver,
            onValueChange = { ver = it },
            label = { Text("版本名称") },
            singleLine = true,
          )
        }
      },
      confirmButton = {
        TextButton(
          onClick = {
            viewModel.updateProjectInfo(name, pkg, ver, uiState.project.preferredPackSource)
            showConfigDialog = false
          },
        ) {
          Text("保存", color = palette.accent)
        }
      },
      dismissButton = {
        TextButton(onClick = { showConfigDialog = false }) { Text("取消") }
      },
    )
  }
}
