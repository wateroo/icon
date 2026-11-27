package com.example.data.cache

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.ConcurrentHashMap

/**
 * Two-tier Memory LRU + Disk Cache with Single-Flight request deduplication
 * and bounded parallelism for smooth 60/120fps LazyColumn/LazyGrid scrolling on Android 14.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class IconThumbnailCache(context: Context) {

  private val diskCacheDir = File(context.cacheDir, "craft_thumbs").apply { mkdirs() }
  private val renderDispatcher = Dispatchers.Default.limitedParallelism(4)
  private val scope = CoroutineScope(SupervisorJob() + renderDispatcher)

  private val memoryCache: LruCache<String, ImageBitmap> = run {
    val maxKb = (Runtime.getRuntime().maxMemory() / 1024L).toInt()
    val cacheKb = (maxKb / 8).coerceIn(8 * 1024, 32 * 1024)
    object : LruCache<String, ImageBitmap>(cacheKb) {
      override fun sizeOf(key: String, value: ImageBitmap): Int {
        // Approximate 4 bytes per pixel in KB
        return ((value.width * value.height * 4) / 1024).coerceAtLeast(1)
      }
    }
  }

  private val inflight = ConcurrentHashMap<String, CompletableDeferred<ImageBitmap?>>()

  fun getMemoryCached(key: String): ImageBitmap? = memoryCache.get(key)

  suspend fun getOrProduce(
    key: String,
    persistToDisk: Boolean = true,
    producer: suspend () -> Bitmap?,
  ): ImageBitmap? {
    memoryCache.get(key)?.let { return it }

    val existing = inflight[key]
    if (existing != null) {
      return existing.await()
    }

    val deferred = CompletableDeferred<ImageBitmap?>()
    val raced = inflight.putIfAbsent(key, deferred)
    if (raced != null) {
      return raced.await()
    }

    try {
      val result = withContext(renderDispatcher) {
        if (persistToDisk) {
          readFromDisk(key)?.let { diskBmp ->
            val img = diskBmp.asImageBitmap()
            memoryCache.put(key, img)
            return@withContext img
          }
        }
        val rendered = producer() ?: return@withContext null
        if (persistToDisk) {
          writeToDisk(key, rendered)
        }
        val img = rendered.asImageBitmap()
        memoryCache.put(key, img)
        img
      }
      deferred.complete(result)
      return result
    } catch (t: Throwable) {
      deferred.complete(null)
      return null
    } finally {
      inflight.remove(key)
    }
  }

  suspend fun invalidateAll() = withContext(Dispatchers.IO) {
    memoryCache.evictAll()
    diskCacheDir.listFiles()?.forEach { it.delete() }
  }

  fun clearMemoryOnly() {
    memoryCache.evictAll()
  }

  fun estimateDiskCacheBytes(): Long {
    return diskCacheDir.listFiles()?.sumOf { it.length() } ?: 0L
  }

  private fun readFromDisk(key: String): Bitmap? {
    val file = File(diskCacheDir, sanitizeKey(key) + ".png")
    if (!file.exists()) return null
    return BitmapFactory.decodeFile(file.absolutePath)
  }

  private fun writeToDisk(key: String, bitmap: Bitmap) {
    val file = File(diskCacheDir, sanitizeKey(key) + ".png")
    runCatching {
      FileOutputStream(file).use { out ->
        bitmap.compress(Bitmap.CompressFormat.PNG, 95, out)
      }
    }
  }

  private fun sanitizeKey(key: String): String {
    return key.hashCode().toUInt().toString(16) + "_" + key.takeLast(24).replace(Regex("[^A-Za-z0-9_]"), "_")
  }
}
