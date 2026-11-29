package com.example.domain.model

import androidx.compose.runtime.Immutable
import kotlinx.serialization.Serializable

@Serializable
enum class IconSourceType(val label: String) {
  AUTO_CRAFT("自动规则"),
  INSTALLED_PACK("已安装图标包"),
  IMPORTED_PACK("导入图标包"),
  VECTOR_CUSTOM("本地矢量"),
  BUILTIN_GLYPH("匠心图库"),
  APP_ORIGINAL("应用原图"),
}

@Serializable
enum class AdaptationStatus(val label: String) {
  AUTO_ADAPTED("自动适配"),
  CUSTOM_OVERRIDDEN("自定义精修"),
  UNADAPTED("未适配"),
}

@Immutable
@Serializable
data class VectorPathElement(
  val pathData: String,
  val fillColorArgb: Long? = null,
  val strokeColorArgb: Long? = null,
  val strokeWidth: Float = 0f,
  val fillAlpha: Float = 1f,
)

@Immutable
@Serializable
data class ParsedVectorGraphic(
  val viewportWidth: Float = 24f,
  val viewportHeight: Float = 24f,
  val paths: List<VectorPathElement>,
  val sha256: String = "",
)

@Immutable
data class InstalledIconPackInfo(
  val packageName: String,
  val label: String,
  val iconCount: Int,
  val hasAppFilter: Boolean,
)

@Immutable
@Serializable
data class IconStyleCandidate(
  val candidateId: String,
  val title: String,
  val sourceType: IconSourceType,
  val sourceRef: String,
  val sourceLabel: String,
  val packPackageName: String? = null,
  val drawableName: String? = null,
  val vectorAssetId: String? = null,
  val imagePath: String? = null,
  val override: IconLayerOverride? = null,
  val sha256: String = "",
  val styleTag: String = "",
  val sourcePackName: String = "",
  val visualHash: String = "",
)

@Immutable
data class AppAdaptationEntry(
  val packageName: String,
  val activityName: String,
  val appLabel: String,
  val pinyinKey: String,
  val status: AdaptationStatus,
  val selectedCandidateId: String,
  val candidates: List<IconStyleCandidate>,
  val effectiveRecipe: CraftStyleRecipe,
) {
  val selectedCandidate: IconStyleCandidate?
    get() = candidates.firstOrNull { it.candidateId == selectedCandidateId } ?: candidates.firstOrNull()

  val componentInfoKey: String
    get() = "ComponentInfo{$packageName/$activityName}"
}

@Immutable
data class CatalogIconItem(
  val id: String,
  val name: String,
  val category: String,
  val pinyinKey: String,
  val sourceType: IconSourceType,
  val sourceRef: String,
  val packPackageName: String? = null,
  val drawableName: String? = null,
  val imagePath: String? = null,
  val vectorGraphic: ParsedVectorGraphic? = null,
  val mappedPackages: List<String> = emptyList(),
  val sha256: String = "",
)

@Immutable
@Serializable
data class IconPackProject(
  val id: String = "default_craft_pack",
  val name: String = "匠心专属图标包",
  val outputPackageName: String = "com.crafticon.pack.artisan",
  val versionCode: Int = 1,
  val versionName: String = "1.0",
  val preferredPackSource: String? = null,
  val globalRecipe: CraftStyleRecipe = BuiltInCraftPresets.all.first(),
  val updatedAtMillis: Long = System.currentTimeMillis(),
)

@Immutable
@Serializable
data class PackBuildSnapshot(
  val buildVersion: Int = 0,
  val lastBuiltAtMillis: Long = 0L,
  val exportedApkFileName: String = "",
  val builtPackageSignatures: Map<String, String> = emptyMap(),
)

enum class ApkBuildStage(val label: String) {
  IDLE("待构建"),
  RENDERING_ICONS("正在渲染拟物高清切图"),
  ENCODING_MANIFEST("正在编码二进制清单与映射表"),
  BUILDING_ARSC("正在构建 4 字节对齐资源索引表"),
  SIGNING_APK("正在执行 Android 14 APK v1+v2 签名"),
  WRITING_OUTPUT("正在写入导出文件"),
  SUCCESS("构建完成"),
  ERROR("构建失败"),
}

@Immutable
data class ApkBuildProgress(
  val stage: ApkBuildStage = ApkBuildStage.IDLE,
  val processedCount: Int = 0,
  val totalCount: Int = 0,
  val currentAppName: String = "",
  val outputPathLabel: String = "",
  val outputContentUri: String? = null,
  val errorMessage: String? = null,
) {
  val fraction: Float
    get() = if (totalCount <= 0) 0f else (processedCount.toFloat() / totalCount.toFloat()).coerceIn(0f, 1f)
}

@Immutable
data class ManagedIconPackSummary(
  val packId: String,
  val name: String,
  val packageName: String,
  val sourceType: String,
  val iconCount: Int,
  val matchedAppCount: Int,
  val matchRatio: Float,
  val redundantCount: Int,
  val duplicateCount: Int,
  val isEnabled: Boolean,
  val isPreferred: Boolean,
  val updatedAtMillis: Long,
  val isInstalledSystemPack: Boolean = false,
  val categoryTag: String = "",
)

@Immutable
data class InferredAppSuggestion(
  val packageName: String,
  val appLabel: String,
  val confidenceScore: Int,
  val reason: String,
)

@Immutable
data class UnmappedIconDiagnosticItem(
  val entryId: String,
  val packId: String,
  val packName: String,
  val packPackageName: String,
  val drawableName: String,
  val title: String,
  val imagePath: String?,
  val suggestions: List<InferredAppSuggestion>,
) {
  val topSuggestion: InferredAppSuggestion? get() = suggestions.firstOrNull()
  val hasHighConfidence: Boolean get() = (topSuggestion?.confidenceScore ?: 0) >= 80
}

enum class DuplicateReason(val label: String) {
  EXACT_HASH("完全相同文件"),
  VISUAL_SIMILAR("视觉相似/同图不同尺寸"),
  SAME_APP_MULTIPLE("同一应用多枚图标"),
}

@Immutable
data class DuplicateIconMember(
  val entryId: String,
  val packId: String,
  val packName: String,
  val drawableName: String,
  val title: String,
  val imagePath: String?,
  val sha256: String,
  val mappedPackages: List<String>,
  val widthPx: Int,
  val heightPx: Int,
  val isKeepPrimary: Boolean,
  val styleTag: String = "",
  val sourcePackName: String = "",
  val pHashHex: String = "",
)

@Immutable
data class DuplicateIconGroup(
  val groupId: String,
  val reason: DuplicateReason,
  val detailLabel: String,
  val primary: DuplicateIconMember,
  val duplicates: List<DuplicateIconMember>,
)

object PackCategoryPresets {
  val defaults = listOf(
    "拟物/立体",
    "扁平/简约",
    "线性/极简",
    "系统补充",
    "经典/怀旧",
    "备用/归档",
  )
}


