package com.example

import com.example.data.source.ExternalPackImporter
import com.example.domain.engine.IconDeduplicationEngine
import com.example.domain.engine.apk.BinaryXmlDecoder
import com.example.domain.engine.apk.BinaryXmlEncoder
import com.example.domain.model.DuplicateReason
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ExampleUnitTest {

  @Test
  fun binaryXmlDecoder_roundTripsBinaryAppFilter() {
    val entries = listOf(
      "ComponentInfo{com.tencent.mm/com.tencent.mm.ui.LauncherUI}" to "wechat",
      "ComponentInfo{com.eg.android.AlipayGphone/com.eg.android.AlipayGphone.AlipayLogin}" to "alipay",
    )
    val encoded = BinaryXmlEncoder.encodeAppFilter(entries)
    assertTrue(BinaryXmlDecoder.isBinaryXml(encoded))

    val decoded = BinaryXmlDecoder.parseAppFilter(encoded)
    assertEquals(entries, decoded)
    assertEquals("com.tencent.mm", ExternalPackImporter.extractTargetPackage(decoded[0].first))
    assertEquals("com.eg.android.AlipayGphone", ExternalPackImporter.extractTargetPackage(decoded[1].first))
  }

  @Test
  fun binaryXmlDecoder_roundTripsBinaryManifestAndDrawableXml() {
    val manifestBytes = BinaryXmlEncoder.encodeManifest(
      packageName = "com.example.testiconpack",
      appLabelResId = 0x7f040000,
      appIconResId = 0x7f020000,
      versionCode = 3,
      versionName = "1.2",
    )
    val (pkg, _) = BinaryXmlDecoder.parseManifestInfo(manifestBytes)
    assertEquals("com.example.testiconpack", pkg)

    val drawableBytes = BinaryXmlEncoder.encodeDrawableXml(listOf("ic_app_0001", "ic_app_0002"))
    val names = BinaryXmlDecoder.parseDrawableNames(drawableBytes)
    assertEquals(listOf("ic_app_0001", "ic_app_0002"), names)
  }

  @Test
  fun binaryXmlDecoder_parsesPlainXmlAppFilter() {
    val xml = """
      <?xml version="1.0" encoding="utf-8"?>
      <resources>
        <item component="ComponentInfo{com.ss.android.ugc.aweme/.main.MainActivity}" drawable="douyin" />
        <item component="ComponentInfo{com.taobao.taobao/com.taobao.tao.TBMainActivity}" drawable="taobao" />
      </resources>
    """.trimIndent().toByteArray(StandardCharsets.UTF_8)

    val decoded = BinaryXmlDecoder.parseAppFilter(xml)
    assertEquals(2, decoded.size)
    assertEquals("douyin", decoded[0].second)
    assertEquals("com.ss.android.ugc.aweme", ExternalPackImporter.extractTargetPackage(decoded[0].first))
    assertEquals("taobao", decoded[1].second)
  }

  @Test
  fun binaryXmlDecoder_parsesUtf8StringPoolAxml() {
    val strings = listOf("resources", "item", "component", "drawable", "ComponentInfo{com.demo.app/.Main}", "demo_icon")
    val strData = ByteArrayOutputStream()
    val offsets = IntArray(strings.size)
    for (i in strings.indices) {
      offsets[i] = strData.size()
      val bytes = strings[i].toByteArray(StandardCharsets.UTF_8)
      strData.write(strings[i].length and 0x7F)
      strData.write(bytes.size and 0x7F)
      strData.write(bytes)
      strData.write(0)
    }
    while (strData.size() % 4 != 0) strData.write(0)
    val strBytes = strData.toByteArray()
    val poolStringsStart = 28 + strings.size * 4
    val poolSize = poolStringsStart + strBytes.size

    val elemSize = 36 + 2 * 20
    val totalSize = 8 + poolSize + elemSize + 24
    val buf = ByteBuffer.allocate(totalSize).order(ByteOrder.LITTLE_ENDIAN).apply {
      putShort(0x0003)
      putShort(8)
      putInt(totalSize)
      // String pool (UTF-8 flag = 0x0100)
      putShort(0x0001)
      putShort(28)
      putInt(poolSize)
      putInt(strings.size)
      putInt(0)
      putInt(0x0100)
      putInt(poolStringsStart)
      putInt(0)
      offsets.forEach { putInt(it) }
      put(strBytes)
      // Start element <item component="..." drawable="..."/>
      putShort(0x0102)
      putShort(16)
      putInt(elemSize)
      putInt(1)
      putInt(-1)
      putInt(-1)
      putInt(1) // "item"
      putShort(20)
      putShort(20)
      putShort(2)
      putShort(0)
      putShort(0)
      putShort(0)
      // attr 0
      putInt(-1); putInt(2); putInt(4); putShort(8); put(0); put(0x03); putInt(4)
      // attr 1
      putInt(-1); putInt(3); putInt(5); putShort(8); put(0); put(0x03); putInt(5)
      // End element
      putShort(0x0103)
      putShort(16)
      putInt(24)
      putInt(1)
      putInt(-1)
      putInt(-1)
      putInt(1)
    }.array()

    val decoded = BinaryXmlDecoder.parseAppFilter(buf)
    assertEquals(listOf("ComponentInfo{com.demo.app/.Main}" to "demo_icon"), decoded)
  }

  @Test
  fun externalPackImporter_stripDrawableRefPreservesDottedNames() {
    assertEquals("com.tencent.mm", ExternalPackImporter.stripDrawableRef("@drawable/com.tencent.mm"))
    assertEquals("ic_app.v2", ExternalPackImporter.stripDrawableRef("res/drawable-xxhdpi/ic_app.v2.png"))
    assertEquals("wechat", ExternalPackImporter.stripDrawableRef("wechat.webp"))
    assertEquals("alipay_nine", ExternalPackImporter.stripDrawableRef("alipay_nine.9.png"))
  }

  @Test
  fun binaryXmlDecoder_decodesPlainVectorXml() {
    val vectorXml = """
      <vector xmlns:android="http://schemas.android.com/apk/res/android"
          android:viewportWidth="48"
          android:viewportHeight="48">
          <path android:fillColor="#FF112233" android:pathData="M4,4 L44,44 Z" />
      </vector>
    """.trimIndent().toByteArray(StandardCharsets.UTF_8)

    val parsed = BinaryXmlDecoder.decodeVectorGraphic(vectorXml)
    assertEquals(48f, parsed?.viewportWidth)
    assertEquals(48f, parsed?.viewportHeight)
    assertEquals(1, parsed?.paths?.size)
    assertEquals("M4,4 L44,44 Z", parsed?.paths?.first()?.pathData)
    assertEquals(0xFF112233L, parsed?.paths?.first()?.fillColorArgb)
  }

  @Test
  fun diagnosticsEngine_infersPackagesViaHashDottedAliasAndNoClue() {
    val installedApps = listOf(
      com.example.domain.engine.UnmappedIconDiagnosticsEngine.InstalledAppRef(
        packageName = "com.tencent.mm",
        appLabel = "微信",
        pinyinKey = "微信|wx|com.tencent.mm",
      ),
      com.example.domain.engine.UnmappedIconDiagnosticsEngine.InstalledAppRef(
        packageName = "com.mfcloudcalculate.networkdisk",
        appLabel = "123云盘",
        pinyinKey = "123云盘|123yp|com.mfcloudcalculate.networkdisk",
      ),
      com.example.domain.engine.UnmappedIconDiagnosticsEngine.InstalledAppRef(
        packageName = "tv.danmaku.bili",
        appLabel = "哔哩哔哩",
        pinyinKey = "哔哩哔哩|blbl|tv.danmaku.bili",
      ),
    )

    val icons = listOf(
      com.example.domain.engine.UnmappedIconDiagnosticsEngine.UnmappedInputIcon(
        entryId = "e_hash",
        packId = "p1",
        packName = "整合包",
        packPackageName = "com.crafticon.merged.test",
        drawableName = "icon650a3ba8",
        title = "Icon650a3ba8",
        imagePath = null,
        sha256 = "sha_123pan",
      ),
      com.example.domain.engine.UnmappedIconDiagnosticsEngine.UnmappedInputIcon(
        entryId = "e_dotted",
        packId = "p1",
        packName = "整合包",
        packPackageName = "com.crafticon.merged.test",
        drawableName = "com_tencent_mm",
        title = "Com tencent mm",
        imagePath = null,
        sha256 = "sha_other_1",
      ),
      com.example.domain.engine.UnmappedIconDiagnosticsEngine.UnmappedInputIcon(
        entryId = "e_alias",
        packId = "p1",
        packName = "整合包",
        packPackageName = "com.crafticon.merged.test",
        drawableName = "ic_bilibili_alt",
        title = "Ic bilibili alt",
        imagePath = null,
        sha256 = "sha_other_2",
      ),
      com.example.domain.engine.UnmappedIconDiagnosticsEngine.UnmappedInputIcon(
        entryId = "e_unknown",
        packId = "p1",
        packName = "整合包",
        packPackageName = "com.crafticon.merged.test",
        drawableName = "calendar_day_31",
        title = "Calendar day 31",
        imagePath = null,
        sha256 = "sha_unknown",
      ),
    )

    val report = com.example.domain.engine.UnmappedIconDiagnosticsEngine.diagnose(
      unmappedIcons = icons,
      installedApps = installedApps,
      sha256ToPkgs = mapOf("sha_123pan" to setOf("com.mfcloudcalculate.networkdisk")),
      installedDrawableToPkgs = emptyMap(),
      otherPackDrawableToPkgs = emptyMap(),
    )

    val byId = report.associateBy { it.entryId }
    assertEquals("com.mfcloudcalculate.networkdisk", byId["e_hash"]?.topSuggestion?.packageName)
    assertEquals(100, byId["e_hash"]?.topSuggestion?.confidenceScore)

    assertEquals("com.tencent.mm", byId["e_dotted"]?.topSuggestion?.packageName)
    assertTrue((byId["e_dotted"]?.topSuggestion?.confidenceScore ?: 0) >= 90)

    assertEquals("tv.danmaku.bili", byId["e_alias"]?.topSuggestion?.packageName)
    assertTrue((byId["e_alias"]?.topSuggestion?.confidenceScore ?: 0) >= 80)

    assertTrue(byId["e_unknown"]?.suggestions?.isEmpty() == true)
  }

  @Test
  fun externalPackImporter_processes5200IconsConcurrentlyWithoutLoss() {
    val totalIcons = 5200
    val tempRoot = Files.createTempDirectory("crafticon_5k_test").toFile()
    try {
      val zipFile = File(tempRoot, "mega_pack_5200.zip")
      val vaultDir = File(tempRoot, "vault")

      // Minimal valid 64x64 PNG header + IHDR chunk (>= 33 bytes)
      val minimalPng64x64 = ByteBuffer.allocate(33).order(ByteOrder.BIG_ENDIAN).apply {
        put(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A))
        putInt(13)
        put(byteArrayOf('I'.code.toByte(), 'H'.code.toByte(), 'D'.code.toByte(), 'R'.code.toByte()))
        putInt(64)
        putInt(64)
        put(8)
        put(6)
        put(0)
        put(0)
        put(0)
        putInt(0)
      }.array()

      val appFilterBuilder = StringBuilder("<resources>\n")
      appFilterBuilder.append("  <item component=\"ComponentInfo{com.tencent.mm/.Launcher}\" drawable=\"app_icon_0000\" />\n")
      appFilterBuilder.append("  <item component=\"ComponentInfo{com.eg.android.AlipayGphone/.Main}\" drawable=\"app_icon_5199\" />\n")
      appFilterBuilder.append("</resources>")

      ZipOutputStream(zipFile.outputStream().buffered()).use { zos ->
        zos.putNextEntry(ZipEntry("assets/appfilter.xml"))
        zos.write(appFilterBuilder.toString().toByteArray(StandardCharsets.UTF_8))
        zos.closeEntry()

        val iconPayload = minimalPng64x64.copyOf(64)
        for (i in 0 until totalIcons) {
          val stem = String.format("app_icon_%04d", i)
          // Vary payload slightly per entry so SHA-256 differs realistically
          iconPayload[33] = (i and 0xFF).toByte()
          iconPayload[34] = ((i ushr 8) and 0xFF).toByte()
          zos.putNextEntry(ZipEntry("res/drawable-xxhdpi/$stem.png"))
          zos.write(iconPayload)
          zos.closeEntry()
        }
      }

      val maxObservedDone = AtomicInteger(0)
      val lastObservedTotal = AtomicInteger(0)

      val result = runBlocking {
        ExternalPackImporter.importPackFromArchiveFile(
          archiveFile = zipFile,
          vaultDir = vaultDir,
          packId = "pack_test_5200",
          fileBaseName = "MegaPack5200",
          detectedPkgHint = "com.example.megapack5200",
          detectedLabelHint = "MegaPack 5200",
          onProgress = { done, total ->
            maxObservedDone.accumulateAndGet(done, ::maxOf)
            lastObservedTotal.set(total)
          },
        )
      }.getOrThrow()

      assertEquals(totalIcons, result.iconCount)
      assertEquals(totalIcons, result.entries.size)
      assertEquals("MegaPack 5200", result.name)
      assertEquals("com.example.megapack5200", result.packageName)
      assertEquals(totalIcons, maxObservedDone.get())
      assertEquals(totalIcons, lastObservedTotal.get())

      val byDrawable = result.entries.associateBy { it.drawableName }
      assertEquals(listOf("com.tencent.mm"), byDrawable["app_icon_0000"]?.mappedPackages)
      assertEquals(listOf("com.eg.android.AlipayGphone"), byDrawable["app_icon_5199"]?.mappedPackages)
      assertNull(byDrawable["app_icon_2500"]?.pngBytes)
      assertEquals(64, byDrawable["app_icon_2500"]?.sha256?.length)
      assertTrue(File(vaultDir, "app_icon_2500.png").exists())
    } finally {
      tempRoot.deleteRecursively()
    }
  }

  @Test
  fun iconDeduplicationEngine_detectsExactVisualAndSameAppDuplicatesWithoutColorFalsePositives() {
    fun buildGradientIcon(size: Int, baseR: Int, baseG: Int, baseB: Int): IntArray {
      return IntArray(size * size) { idx ->
        val x = idx % size
        val y = idx / size
        val delta = ((x + y) * 3)
        val r = (baseR - delta).coerceIn(0, 255)
        val g = (baseG - delta / 2).coerceIn(0, 255)
        val b = (baseB + delta / 2).coerceIn(0, 255)
        (0xFF shl 24) or (r shl 16) or (g shl 8) or b
      }
    }

    val green16 = IconDeduplicationEngine.computeVisualSignatureFromArgb(
      argb = buildGradientIcon(16, 40, 200, 90),
      gridW = 16,
      gridH = 16,
      originalWidth = 192,
      originalHeight = 192,
    )
    val green24SameArtwork = IconDeduplicationEngine.computeVisualSignatureFromArgb(
      argb = buildGradientIcon(24, 42, 202, 92),
      gridW = 24,
      gridH = 24,
      originalWidth = 288,
      originalHeight = 288,
    )
    val blue16DifferentApp = IconDeduplicationEngine.computeVisualSignatureFromArgb(
      argb = buildGradientIcon(16, 30, 100, 230),
      gridW = 16,
      gridH = 16,
      originalWidth = 192,
      originalHeight = 192,
    )
    val orange16 = IconDeduplicationEngine.computeVisualSignatureFromArgb(
      argb = buildGradientIcon(16, 230, 110, 30),
      gridW = 16,
      gridH = 16,
      originalWidth = 192,
      originalHeight = 192,
    )

    assertTrue(IconDeduplicationEngine.isVisuallySimilar(green16, green24SameArtwork))
    assertFalse(IconDeduplicationEngine.isVisuallySimilar(green16, blue16DifferentApp))

    val inputs = listOf(
      // Exact SHA-256 pair
      IconDeduplicationEngine.IconDedupInput(
        entryId = "e_exact_1",
        packId = "p1",
        packName = "整合包",
        drawableName = "wechat_hd",
        title = "微信",
        imagePath = "p1/wechat_hd.png",
        sha256 = "sha_wechat_same",
        mappedPackages = listOf("com.tencent.mm"),
        isPreferredPack = true,
        visualSignature = green16,
        widthPx = 288,
        heightPx = 288,
      ),
      IconDeduplicationEngine.IconDedupInput(
        entryId = "e_exact_2",
        packId = "p1",
        packName = "整合包",
        drawableName = "icon_001",
        title = "icon_001",
        imagePath = "p1/icon_001.png",
        sha256 = "sha_wechat_same",
        mappedPackages = emptyList(),
        isPreferredPack = false,
        visualSignature = green16,
        widthPx = 288,
        heightPx = 288,
      ),
      // Visually similar pair (different sha256 & resolution, same artwork)
      IconDeduplicationEngine.IconDedupInput(
        entryId = "e_vis_2",
        packId = "p1",
        packName = "整合包",
        drawableName = "wechat_legacy",
        title = "WeChat",
        imagePath = "p1/wechat_legacy.png",
        sha256 = "sha_wechat_192",
        mappedPackages = emptyList(),
        isPreferredPack = false,
        visualSignature = green24SameArtwork,
        widthPx = 192,
        heightPx = 192,
      ),
      // Same-app multiple distinct icons (blue & orange both mapped to Alipay)
      IconDeduplicationEngine.IconDedupInput(
        entryId = "e_app_1",
        packId = "p1",
        packName = "整合包",
        drawableName = "alipay_blue",
        title = "支付宝",
        imagePath = "p1/alipay_blue.png",
        sha256 = "sha_ali_blue",
        mappedPackages = listOf("com.eg.android.AlipayGphone"),
        isPreferredPack = true,
        visualSignature = blue16DifferentApp,
        widthPx = 288,
        heightPx = 288,
      ),
      IconDeduplicationEngine.IconDedupInput(
        entryId = "e_app_2",
        packId = "p1",
        packName = "整合包",
        drawableName = "alipay_alt",
        title = "支付宝备用",
        imagePath = "p1/alipay_alt.png",
        sha256 = "sha_ali_orange",
        mappedPackages = listOf("com.eg.android.AlipayGphone"),
        isPreferredPack = false,
        visualSignature = orange16,
        widthPx = 192,
        heightPx = 192,
      ),
    )

    // Default image-only deduplication keeps distinct icons for the same app (only removes duplicate images)
    val imageOnlyGroups = IconDeduplicationEngine.findDuplicateGroups(
      inputs = inputs,
      appLabelsByPkg = mapOf(
        "com.tencent.mm" to "微信",
        "com.eg.android.AlipayGphone" to "支付宝",
      ),
    )

    val byReasonDefault = imageOnlyGroups.groupBy { it.reason }
    assertEquals(1, byReasonDefault[DuplicateReason.EXACT_HASH]?.size)
    assertEquals("e_exact_1", byReasonDefault[DuplicateReason.EXACT_HASH]?.first()?.primary?.entryId)
    assertEquals(listOf("e_exact_2"), byReasonDefault[DuplicateReason.EXACT_HASH]?.first()?.duplicates?.map { it.entryId })

    assertEquals(1, byReasonDefault[DuplicateReason.VISUAL_SIMILAR]?.size)
    assertEquals("e_exact_1", byReasonDefault[DuplicateReason.VISUAL_SIMILAR]?.first()?.primary?.entryId)
    assertEquals(listOf("e_vis_2"), byReasonDefault[DuplicateReason.VISUAL_SIMILAR]?.first()?.duplicates?.map { it.entryId })

    assertNull(byReasonDefault[DuplicateReason.SAME_APP_MULTIPLE])

    // Opt-in same-app grouping still available when requested
    val withSameAppGroups = IconDeduplicationEngine.findDuplicateGroups(
      inputs = inputs,
      appLabelsByPkg = mapOf(
        "com.tencent.mm" to "微信",
        "com.eg.android.AlipayGphone" to "支付宝",
      ),
      includeSameAppMultiple = true,
    ).groupBy { it.reason }
    assertEquals(1, withSameAppGroups[DuplicateReason.SAME_APP_MULTIPLE]?.size)
    assertEquals("e_app_1", withSameAppGroups[DuplicateReason.SAME_APP_MULTIPLE]?.first()?.primary?.entryId)
    assertEquals(listOf("e_app_2"), withSameAppGroups[DuplicateReason.SAME_APP_MULTIPLE]?.first()?.duplicates?.map { it.entryId })
  }

  @Test
  fun iconDeduplicationEngine_pHashRoundTripsMetadataAndPreservesStyleVariants() {
    fun buildCheckerIcon(size: Int, fgArgb: Int, bgArgb: Int): IntArray {
      return IntArray(size * size) { idx ->
        val x = idx % size
        val y = idx / size
        val cx = x - size / 2
        val cy = y - size / 2
        if (cx * cx + cy * cy <= (size * size) / 8) fgArgb else bgArgb
      }
    }

    fun buildRingIcon(size: Int, fgArgb: Int, bgArgb: Int): IntArray {
      return IntArray(size * size) { idx ->
        val x = idx % size
        val y = idx / size
        val isCross = kotlin.math.abs(x - y) <= 1 || kotlin.math.abs(x + y - (size - 1)) <= 1
        if (isCross) fgArgb else bgArgb
      }
    }

    val solid32 = IconDeduplicationEngine.computeVisualSignatureFromArgb(
      argb = buildCheckerIcon(32, 0xFF22AA55.toInt(), 0xFFF5F5F5.toInt()),
      gridW = 32,
      gridH = 32,
      originalWidth = 192,
      originalHeight = 192,
    )
    val solid48Rescaled = IconDeduplicationEngine.computeVisualSignatureFromArgb(
      argb = buildCheckerIcon(48, 0xFF23AB56.toInt(), 0xFFF5F5F5.toInt()),
      gridW = 48,
      gridH = 48,
      originalWidth = 288,
      originalHeight = 288,
    )
    val lineStyle32 = IconDeduplicationEngine.computeVisualSignatureFromArgb(
      argb = buildRingIcon(32, 0xFF22AA55.toInt(), 0xFFF5F5F5.toInt()),
      gridW = 32,
      gridH = 32,
      originalWidth = 192,
      originalHeight = 192,
    )

    // 1. Compact metadata round-trip
    val compact = solid32.toCompactMetadata()
    val parsed = IconDeduplicationEngine.VisualSignature.fromCompactMetadata(compact)
    assertEquals(solid32, parsed)
    assertEquals(16, solid32.pHashHex.length)

    // 2. Rescaled same-artwork triggers pHash similarity (distance <= 6) while distinct style stays separate
    assertTrue(IconDeduplicationEngine.pHashDistance(solid32, solid48Rescaled) <= 6)
    assertTrue(IconDeduplicationEngine.isVisuallySimilar(solid32, solid48Rescaled))
    assertFalse(IconDeduplicationEngine.isVisuallySimilar(solid32, lineStyle32))

    // 3. Metadata (styleTag, sourcePackName, pHashHex) propagates cleanly while keeping distinct app styles
    val groups = IconDeduplicationEngine.findDuplicateGroups(
      inputs = listOf(
        IconDeduplicationEngine.IconDedupInput(
          entryId = "merged_skeuo_hd",
          packId = "merged",
          packName = "整合包",
          drawableName = "wechat_skeuo",
          title = "微信",
          imagePath = "merged/wechat_skeuo.png",
          sha256 = "sha_1",
          mappedPackages = listOf("com.tencent.mm"),
          isPreferredPack = true,
          visualSignature = solid48Rescaled,
          widthPx = 288,
          heightPx = 288,
          styleTag = "拟物/立体",
          sourcePackName = "拟物精选包",
        ),
        IconDeduplicationEngine.IconDedupInput(
          entryId = "merged_skeuo_sd",
          packId = "merged",
          packName = "整合包",
          drawableName = "wechat_dup",
          title = "WeChat",
          imagePath = "merged/wechat_dup.png",
          sha256 = "sha_2",
          mappedPackages = listOf("com.tencent.mm"),
          isPreferredPack = false,
          visualSignature = solid32,
          widthPx = 192,
          heightPx = 192,
          styleTag = "扁平/简约",
          sourcePackName = "扁平精选包",
        ),
        IconDeduplicationEngine.IconDedupInput(
          entryId = "merged_line",
          packId = "merged",
          packName = "整合包",
          drawableName = "wechat_line",
          title = "微信线性",
          imagePath = "merged/wechat_line.png",
          sha256 = "sha_3",
          mappedPackages = listOf("com.tencent.mm"),
          isPreferredPack = false,
          visualSignature = lineStyle32,
          widthPx = 192,
          heightPx = 192,
          styleTag = "线性/极简",
          sourcePackName = "线性图标包",
        ),
      ),
      appLabelsByPkg = mapOf("com.tencent.mm" to "微信"),
    )

    assertEquals(1, groups.size)
    val dupGroup = groups.first()
    assertEquals(DuplicateReason.VISUAL_SIMILAR, dupGroup.reason)
    assertEquals("merged_skeuo_hd", dupGroup.primary.entryId)
    assertEquals("拟物/立体", dupGroup.primary.styleTag)
    assertEquals("拟物精选包", dupGroup.primary.sourcePackName)
    assertEquals(solid48Rescaled.pHashHex, dupGroup.primary.pHashHex)
    assertEquals(listOf("merged_skeuo_sd"), dupGroup.duplicates.map { it.entryId })
    assertEquals("扁平/简约", dupGroup.duplicates.first().styleTag)
    assertEquals("扁平精选包", dupGroup.duplicates.first().sourcePackName)
  }

  @Test
  fun apkPackagerEngine_streamingFileBuildProducesValidV1AndV2SignedApk() {
    val tempRoot = Files.createTempDirectory("crafticon_apk_stream_test").toFile()
    try {
      val pngStub = byteArrayOf(
        0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
        0x00, 0x00, 0x00, 0x0D, 'I'.code.toByte(), 'H'.code.toByte(), 'D'.code.toByte(), 'R'.code.toByte(),
      )
      val stagedFile1 = File(tempRoot, "wechat.png").apply { writeBytes(pngStub + byteArrayOf(1, 2, 3)) }
      val stagedFile2 = File(tempRoot, "alipay.png").apply { writeBytes(pngStub + byteArrayOf(4, 5, 6)) }
      val outputApk = File(tempRoot, "out.apk")

      val identity = com.example.domain.engine.apk.ApkPackagerEngine.generateSelfSignedIdentity()
      com.example.domain.engine.apk.ApkPackagerEngine.packageSignedApkToFile(
        outputFile = outputApk,
        packageName = "com.crafticon.streamtest",
        appName = "Stream Test Pack",
        versionCode = 2,
        versionName = "1.0.2",
        appIconPng = pngStub,
        entries = listOf(
          com.example.domain.engine.apk.ApkPackagerEngine.StreamingIconEntryInput(
            componentInfo = "ComponentInfo{com.tencent.mm/.Launcher}",
            drawableName = "wechat",
            pngFile = stagedFile1,
          ),
          com.example.domain.engine.apk.ApkPackagerEngine.StreamingIconEntryInput(
            componentInfo = "ComponentInfo{com.eg.android.AlipayGphone/.Main}",
            drawableName = "alipay",
            pngFile = stagedFile2,
          ),
        ),
        identity = identity,
      )

      assertTrue(outputApk.exists() && outputApk.length() > 1000L)
      val rawBytes = outputApk.readBytes()
      val magic = "APK Sig Block 42".toByteArray(StandardCharsets.US_ASCII)
      val hasV2Magic = (0..(rawBytes.size - magic.size)).any { offset ->
        magic.indices.all { j -> rawBytes[offset + j] == magic[j] }
      }
      assertTrue("Expected APK Signature Scheme v2 magic block", hasV2Magic)

      val entryNames = mutableSetOf<String>()
      java.util.zip.ZipInputStream(outputApk.inputStream().buffered()).use { zis ->
        while (true) {
          val e = zis.nextEntry ?: break
          entryNames += e.name
          zis.closeEntry()
        }
      }
      assertTrue("AndroidManifest.xml" in entryNames)
      assertTrue("resources.arsc" in entryNames)
      assertTrue("res/xml/appfilter.xml" in entryNames)
      assertTrue("assets/appfilter.xml" in entryNames)
      assertTrue("res/drawable-nodpi/ic_pack_launcher.png" in entryNames)
      assertTrue("res/drawable-nodpi/wechat.png" in entryNames)
      assertTrue("res/drawable-nodpi/alipay.png" in entryNames)
      assertTrue("META-INF/MANIFEST.MF" in entryNames)
      assertTrue("META-INF/CERT.SF" in entryNames)
      assertTrue("META-INF/CERT.RSA" in entryNames)
    } finally {
      tempRoot.deleteRecursively()
    }
  }
}
