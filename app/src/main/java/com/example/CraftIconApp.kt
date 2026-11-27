package com.example

import android.app.Application
import android.content.Context
import com.example.data.cache.IconThumbnailCache
import com.example.data.local.db.AppDatabase
import com.example.data.local.prefs.SettingsDataStore
import com.example.data.repository.CraftIconRepository
import com.example.data.source.PackageScannerRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class AppContainer(context: Context) {
  private val appContext = context.applicationContext
  val database: AppDatabase by lazy { AppDatabase.getInstance(appContext) }
  val settingsDataStore: SettingsDataStore by lazy { SettingsDataStore(appContext) }
  val packageScanner: PackageScannerRepository by lazy { PackageScannerRepository(appContext) }
  val thumbnailCache: IconThumbnailCache by lazy { IconThumbnailCache(appContext) }
  val repository: CraftIconRepository by lazy {
    CraftIconRepository(
      context = appContext,
      db = database,
      settings = settingsDataStore,
      scanner = packageScanner,
      thumbnailCache = thumbnailCache,
    )
  }
}

class CraftIconApp : Application() {
  lateinit var container: AppContainer
    private set

  private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

  override fun onCreate() {
    super.onCreate()
    container = AppContainer(this)
    appScope.launch {
      container.repository.ensureInitialized()
    }
  }
}
