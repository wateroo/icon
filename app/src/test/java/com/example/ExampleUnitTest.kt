package com.example

import com.example.data.source.ExternalPackImporter
import com.example.domain.engine.apk.BinaryXmlDecoder
import com.example.domain.engine.apk.BinaryXmlEncoder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets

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
}
