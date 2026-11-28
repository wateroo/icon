package com.example.domain.engine

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.example.domain.model.DuplicateIconGroup
import com.example.domain.model.DuplicateIconMember
import com.example.domain.model.DuplicateReason
import java.io.File
import kotlin.math.abs

object IconDeduplicationEngine {

  data class VisualSignature(
    val dHash: Long,
    val quadColors555: Long,
    val centerRgb: Int,
    val width: Int,
    val height: Int,
  )

  data class IconDedupInput(
    val entryId: String,
    val packId: String,
    val packName: String,
    val drawableName: String,
    val title: String,
    val imagePath: String?,
    val sha256: String,
    val mappedPackages: List<String>,
    val isPreferredPack: Boolean,
    val visualSignature: VisualSignature?,
    val widthPx: Int,
    val heightPx: Int,
  )

  fun computeVisualSignature(file: File): VisualSignature? {
    if (!file.exists() || file.length() <= 0L) return null
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.absolutePath, bounds)
    val srcW = bounds.outWidth
    val srcH = bounds.outHeight
    if (srcW <= 0 || srcH <= 0) return null

    var sampleSize = 1
    while (srcW / (sampleSize * 2) >= 24 && srcH / (sampleSize * 2) >= 24) {
      sampleSize *= 2
    }
    val decodeOpts = BitmapFactory.Options().apply {
      inSampleSize = sampleSize
      inPreferredConfig = Bitmap.Config.ARGB_8888
    }
    val decoded = BitmapFactory.decodeFile(file.absolutePath, decodeOpts) ?: return null
    return try {
      computeVisualSignatureFromBitmap(decoded, srcW, srcH)
    } finally {
      decoded.recycle()
    }
  }

  fun computeVisualSignatureFromBitmap(
    bitmap: Bitmap,
    originalWidth: Int = bitmap.width,
    originalHeight: Int = bitmap.height,
  ): VisualSignature? {
    if (bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) return null
    val scaled = if (bitmap.width != 16 || bitmap.height != 16) {
      Bitmap.createScaledBitmap(bitmap, 16, 16, true)
    } else {
      bitmap
    }
    return try {
      val pixels = IntArray(16 * 16)
      scaled.getPixels(pixels, 0, 16, 0, 0, 16, 16)
      computeVisualSignatureFromArgb(pixels, 16, 16, originalWidth, originalHeight)
    } finally {
      if (scaled !== bitmap) scaled.recycle()
    }
  }

  /**
   * Pure-Kotlin visual signature computation from any ARGB pixel buffer.
   * Composites transparent pixels onto a neutral light-gray backdrop so
   * transparent borders don't distort luminance or color comparisons.
   */
  fun computeVisualSignatureFromArgb(
    argb: IntArray,
    gridW: Int,
    gridH: Int,
    originalWidth: Int = gridW,
    originalHeight: Int = gridH,
  ): VisualSignature {
    if (gridW <= 0 || gridH <= 0 || argb.size < gridW * gridH) {
      return VisualSignature(0L, 0L, 0, originalWidth, originalHeight)
    }

    // 1. Sample 9x8 luminance grid for 64-bit dHash
    val luma9x8 = IntArray(9 * 8)
    for (y in 0 until 8) {
      val sy = ((y + 0.5f) * gridH / 8f).toInt().coerceIn(0, gridH - 1)
      for (x in 0 until 9) {
        val sx = ((x + 0.5f) * gridW / 9f).toInt().coerceIn(0, gridW - 1)
        val c = argb[sy * gridW + sx]
        val (r, g, b) = compositeOverNeutral(c)
        luma9x8[y * 9 + x] = (r * 77 + g * 150 + b * 29) ushr 8
      }
    }
    var dHash = 0L
    var bitIdx = 0
    for (y in 0 until 8) {
      val rowOffset = y * 9
      for (x in 0 until 8) {
        if (luma9x8[rowOffset + x] > luma9x8[rowOffset + x + 1]) {
          dHash = dHash or (1L shl bitIdx)
        }
        bitIdx++
      }
    }

    // 2. Compute 4 quadrant RGB555 colors packed into 60 bits of quadColors555
    val halfW = (gridW / 2).coerceAtLeast(1)
    val halfH = (gridH / 2).coerceAtLeast(1)
    var quadPacked = 0L
    val quadRanges = arrayOf(
      intArrayOf(0, halfW, 0, halfH),
      intArrayOf(halfW, gridW, 0, halfH),
      intArrayOf(0, halfW, halfH, gridH),
      intArrayOf(halfW, gridW, halfH, gridH),
    )
    for (q in 0 until 4) {
      val range = quadRanges[q]
      var sumR = 0
      var sumG = 0
      var sumB = 0
      var count = 0
      for (y in range[2] until range[3].coerceAtLeast(range[2] + 1)) {
        val yy = y.coerceIn(0, gridH - 1)
        for (x in range[0] until range[1].coerceAtLeast(range[0] + 1)) {
          val xx = x.coerceIn(0, gridW - 1)
          val (r, g, b) = compositeOverNeutral(argb[yy * gridW + xx])
          sumR += r
          sumG += g
          sumB += b
          count++
        }
      }
      val c = count.coerceAtLeast(1)
      val r5 = ((sumR / c) ushr 3) and 0x1F
      val g5 = ((sumG / c) ushr 3) and 0x1F
      val b5 = ((sumB / c) ushr 3) and 0x1F
      val rgb555 = ((r5 shl 10) or (g5 shl 5) or b5).toLong()
      quadPacked = quadPacked or (rgb555 shl (q * 15))
    }

    // 3. Center 50% average RGB
    val cStartX = (gridW / 4).coerceIn(0, gridW - 1)
    val cEndX = (gridW * 3 / 4).coerceAtLeast(cStartX + 1).coerceAtMost(gridW)
    val cStartY = (gridH / 4).coerceIn(0, gridH - 1)
    val cEndY = (gridH * 3 / 4).coerceAtLeast(cStartY + 1).coerceAtMost(gridH)
    var cR = 0
    var cG = 0
    var cB = 0
    var cCount = 0
    for (y in cStartY until cEndY) {
      for (x in cStartX until cEndX) {
        val (r, g, b) = compositeOverNeutral(argb[y * gridW + x])
        cR += r
        cG += g
        cB += b
        cCount++
      }
    }
    val cc = cCount.coerceAtLeast(1)
    val centerRgb = (((cR / cc) and 0xFF) shl 16) or (((cG / cc) and 0xFF) shl 8) or ((cB / cc) and 0xFF)

    return VisualSignature(
      dHash = dHash,
      quadColors555 = quadPacked,
      centerRgb = centerRgb,
      width = originalWidth,
      height = originalHeight,
    )
  }

  private fun compositeOverNeutral(argb: Int): Triple<Int, Int, Int> {
    val a = (argb ushr 24) and 0xFF
    val r = (argb ushr 16) and 0xFF
    val g = (argb ushr 8) and 0xFF
    val b = argb and 0xFF
    if (a == 255) return Triple(r, g, b)
    val bg = 240
    val inv = 255 - a
    return Triple(
      (r * a + bg * inv) / 255,
      (g * a + bg * inv) / 255,
      (b * a + bg * inv) / 255,
    )
  }

  fun isVisuallySimilar(a: VisualSignature, b: VisualSignature): Boolean {
    val hashDist = java.lang.Long.bitCount(a.dHash xor b.dHash)
    if (hashDist > 5) return false

    val ar = (a.centerRgb ushr 16) and 0xFF
    val ag = (a.centerRgb ushr 8) and 0xFF
    val ab = a.centerRgb and 0xFF
    val br = (b.centerRgb ushr 16) and 0xFF
    val bg = (b.centerRgb ushr 8) and 0xFF
    val bb = b.centerRgb and 0xFF
    if (abs(ar - br) > 26 || abs(ag - bg) > 26 || abs(ab - bb) > 26) return false

    for (q in 0 until 4) {
      val qa = ((a.quadColors555 ushr (q * 15)) and 0x7FFFL).toInt()
      val qb = ((b.quadColors555 ushr (q * 15)) and 0x7FFFL).toInt()
      val rDiff = abs(((qa ushr 10) and 0x1F) - ((qb ushr 10) and 0x1F))
      val gDiff = abs(((qa ushr 5) and 0x1F) - ((qb ushr 5) and 0x1F))
      val bDiff = abs((qa and 0x1F) - (qb and 0x1F))
      if (rDiff > 4 || gDiff > 4 || bDiff > 4) return false
    }
    return true
  }

  fun findDuplicateGroups(
    inputs: List<IconDedupInput>,
    appLabelsByPkg: Map<String, String> = emptyMap(),
    includeSameAppMultiple: Boolean = false,
  ): List<DuplicateIconGroup> {
    if (inputs.size < 2) return emptyList()

    val sorted = inputs.sortedWith(
      compareByDescending<IconDedupInput> { if (it.mappedPackages.isNotEmpty()) 1 else 0 }
        .thenByDescending { if (it.isPreferredPack) 1 else 0 }
        .thenByDescending { it.widthPx * it.heightPx }
        .thenByDescending { if (isReadableTitle(it.title)) 1 else 0 }
        .thenBy { it.entryId },
    )

    val groups = mutableListOf<DuplicateIconGroup>()
    val consumedIds = HashSet<String>(sorted.size)

    // Pass 1: Exact SHA-256 duplicates
    val bySha = sorted.filter { it.sha256.isNotBlank() }.groupBy { it.sha256 }
    for ((sha, cluster) in bySha) {
      if (cluster.size < 2) continue
      val primary = cluster.first()
      val dups = cluster.drop(1)
      dups.forEach { consumedIds.add(it.entryId) }
      groups += DuplicateIconGroup(
        groupId = "exact_${sha.take(16)}_${primary.entryId}",
        reason = DuplicateReason.EXACT_HASH,
        detailLabel = "完全相同图标文件 (${cluster.size} 份)",
        primary = primary.toMember(isKeepPrimary = true),
        duplicates = dups.map { it.toMember(isKeepPrimary = false) },
      )
    }

    // Pass 2: Visually similar duplicates using coarse RGB bucketing for fast O(N) scan
    val remainingForVisual = sorted.filter { !consumedIds.contains(it.entryId) && it.visualSignature != null }
    val buckets = HashMap<Int, MutableList<IconDedupInput>>()
    val visualConsumed = HashSet<String>()

    for (item in remainingForVisual) {
      val sig = item.visualSignature ?: continue
      val rBin = ((sig.centerRgb ushr 16) and 0xFF) ushr 5
      val gBin = ((sig.centerRgb ushr 8) and 0xFF) ushr 5
      val bBin = (sig.centerRgb and 0xFF) ushr 5

      var matchedPrimary: IconDedupInput? = null
      outer@ for (dr in -1..1) {
        val nr = rBin + dr
        if (nr !in 0..7) continue
        for (dg in -1..1) {
          val ng = gBin + dg
          if (ng !in 0..7) continue
          for (db in -1..1) {
            val nb = bBin + db
            if (nb !in 0..7) continue
            val key = (nr shl 6) or (ng shl 3) or nb
            val bucketItems = buckets[key] ?: continue
            for (cand in bucketItems) {
              val candSig = cand.visualSignature ?: continue
              if (isVisuallySimilar(candSig, sig)) {
                matchedPrimary = cand
                break@outer
              }
            }
          }
        }
      }

      if (matchedPrimary == null) {
        val key = (rBin shl 6) or (gBin shl 3) or bBin
        buckets.getOrPut(key) { mutableListOf() }.add(item)
      } else {
        visualConsumed.add(item.entryId)
        val groupKey = "vis_${matchedPrimary.entryId}"
        val existingIdx = groups.indexOfFirst { it.groupId == groupKey }
        if (existingIdx >= 0) {
          val old = groups[existingIdx]
          groups[existingIdx] = old.copy(
            detailLabel = "视觉相似图标 (${old.duplicates.size + 2} 份)",
            duplicates = old.duplicates + item.toMember(isKeepPrimary = false),
          )
        } else {
          groups += DuplicateIconGroup(
            groupId = groupKey,
            reason = DuplicateReason.VISUAL_SIMILAR,
            detailLabel = "视觉相似 / 同图不同尺寸 (2 份)",
            primary = matchedPrimary.toMember(isKeepPrimary = true),
            duplicates = listOf(item.toMember(isKeepPrimary = false)),
          )
        }
      }
    }
    consumedIds.addAll(visualConsumed)

    // Pass 3 (opt-in only): Same-app multiple bound icons (different artwork both bound to the exact same package)
    if (includeSameAppMultiple) {
      val remainingForApp = sorted.filter { !consumedIds.contains(it.entryId) && it.mappedPackages.isNotEmpty() }
      val byAppPkg = LinkedHashMap<String, MutableList<IconDedupInput>>()
      for (item in remainingForApp) {
        for (pkg in item.mappedPackages) {
          byAppPkg.getOrPut(pkg) { mutableListOf() }.add(item)
        }
      }

      val seenInSameAppPass = HashSet<String>()
      for ((pkg, list) in byAppPkg) {
        val distinctEntries = list.distinctBy { it.entryId }.filter { !seenInSameAppPass.contains(it.entryId) }
        if (distinctEntries.size < 2) continue
        val primary = distinctEntries.first()
        val dups = distinctEntries.drop(1)
        dups.forEach { seenInSameAppPass.add(it.entryId) }
        val appLabel = appLabelsByPkg[pkg]?.takeIf { it.isNotBlank() } ?: pkg
        groups += DuplicateIconGroup(
          groupId = "app_${pkg}_${primary.entryId}",
          reason = DuplicateReason.SAME_APP_MULTIPLE,
          detailLabel = "同一应用多款不同图标：$appLabel ($pkg)",
          primary = primary.toMember(isKeepPrimary = true),
          duplicates = dups.map { it.toMember(isKeepPrimary = false) },
        )
      }
    }

    return groups
  }

  private fun isReadableTitle(title: String): Boolean {
    if (title.isBlank()) return false
    if (title.startsWith("icon", ignoreCase = true) && title.any { it.isDigit() }) return false
    return true
  }

  private fun IconDedupInput.toMember(isKeepPrimary: Boolean) = DuplicateIconMember(
    entryId = entryId,
    packId = packId,
    packName = packName,
    drawableName = drawableName,
    title = title,
    imagePath = imagePath,
    sha256 = sha256,
    mappedPackages = mappedPackages,
    widthPx = widthPx,
    heightPx = heightPx,
    isKeepPrimary = isKeepPrimary,
  )
}
