package com.example.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Widgets
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.data.repository.CraftIconRepository
import com.example.domain.model.AdaptationStatus
import com.example.domain.model.AppAdaptationEntry
import com.example.domain.model.CatalogIconItem
import com.example.domain.model.CraftStyleRecipe
import com.example.domain.model.IconStyleCandidate
import com.example.ui.theme.LocalCraftPalette

/**
 * Tactile pill segmented switch matching the reference screenshots ("手机应用 | 本地图标库").
 */
@Composable
fun <T> CraftSegmentedSwitch(
  options: List<T>,
  selected: T,
  labelOf: (T) -> String,
  onSelect: (T) -> Unit,
  modifier: Modifier = Modifier,
  height: Dp = 42.dp,
  testTagPrefix: String = "segment",
) {
  val palette = LocalCraftPalette.current
  val selectedIndex = options.indexOf(selected).coerceAtLeast(0)

  BoxWithConstraints(
    modifier = modifier
      .fillMaxWidth()
      .height(height)
      .clip(RoundedCornerShape(12.dp))
      .background(palette.segmentedTrack)
      .padding(3.dp),
  ) {
    val itemWidth = maxWidth / options.size.coerceAtLeast(1)
    val indicatorOffset by animateDpAsState(
      targetValue = itemWidth * selectedIndex,
      animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
      label = "segment_indicator",
    )

    // Sliding white ceramic pill thumb
    Surface(
      modifier = Modifier
        .offset(x = indicatorOffset)
        .width(itemWidth)
        .fillMaxHeight(),
      shape = RoundedCornerShape(9.dp),
      color = palette.cardSurface,
      shadowElevation = 2.dp,
      border = BorderStroke(0.5.dp, palette.hairline),
    ) {}

    Row(modifier = Modifier.fillMaxSize()) {
      options.forEachIndexed { idx, item ->
        val isSelected = idx == selectedIndex
        val textColor by animateColorAsState(
          targetValue = if (isSelected) palette.textPrimary else palette.textSecondary,
          label = "segment_text",
        )
        Box(
          modifier = Modifier
            .weight(1f)
            .fillMaxHeight()
            .clip(RoundedCornerShape(9.dp))
            .clickable { onSelect(item) }
            .testTag("${testTagPrefix}_$idx"),
          contentAlignment = Alignment.Center,
        ) {
          Text(
            text = labelOf(item),
            style = MaterialTheme.typography.titleSmall.copy(
              fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
            ),
            color = textColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }
      }
    }
  }
}

/**
 * Synchronous-first, async-fallback cached original app icon.
 */
@Composable
fun OriginalAppIconImage(
  packageName: String,
  contentDescription: String,
  repository: CraftIconRepository,
  modifier: Modifier = Modifier,
  sizePx: Int = 144,
) {
  val key = "orig_${packageName}_$sizePx"
  val image by produceState<ImageBitmap?>(
    initialValue = repository.thumbnailCache.getMemoryCached(key),
    key1 = key,
  ) {
    value = repository.loadOriginalAppThumbnail(packageName, sizePx)
  }

  IconFrameBox(modifier = modifier) {
    val bmp = image
    if (bmp != null) {
      Image(
        bitmap = bmp,
        contentDescription = contentDescription,
        modifier = Modifier.fillMaxSize().padding(4.dp),
        contentScale = ContentScale.Fit,
      )
    } else {
      Icon(
        imageVector = Icons.Rounded.Widgets,
        contentDescription = contentDescription,
        tint = LocalCraftPalette.current.textTertiary,
        modifier = Modifier.size(22.dp),
      )
    }
  }
}

/**
 * Synchronous-first, async-fallback cached tactile craft icon preview.
 */
@Composable
fun CraftCandidateIconImage(
  appPackageName: String,
  candidate: IconStyleCandidate,
  globalRecipe: CraftStyleRecipe,
  bakeShadow: Boolean,
  contentDescription: String,
  repository: CraftIconRepository,
  modifier: Modifier = Modifier,
  sizePx: Int = 144,
  showBoxBorder: Boolean = true,
) {
  val effective = candidate.override?.applyTo(globalRecipe) ?: globalRecipe
  val key = "craft_${appPackageName}_${candidate.candidateId}_${effective.recipeHash()}_${sizePx}_$bakeShadow"
  val image by produceState<ImageBitmap?>(
    initialValue = repository.thumbnailCache.getMemoryCached(key),
    key1 = key,
  ) {
    value = repository.renderCandidateThumbnail(
      appPackageName = appPackageName,
      candidate = candidate,
      globalRecipe = globalRecipe,
      sizePx = sizePx,
      bakeShadow = bakeShadow,
    )
  }

  val content: @Composable () -> Unit = {
    val bmp = image
    if (bmp != null) {
      Image(
        bitmap = bmp,
        contentDescription = contentDescription,
        modifier = Modifier.fillMaxSize().padding(2.dp),
        contentScale = ContentScale.Fit,
      )
    } else {
      Icon(
        imageVector = Icons.Rounded.Widgets,
        contentDescription = contentDescription,
        tint = LocalCraftPalette.current.textTertiary,
        modifier = Modifier.size(22.dp),
      )
    }
  }

  if (showBoxBorder) {
    IconFrameBox(modifier = modifier, content = content)
  } else {
    Box(modifier = modifier, contentAlignment = Alignment.Center) { content() }
  }
}

@Composable
fun CatalogIconImage(
  item: CatalogIconItem,
  recipe: CraftStyleRecipe,
  applyCraftFrame: Boolean,
  repository: CraftIconRepository,
  modifier: Modifier = Modifier,
  sizePx: Int = 144,
) {
  val key = "cat_${item.id}_${if (applyCraftFrame) recipe.recipeHash() else "raw"}_$sizePx"
  val image by produceState<ImageBitmap?>(
    initialValue = repository.thumbnailCache.getMemoryCached(key),
    key1 = key,
  ) {
    value = repository.renderCatalogThumbnail(
      item = item,
      recipe = recipe,
      sizePx = sizePx,
      applyCraftFrame = applyCraftFrame,
    )
  }

  Box(modifier = modifier, contentAlignment = Alignment.Center) {
    val bmp = image
    if (bmp != null) {
      Image(
        bitmap = bmp,
        contentDescription = item.name,
        modifier = Modifier.fillMaxSize(),
        contentScale = ContentScale.Fit,
      )
    } else {
      Surface(
        modifier = Modifier.fillMaxSize().padding(4.dp),
        shape = RoundedCornerShape(14.dp),
        color = LocalCraftPalette.current.segmentedTrack,
      ) {}
    }
  }
}

@Composable
fun IconFrameBox(
  modifier: Modifier = Modifier,
  content: @Composable () -> Unit,
) {
  val palette = LocalCraftPalette.current
  Surface(
    modifier = modifier,
    shape = RoundedCornerShape(12.dp),
    color = palette.cardSurface,
    border = BorderStroke(0.8.dp, palette.hairline),
  ) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
      content()
    }
  }
}

