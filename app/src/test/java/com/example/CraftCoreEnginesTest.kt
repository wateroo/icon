package com.example

import com.example.domain.engine.CraftRenderEngine
import com.example.domain.engine.PinyinSearchUtil
import com.example.domain.engine.VectorParser
import com.example.domain.engine.apk.ApkPackagerEngine
import com.example.domain.model.BuiltInCraftPresets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets
import java.util.zip.ZipInputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CraftCoreEnginesTest {

  @Test
  fun `vector parser parses standard SVG and Android VectorDrawable XML`() {
    val svg = """
      <svg viewBox="0 0 48 48">
        <rect x="4" y="4" width="40" height="40" rx="8" fill="#B8382C" />
        <circle cx="24" cy="24" r="10" fill="#FFFFFF" />
      </svg>
    """.trimIndent()
    val parsedSvg = VectorParser.parse(svg).getOrThrow()
    assertEquals(48f, parsedSvg.viewportWidth)
    assertEquals(2, parsedSvg.paths.size)

    val androidVec = """
      <vector xmlns:android="http://schemas.android.com/apk/res/android"
          android:viewportWidth="24"
          android:viewportHeight="24">
          <path android:fillColor="#222224" android:pathData="M12,2 L22,12 L12,22 L2,12 Z" />
      </vector>
    """.trimIndent()
    val parsedVec = VectorParser.parse(androidVec).getOrThrow()
    assertEquals(24f, parsedVec.viewportWidth)
    assertEquals(1, parsedVec.paths.size)
  }

  @Test
  fun `craft render engine renders valid bitmaps with and without baked shadow`() {
    val svg = """<svg viewBox="0 0 24 24"><path d="M4,4 H20 V20 H4 Z" fill="#B8382C"/></svg>"""
    val vec = VectorParser.parse(svg).getOrThrow()
    val preset = BuiltInCraftPresets.all.first()

    val withShadow = CraftRenderEngine.renderIcon(
      sizePx = 192,
      recipe = preset,
      foregroundVector = vec,
      bakeOuterShadow = true,
    )
    val withoutShadow = CraftRenderEngine.renderIcon(
      sizePx = 192,
      recipe = preset,
      foregroundVector = vec,
      bakeOuterShadow = false,
    )
    assertEquals(192, withShadow.width)
    assertEquals(192, withoutShadow.height)
    assertNotNull(withShadow)
  }

  @Test
  fun `apk packager produces Android 14 valid 4-byte aligned stored resources arsc and v2 signature block`() {
    val identity = ApkPackagerEngine.generateSelfSignedIdentity()
    val fakePng = byteArrayOf(
      0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
      0x00, 0x00, 0x00, 0x0D, 0x49, 0x48, 0x44, 0x52,
    )
    val apk = ApkPackagerEngine.packageSignedApk(
      packageName = "com.crafticon.pack.test",
      appName = "测试图标包",
      versionCode = 2,
      versionName = "1.2",
      appIconPng = fakePng,
      entries = listOf(
        ApkPackagerEngine.IconEntryInput(
          componentInfo = "ComponentInfo{com.demo.app/com.demo.app.MainActivity}",
          drawableName = "ic_app_0000",
          pngBytes = fakePng,
        ),
      ),
      identity = identity,
    )

    // 1. Verify ZIP entries are readable
    val entryNames = mutableListOf<String>()
    ZipInputStream(ByteArrayInputStream(apk)).use { zis ->
      var ze = zis.nextEntry
      while (ze != null) {
        entryNames += ze.name
        zis.readBytes()
        ze = zis.nextEntry
      }
    }
    assertTrue(entryNames.contains("AndroidManifest.xml"))
    assertTrue(entryNames.contains("resources.arsc"))
    assertTrue(entryNames.contains("res/xml/appfilter.xml"))
    assertTrue(entryNames.contains("res/xml/drawable.xml"))
    assertTrue(entryNames.contains("res/drawable-nodpi/ic_app_0000.png"))
    assertTrue(entryNames.contains("META-INF/MANIFEST.MF"))
    assertTrue(entryNames.contains("META-INF/CERT.SF"))
    assertTrue(entryNames.contains("META-INF/CERT.RSA"))

    // 2. Verify resources.arsc is STORED (method=0) and 4-byte aligned
    val buf = ByteBuffer.wrap(apk).order(ByteOrder.LITTLE_ENDIAN)
    var pos = 0
    var foundArscAligned = false
    while (pos + 30 <= apk.size) {
      val sig = buf.getInt(pos)
      if (sig != 0x04034b50) break
      val method = buf.getShort(pos + 8).toInt() and 0xFFFF
      val compSize = buf.getInt(pos + 18)
      val nameLen = buf.getShort(pos + 26).toInt() and 0xFFFF
      val extraLen = buf.getShort(pos + 28).toInt() and 0xFFFF
      val name = String(apk, pos + 30, nameLen, StandardCharsets.UTF_8)
      val dataOffset = pos + 30 + nameLen + extraLen
      if (name == "resources.arsc") {
        assertEquals("resources.arsc must be STORED (0)", 0, method)
        assertEquals("resources.arsc data must be 4-byte aligned", 0, dataOffset % 4)
        foundArscAligned = true
      }
      pos = dataOffset + compSize
    }
    assertTrue("resources.arsc local header check", foundArscAligned)

    // 3. Verify APK Sig Block 42 magic right before Central Directory
    val eocdPos = apk.size - 22
    assertEquals(0x06054b50, buf.getInt(eocdPos))
    val cdOffset = buf.getInt(eocdPos + 16)
    val magic = String(apk, cdOffset - 16, 16, StandardCharsets.US_ASCII)
    assertEquals("APK Sig Block 42", magic)
  }

  @Test
  fun `pinyin search matches Chinese initials and package names`() {
    val key = PinyinSearchUtil.buildSearchKey("微信", "com.tencent.mm")
    assertTrue(PinyinSearchUtil.matches(key, "wx"))
    assertTrue(PinyinSearchUtil.matches(key, "tencent"))
    assertTrue(PinyinSearchUtil.matches(key, "微信"))
  }
}
