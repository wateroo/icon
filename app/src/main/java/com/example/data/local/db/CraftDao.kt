package com.example.data.local.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface CraftDao {

  @Query("SELECT * FROM projects ORDER BY updatedAtMillis DESC")
  fun observeProjects(): Flow<List<ProjectEntity>>

  @Query("SELECT * FROM projects WHERE id = :id LIMIT 1")
  suspend fun getProjectById(id: String): ProjectEntity?

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertProject(project: ProjectEntity)

  @Query("SELECT * FROM app_mappings ORDER BY appLabel ASC")
  fun observeAppMappings(): Flow<List<AppMappingEntity>>

  @Query("SELECT * FROM app_mappings")
  suspend fun getAllAppMappingsSnapshot(): List<AppMappingEntity>

  @Query("SELECT * FROM app_mappings WHERE packageName = :packageName LIMIT 1")
  suspend fun getAppMapping(packageName: String): AppMappingEntity?

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertAppMapping(mapping: AppMappingEntity)

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertAppMappings(mappings: List<AppMappingEntity>)

  @Query("DELETE FROM app_mappings WHERE packageName NOT IN (:activePackages)")
  suspend fun pruneRemovedApps(activePackages: List<String>)

  @Query("SELECT * FROM vector_assets ORDER BY createdAtMillis DESC")
  fun observeVectorAssets(): Flow<List<VectorAssetEntity>>

  @Query("SELECT * FROM vector_assets WHERE id = :id LIMIT 1")
  suspend fun getVectorAsset(id: String): VectorAssetEntity?

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertVectorAsset(asset: VectorAssetEntity)

  @Query("DELETE FROM vector_assets WHERE id = :id")
  suspend fun deleteVectorAsset(id: String)

  @Query("SELECT * FROM build_snapshots WHERE id = 'latest' LIMIT 1")
  fun observeLatestBuildSnapshot(): Flow<BuildSnapshotEntity?>

  @Query("SELECT * FROM build_snapshots WHERE id = 'latest' LIMIT 1")
  suspend fun getLatestBuildSnapshot(): BuildSnapshotEntity?

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertBuildSnapshot(snapshot: BuildSnapshotEntity)

  @Query("SELECT * FROM managed_packs ORDER BY updatedAtMillis DESC")
  fun observeManagedPacks(): Flow<List<ManagedPackEntity>>

  @Query("SELECT * FROM managed_packs")
  suspend fun getAllManagedPacks(): List<ManagedPackEntity>

  @Query("SELECT * FROM managed_packs WHERE packId = :packId LIMIT 1")
  suspend fun getManagedPack(packId: String): ManagedPackEntity?

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertManagedPack(pack: ManagedPackEntity)

  @Query("DELETE FROM managed_packs WHERE packId = :packId")
  suspend fun deleteManagedPack(packId: String)

  @Query("SELECT * FROM managed_pack_icons WHERE packId = :packId ORDER BY title ASC")
  fun observeIconsForPack(packId: String): Flow<List<ManagedPackIconEntity>>

  @Query("SELECT * FROM managed_pack_icons WHERE packId = :packId")
  suspend fun getIconsForPack(packId: String): List<ManagedPackIconEntity>

  @Query("SELECT * FROM managed_pack_icons WHERE entryId = :entryId LIMIT 1")
  suspend fun getIconEntryById(entryId: String): ManagedPackIconEntity?

  @Query("SELECT packId, drawableName, title, mappedPackagesJson, sha256 FROM managed_pack_icons")
  suspend fun getAllPackIconLiteRows(): List<PackIconLiteRow>

  @Query("SELECT * FROM managed_pack_icons WHERE packId = :packId AND mappedPackagesJson LIKE '%' || :packageToken || '%'")
  suspend fun findIconsContainingPackage(packId: String, packageToken: String): List<ManagedPackIconEntity>

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertManagedIcons(icons: List<ManagedPackIconEntity>)

  @Query("DELETE FROM managed_pack_icons WHERE packId = :packId")
  suspend fun deleteIconsForPack(packId: String)

  @Query("DELETE FROM managed_pack_icons WHERE entryId = :entryId")
  suspend fun deleteIconEntry(entryId: String)

  @Query("DELETE FROM managed_pack_icons WHERE entryId IN (:entryIds)")
  suspend fun deleteIconEntries(entryIds: List<String>)
}

data class PackIconLiteRow(
  val packId: String,
  val drawableName: String,
  val title: String,
  val mappedPackagesJson: String,
  val sha256: String,
)

