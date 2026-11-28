package com.example.data.local.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
  entities = [
    ProjectEntity::class,
    AppMappingEntity::class,
    VectorAssetEntity::class,
    BuildSnapshotEntity::class,
    ManagedPackEntity::class,
    ManagedPackIconEntity::class,
  ],
  version = 3,
  exportSchema = false,
)
abstract class AppDatabase : RoomDatabase() {
  abstract fun craftDao(): CraftDao

  companion object {
    @Volatile
    private var INSTANCE: AppDatabase? = null

    val MIGRATION_2_3 = object : Migration(2, 3) {
      override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_managed_pack_icons_packId` ON `managed_pack_icons` (`packId`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_managed_pack_icons_sha256` ON `managed_pack_icons` (`sha256`)")
      }
    }

    fun getInstance(context: Context): AppDatabase {
      return INSTANCE ?: synchronized(this) {
        INSTANCE ?: Room.databaseBuilder(
          context.applicationContext,
          AppDatabase::class.java,
          "craft_icon_studio.db",
        )
          .addMigrations(MIGRATION_2_3)
          .fallbackToDestructiveMigrationFrom(1)
          .build()
          .also { INSTANCE = it }
      }
    }
  }
}