/**
 * Dual side-by-side Before (Original) | After (Craft Adapted) app card matching Screenshot 1.
 */
@Composable
fun DualAppComparisonCard(
  entry: AppAdaptationEntry,
  bakeShadow: Boolean,
  repository: CraftIconRepository,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val palette = LocalCraftPalette.current
  val candidate = entry.selectedCandidate

  Surface(
    modifier = modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(16.dp))
      .clickable(onClick = onClick)
      .testTag("app_card_${entry.packageName}"),
    shape = RoundedCornerShape(16.dp),
    color = palette.cardSurface,
    border = BorderStroke(0.8.dp, palette.hairline),
  ) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 12.dp, vertical = 12.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      // Original icon
      OriginalAppIconImage(
        packageName = entry.packageName,
        contentDescription = "${entry.appLabel} 原图标",
        repository = repository,
        modifier = Modifier.size(54.dp),
      )

      Spacer(modifier = Modifier.width(8.dp))

      // Adapted craft icon
      if (candidate != null) {
        CraftCandidateIconImage(
          appPackageName = entry.packageName,
          candidate = candidate,
          globalRecipe = entry.effectiveRecipe,
          bakeShadow = bakeShadow,
          contentDescription = "${entry.appLabel} 适配图标",
          repository = repository,
          modifier = Modifier.size(54.dp),
        )
      }

      Spacer(modifier = Modifier.width(14.dp))

      Column(modifier = Modifier.weight(1f)) {
        Text(
          text = entry.appLabel,
          style = MaterialTheme.typography.titleMedium,
          color = palette.textPrimary,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        Spacer(modifier = Modifier.height(3.dp))
        val statusText = buildString {
          append(
            when (entry.status) {
              AdaptationStatus.CUSTOM_OVERRIDDEN -> "已自定义精修"
              AdaptationStatus.AUTO_ADAPTED -> "拟物规则已适配"
              AdaptationStatus.UNADAPTED -> "待适配"
            },
          )
          if (entry.candidates.size > 1) {
            append(" · ${entry.candidates.size} 款样式")
          }
        }
        Text(
          text = statusText,
          style = MaterialTheme.typography.bodyMedium,
          color = if (entry.status == AdaptationStatus.CUSTOM_OVERRIDDEN) palette.accent else palette.textSecondary,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }

      Icon(
        imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
        contentDescription = "查看样式",
        tint = palette.textTertiary,
        modifier = Modifier.size(20.dp),
      )
    }
  }
}

