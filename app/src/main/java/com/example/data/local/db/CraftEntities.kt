package com.example.data.local.db

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "projects")
data class ProjectEntity(
  @PrimaryKey val id: String,
  val name: String,
  val outputPackageName: String,
  val versionCode: Int,
  val versionName: String,
  val preferredPackSource: String?,
  val globalRecipeJson: String,
  val updatedAtMillis: Long,
)

@Entity(tableName = "app_mappings")
data class AppMappingEntity(
  @PrimaryKey val packageName: String,
  val activityName: String,
  val appLabel: String,
  val pinyinKey: String,
  val statusName: String,
  val selectedCandidateId: String,
  val candidatesJson: String,
  val updatedAtMillis: Long,
)

@Entity(tableName = "vector_assets")
data class VectorAssetEntity(
  @PrimaryKey val id: String,
  val name: String,
  val category: String,
  val pinyinKey: String,
  val sourceTypeName: String,
  val parsedVectorJson: String,
  val sha256: String,
  val createdAtMillis: Long,
)

@Entity(tableName = "build_snapshots")
data class BuildSnapshotEntity(
  @PrimaryKey val id: String = "latest",
  val buildVersion: Int,
  val lastBuiltAtMillis: Long,
  val exportedApkFileName: String,
  val builtSignaturesJson: String,
)

@Entity(tableName = "managed_packs")
data class ManagedPackEntity(
  @PrimaryKey val packId: String,
  val name: String,
  val packageName: String,
  val sourceType: String,
  val iconCount: Int,
  val isEnabled: Boolean,
  val isPreferred: Boolean,
  val createdAtMillis: Long,
  val updatedAtMillis: Long,
)

@Entity(
  tableName = "managed_pack_icons",
  indices = [
    Index(value = ["packId"]),
    Index(value = ["sha256"]),
    Index(value = ["visualHash"]),
  ],
)
data class ManagedPackIconEntity(
  @PrimaryKey val entryId: String,
  val packId: String,
  val drawableName: String,
  val title: String,
  val category: String,
  val mappedPackagesJson: String,
  val imagePath: String?,
  val sha256: String,
  val isVector: Boolean,
  val visualHash: String = "",
  val styleTag: String = "",
  val sourcePackName: String = "",
  val sourcePackId: String = "",
)

