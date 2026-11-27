package com.example.domain.model

import androidx.compose.runtime.Immutable
import kotlinx.serialization.Serializable

@Serializable
enum class BaseShape(val displayName: String) {
  SQUIRCLE("超椭圆"),
  CIRCLE("金属圆盘"),
  STAMP("印章方框"),
  CHAMFER("斜切铭牌"),
  FRAMELESS("去底异形"),
}

@Serializable
enum class SurfaceMaterial(val displayName: String, val defaultBaseHex: Long, val defaultTintHex: Long) {
  CERAMIC("温润陶瓷", 0xFFFCFBF8, 0xFF1F1E1C),
  BRUSHED_TITANIUM("拉丝钛金", 0xFFD9DCE0, 0xFF23272E),
  OBSIDIAN_MATTE("黑曜磨砂", 0xFF25282E, 0xFFF4F1EA),
  WARM_LEATHER("复古牛皮", 0xFF8C5A3C, 0xFFF8EDE2),
  ANODIZED_COPPER("阳极古铜", 0xFFC58A4B, 0xFF2C1E12),
  FROSTED_GLASS("磨砂玻璃", 0xFFE9EEF2, 0xFF222A33),
}

@Serializable
enum class ForegroundFinish(val displayName: String) {
  ORIGINAL("保留原色"),
  MONO_EMBOSS("单色浮雕"),
  METALLIC_FOIL("金属烫印"),
  ENGRAVED_INSET("内嵌雕刻"),
}

@Serializable
enum class BadgeAccent(val displayName: String) {
  NONE("无角标"),
  CORNER_RIVET("工艺铆钉"),
  VERMILION_SEAL("朱砂印记"),
  BRASS_TAG("黄铜铭牌"),
}

@Immutable
@Serializable
data class CraftStyleRecipe(
  val id: String = "ceramic_classic",
  val name: String = "温润陶瓷",
  val baseShape: BaseShape = BaseShape.SQUIRCLE,
  val material: SurfaceMaterial = SurfaceMaterial.CERAMIC,
  val baseColorArgb: Long = 0xFFFCFBF8,
  val cornerRadiusRatio: Float = 0.24f,
  val bevelIntensity: Float = 0.72f,
  val embossDepth: Float = 0.55f,
  val foregroundShadow: Float = 0.58f,
  val textureGrain: Float = 0.35f,
  val foregroundScale: Float = 0.62f,
  val offsetX: Float = 0f,
  val offsetY: Float = 0f,
  val rotationDegrees: Float = 0f,
  val finish: ForegroundFinish = ForegroundFinish.ORIGINAL,
  val tintColorArgb: Long = 0xFF262628,
  val badgeAccent: BadgeAccent = BadgeAccent.NONE,
  val outerShadowStrength: Float = 0.65f,
) {
  fun recipeHash(): String {
    return buildString {
      append(baseShape.ordinal).append('_')
      append(material.ordinal).append('_')
      append(baseColorArgb.toString(16)).append('_')
      append((cornerRadiusRatio * 100).toInt()).append('_')
      append((bevelIntensity * 100).toInt()).append('_')
      append((embossDepth * 100).toInt()).append('_')
      append((foregroundShadow * 100).toInt()).append('_')
      append((textureGrain * 100).toInt()).append('_')
      append((foregroundScale * 100).toInt()).append('_')
      append((offsetX * 100).toInt()).append('_')
      append((offsetY * 100).toInt()).append('_')
      append(rotationDegrees.toInt()).append('_')
      append(finish.ordinal).append('_')
      append(tintColorArgb.toString(16)).append('_')
      append(badgeAccent.ordinal).append('_')
      append((outerShadowStrength * 100).toInt())
    }
  }
}

