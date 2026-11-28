package com.example.data.local.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
  entities = [
    ProjectEntity::class,
    AppMappingEntity::class,
    VectorAssetEntity::class,
    BuildSnapshotEntity::class,
    ManagedPackEntity::class,
    ManagedPackIconEntity::class,
  ],
  version = 2,
  exportSchema = false,
)
abstract class AppDatabase : RoomDatabase() {
  abstract fun craftDao(): CraftDao

  companion object {
    @Volatile
    private var INSTANCE: AppDatabase? = null

    fun getInstance(context: Context): AppDatabase {
      return INSTANCE ?: synchronized(this) {
        INSTANCE ?: Room.databaseBuilder(
          context.applicationContext,
          AppDatabase::class.java,
          "craft_icon_studio.db",
        ).fallbackToDestructiveMigration().build().also { INSTANCE = it }
      }
    }
  }
}