/**
 * Selectable style candidate card with vermilion checkmark badge matching Screenshot 2.
 */
@Composable
fun StyleCandidateCard(
  appPackageName: String,
  candidate: IconStyleCandidate,
  globalRecipe: CraftStyleRecipe,
  bakeShadow: Boolean,
  isSelected: Boolean,
  repository: CraftIconRepository,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val palette = LocalCraftPalette.current

  Surface(
    modifier = modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(16.dp))
      .clickable(onClick = onClick)
      .testTag("candidate_card_${candidate.candidateId}"),
    shape = RoundedCornerShape(16.dp),
    color = palette.cardSurface,
    border = BorderStroke(
      width = if (isSelected) 1.4.dp else 0.8.dp,
      color = if (isSelected) palette.accent.copy(alpha = 0.55f) else palette.hairline,
    ),
  ) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 14.dp, vertical = 14.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Box(modifier = Modifier.size(62.dp)) {
        CraftCandidateIconImage(
          appPackageName = appPackageName,
          candidate = candidate,
          globalRecipe = globalRecipe,
          bakeShadow = bakeShadow,
          contentDescription = candidate.title,
          repository = repository,
          modifier = Modifier.size(58.dp).align(Alignment.Center),
        )
        if (isSelected) {
          Box(
            modifier = Modifier
              .size(22.dp)
              .align(Alignment.TopEnd)
              .offset(x = 2.dp, y = (-2).dp)
              .clip(CircleShape)
              .background(palette.accent)
              .border(1.5.dp, palette.cardSurface, CircleShape),
            contentAlignment = Alignment.Center,
          ) {
            Icon(
              imageVector = Icons.Rounded.Check,
              contentDescription = "当前选用",
              tint = Color.White,
              modifier = Modifier.size(13.dp),
            )
          }
        }
      }

      Spacer(modifier = Modifier.width(14.dp))

      Column(modifier = Modifier.weight(1f)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
          Text(
            text = candidate.title,
            style = MaterialTheme.typography.titleMedium,
            color = palette.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
          )
          Spacer(modifier = Modifier.width(8.dp))
          Surface(
            shape = RoundedCornerShape(6.dp),
            color = palette.segmentedTrack,
          ) {
            Text(
              text = candidate.sourceLabel,
              style = MaterialTheme.typography.bodySmall,
              color = palette.textSecondary,
              modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
            )
          }
          if (candidate.styleTag.isNotBlank() && candidate.styleTag != candidate.sourceLabel) {
            Spacer(modifier = Modifier.width(6.dp))
            Surface(
              shape = RoundedCornerShape(6.dp),
              color = palette.accentSoft,
            ) {
              Text(
                text = candidate.styleTag,
                style = MaterialTheme.typography.bodySmall,
                color = palette.accent,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
              )
            }
          }
          if (isSelected) {
            Spacer(modifier = Modifier.width(8.dp))
            Text(
              text = "当前选用",
              style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
              color = palette.accent,
            )
          }
        }
        Spacer(modifier = Modifier.height(4.dp))
        Text(
          text = candidate.sourceRef,
          style = MaterialTheme.typography.labelSmall,
          color = palette.textTertiary,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }

      Icon(
        imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
        contentDescription = null,
        tint = palette.textTertiary,
        modifier = Modifier.size(20.dp),
      )
    }
  }
}

/**
 * Physical pill toggle switch matching Screenshot 4 ("导出时烘焙投影").
 */
@Composable
fun CraftPillSwitch(
  checked: Boolean,
  onCheckedChange: (Boolean) -> Unit,
  modifier: Modifier = Modifier,
  testTag: String = "craft_switch",
) {
  val palette = LocalCraftPalette.current
  val trackColor by animateColorAsState(
    targetValue = if (checked) palette.accent else palette.segmentedTrack,
    label = "switch_track",
  )
  val thumbOffset by animateDpAsState(
    targetValue = if (checked) 22.dp else 2.dp,
    animationSpec = spring(stiffness = Spring.StiffnessMedium),
    label = "switch_thumb",
  )

  Box(
    modifier = modifier
      .size(width = 50.dp, height = 30.dp)
      .clip(CircleShape)
      .background(trackColor)
      .border(0.8.dp, if (checked) palette.accent else palette.hairline, CircleShape)
      .clickable { onCheckedChange(!checked) }
      .testTag(testTag),
    contentAlignment = Alignment.CenterStart,
  ) {
    Surface(
      modifier = Modifier
        .offset(x = thumbOffset)
        .size(26.dp),
      shape = CircleShape,
      color = Color.White,
      shadowElevation = 2.dp,
    ) {}
  }
}
