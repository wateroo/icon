package com.example.data.local.db

import androidx.room.Entity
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