@Immutable
@Serializable
data class IconLayerOverride(
  val baseShape: BaseShape? = null,
  val material: SurfaceMaterial? = null,
  val baseColorArgb: Long? = null,
  val bevelIntensity: Float? = null,
  val embossDepth: Float? = null,
  val foregroundShadow: Float? = null,
  val textureGrain: Float? = null,
  val foregroundScale: Float? = null,
  val offsetX: Float? = null,
  val offsetY: Float? = null,
  val rotationDegrees: Float? = null,
  val finish: ForegroundFinish? = null,
  val tintColorArgb: Long? = null,
  val badgeAccent: BadgeAccent? = null,
) {
  fun applyTo(base: CraftStyleRecipe): CraftStyleRecipe {
    return base.copy(
      baseShape = baseShape ?: base.baseShape,
      material = material ?: base.material,
      baseColorArgb = baseColorArgb ?: base.baseColorArgb,
      bevelIntensity = bevelIntensity ?: base.bevelIntensity,
      embossDepth = embossDepth ?: base.embossDepth,
      foregroundShadow = foregroundShadow ?: base.foregroundShadow,
      textureGrain = textureGrain ?: base.textureGrain,
      foregroundScale = foregroundScale ?: base.foregroundScale,
      offsetX = offsetX ?: base.offsetX,
      offsetY = offsetY ?: base.offsetY,
      rotationDegrees = rotationDegrees ?: base.rotationDegrees,
      finish = finish ?: base.finish,
      tintColorArgb = tintColorArgb ?: base.tintColorArgb,
      badgeAccent = badgeAccent ?: base.badgeAccent,
    )
  }
}

object BuiltInCraftPresets {
  val all: List<CraftStyleRecipe> = listOf(
    CraftStyleRecipe(
      id = "ceramic_classic",
      name = "温润陶瓷",
      baseShape = BaseShape.SQUIRCLE,
      material = SurfaceMaterial.CERAMIC,
      baseColorArgb = 0xFFFCFBF8,
      bevelIntensity = 0.78f,
      embossDepth = 0.52f,
      foregroundShadow = 0.60f,
      textureGrain = 0.18f,
      foregroundScale = 0.62f,
      finish = ForegroundFinish.ORIGINAL,
    ),
    CraftStyleRecipe(
      id = "brushed_titanium",
      name = "拉丝钛金",
      baseShape = BaseShape.SQUIRCLE,
      material = SurfaceMaterial.BRUSHED_TITANIUM,
      baseColorArgb = 0xFFD9DCE0,
      bevelIntensity = 0.88f,
      embossDepth = 0.70f,
      foregroundShadow = 0.68f,
      textureGrain = 0.62f,
      foregroundScale = 0.58f,
      finish = ForegroundFinish.ORIGINAL,
      badgeAccent = BadgeAccent.CORNER_RIVET,
    ),
    CraftStyleRecipe(
      id = "obsidian_disc",
      name = "黑曜石盘",
      baseShape = BaseShape.CIRCLE,
      material = SurfaceMaterial.OBSIDIAN_MATTE,
      baseColorArgb = 0xFF25282E,
      bevelIntensity = 0.80f,
      embossDepth = 0.66f,
      foregroundShadow = 0.74f,
      textureGrain = 0.35f,
      foregroundScale = 0.56f,
      finish = ForegroundFinish.METALLIC_FOIL,
      tintColorArgb = 0xFFF2E2C4,
    ),
    CraftStyleRecipe(
      id = "vintage_leather",
      name = "复古牛皮",
      baseShape = BaseShape.STAMP,
      material = SurfaceMaterial.WARM_LEATHER,
      baseColorArgb = 0xFF8A583B,
      bevelIntensity = 0.62f,
      embossDepth = 0.74f,
      foregroundShadow = 0.65f,
      textureGrain = 0.72f,
      foregroundScale = 0.58f,
      finish = ForegroundFinish.MONO_EMBOSS,
      tintColorArgb = 0xFFF7EADB,
      badgeAccent = BadgeAccent.VERMILION_SEAL,
    ),
    CraftStyleRecipe(
      id = "anodized_copper",
      name = "阳极古铜",
      baseShape = BaseShape.CHAMFER,
      material = SurfaceMaterial.ANODIZED_COPPER,
      baseColorArgb = 0xFFC58A4B,
      bevelIntensity = 0.90f,
      embossDepth = 0.68f,
      foregroundShadow = 0.64f,
      textureGrain = 0.45f,
      foregroundScale = 0.56f,
      finish = ForegroundFinish.ENGRAVED_INSET,
      tintColorArgb = 0xFF332011,
      badgeAccent = BadgeAccent.BRASS_TAG,
    ),
    CraftStyleRecipe(
      id = "frameless_relief",
      name = "去底浮雕",
      baseShape = BaseShape.FRAMELESS,
      material = SurfaceMaterial.FROSTED_GLASS,
      baseColorArgb = 0xFFE9EEF2,
      bevelIntensity = 0.40f,
      embossDepth = 0.45f,
      foregroundShadow = 0.82f,
      textureGrain = 0.10f,
      foregroundScale = 0.82f,
      finish = ForegroundFinish.ORIGINAL,
    ),
  )
}
