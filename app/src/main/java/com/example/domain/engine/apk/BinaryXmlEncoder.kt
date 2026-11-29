package com.example.domain.engine.apk

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets

/**
 * Pure-Kotlin Android Binary XML (AXML) encoder for AndroidManifest.xml and XML resource files.
 * Produces standard little-endian ResXMLTree chunks compatible with Android 8-14+ PackageParser.
 */
object BinaryXmlEncoder {

  private const val RES_STRING_POOL_TYPE: Short = 0x0001
  private const val RES_XML_TYPE: Short = 0x0003
  private const val RES_XML_START_NAMESPACE_TYPE: Short = 0x0100
  private const val RES_XML_END_NAMESPACE_TYPE: Short = 0x0101
  private const val RES_XML_START_ELEMENT_TYPE: Short = 0x0102
  private const val RES_XML_END_ELEMENT_TYPE: Short = 0x0103
  private const val RES_XML_RESOURCE_MAP_TYPE: Short = 0x0180

  private const val TYPE_REFERENCE: Byte = 0x01
  private const val TYPE_STRING: Byte = 0x03
  private const val TYPE_INT_DEC: Byte = 0x10
  private const val TYPE_INT_BOOLEAN: Byte = 0x12

  private const val ANDROID_NS = "http://schemas.android.com/apk/res/android"

  // Standard framework attribute resource IDs (sorted/paired with string pool indices)
  private val ANDROID_ATTR_IDS = mapOf(
    "label" to 0x01010001,
    "icon" to 0x01010002,
    "name" to 0x01010003,
    "hasCode" to 0x0101000c,
    "exported" to 0x01010010,
    "minSdkVersion" to 0x0101020c,
    "versionCode" to 0x0101021b,
    "versionName" to 0x0101021c,
    "targetSdkVersion" to 0x01010270,
    "roundIcon" to 0x0101052c,
  )

  sealed class AttrValue {
    data class Str(val value: String) : AttrValue()
    data class IntDec(val value: Int) : AttrValue()
    data class Bool(val value: Boolean) : AttrValue()
    data class Ref(val resId: Int) : AttrValue()
  }

  data class XmlAttr(
    val namespace: String?,
    val name: String,
    val value: AttrValue,
  )

  data class XmlNode(
    val tag: String,
    val attrs: List<XmlAttr> = emptyList(),
    val children: List<XmlNode> = emptyList(),
  )

  fun encodeManifest(
    packageName: String,
    appLabelResId: Int,
    appIconResId: Int,
    versionCode: Int,
    versionName: String,
    minSdk: Int = 26,
    targetSdk: Int = 34,
  ): ByteArray {
    val root = XmlNode(
      tag = "manifest",
      attrs = listOf(
        XmlAttr(null, "package", AttrValue.Str(packageName)),
        XmlAttr(ANDROID_NS, "versionCode", AttrValue.IntDec(versionCode)),
        XmlAttr(ANDROID_NS, "versionName", AttrValue.Str(versionName)),
      ),
      children = listOf(
        XmlNode(
          tag = "uses-sdk",
          attrs = listOf(
            XmlAttr(ANDROID_NS, "minSdkVersion", AttrValue.IntDec(minSdk)),
            XmlAttr(ANDROID_NS, "targetSdkVersion", AttrValue.IntDec(targetSdk)),
          ),
        ),
        XmlNode(
          tag = "application",
          attrs = listOf(
            XmlAttr(ANDROID_NS, "label", AttrValue.Ref(appLabelResId)),
            XmlAttr(ANDROID_NS, "icon", AttrValue.Ref(appIconResId)),
            XmlAttr(ANDROID_NS, "roundIcon", AttrValue.Ref(appIconResId)),
            XmlAttr(ANDROID_NS, "hasCode", AttrValue.Bool(false)),
          ),
          children = listOf(
            XmlNode(
              tag = "activity",
              attrs = listOf(
                XmlAttr(ANDROID_NS, "name", AttrValue.Str("com.crafticon.pack.ThemeActivity")),
                XmlAttr(ANDROID_NS, "label", AttrValue.Ref(appLabelResId)),
                XmlAttr(ANDROID_NS, "exported", AttrValue.Bool(true)),
              ),
              children = listOf(
                intentFilter("org.adw.launcher.THEMES"),
                intentFilter("com.novalauncher.THEME"),
                intentFilter("com.anddoes.launcher.THEME"),
                intentFilter("com.teslacoilsw.launcher.THEME"),
                intentFilter("ginlemon.smartlauncher.THEMES"),
              ),
            ),
          ),
        ),
      ),
    )
    return encode(root, useAndroidNamespace = true)
  }

  private fun intentFilter(actionName: String): XmlNode = XmlNode(
    tag = "intent-filter",
    children = listOf(
      XmlNode("action", attrs = listOf(XmlAttr(ANDROID_NS, "name", AttrValue.Str(actionName)))),
      XmlNode("category", attrs = listOf(XmlAttr(ANDROID_NS, "name", AttrValue.Str("android.intent.category.DEFAULT")))),
    ),
  )

  fun encodeAppFilter(entries: List<Pair<String, String>>): ByteArray {
    val root = XmlNode(
      tag = "resources",
      children = entries.map { (componentInfo, drawableName) ->
        XmlNode(
          tag = "item",
          attrs = listOf(
            XmlAttr(null, "component", AttrValue.Str(componentInfo)),
            XmlAttr(null, "drawable", AttrValue.Str(drawableName)),
          ),
        )
      },
    )
    return encode(root, useAndroidNamespace = false)
  }

  fun encodeDrawableXml(drawableNames: List<String>): ByteArray {
    val root = XmlNode(
      tag = "resources",
      children = listOf(
        XmlNode("version", attrs = listOf(XmlAttr(null, "version", AttrValue.Str("1")))),
        XmlNode("category", attrs = listOf(XmlAttr(null, "title", AttrValue.Str("CraftIcon")))),
      ) + drawableNames.map { name ->
        XmlNode("item", attrs = listOf(XmlAttr(null, "drawable", AttrValue.Str(name))))
      },
    )
    return encode(root, useAndroidNamespace = false)
  }

  fun encode(root: XmlNode, useAndroidNamespace: Boolean): ByteArray {
    // 1. Collect android attr names first (must match resource map order!)
    val androidAttrNames = linkedSetOf<String>()
    val otherStrings = linkedSetOf<String>()

    if (useAndroidNamespace) {
      otherStrings += "android"
      otherStrings += ANDROID_NS
    }

    fun collectStrings(node: XmlNode) {
      otherStrings += node.tag
      for (attr in node.attrs) {
        if (attr.namespace == ANDROID_NS && ANDROID_ATTR_IDS.containsKey(attr.name)) {
          androidAttrNames += attr.name
        } else {
          attr.namespace?.let { otherStrings += it }
          otherStrings += attr.name
        }
        if (attr.value is AttrValue.Str) {
          otherStrings += attr.value.value
        }
      }
      node.children.forEach(::collectStrings)
    }
    collectStrings(root)

    val allStrings = mutableListOf<String>()
    allStrings += androidAttrNames
    for (s in otherStrings) {
      if (!androidAttrNames.contains(s)) {
        allStrings += s
      }
    }
    val stringIndex = allStrings.withIndex().associate { it.value to it.index }

    val stringPoolChunk = buildUtf16StringPool(allStrings)
    val resourceMapChunk = if (androidAttrNames.isNotEmpty()) {
      buildResourceMap(androidAttrNames.map { ANDROID_ATTR_IDS.getValue(it) })
    } else {
      ByteArray(0)
    }

    val bodyStream = ByteArrayOutputStream()
    if (useAndroidNamespace) {
      val prefixIdx = stringIndex.getValue("android")
      val uriIdx = stringIndex.getValue(ANDROID_NS)
      bodyStream.write(buildNamespaceChunk(RES_XML_START_NAMESPACE_TYPE, prefixIdx, uriIdx))
    }

    fun writeNode(node: XmlNode) {
      val tagIdx = stringIndex.getValue(node.tag)
      bodyStream.write(buildStartElementChunk(tagIdx, node.attrs, stringIndex))
      node.children.forEach(::writeNode)
      bodyStream.write(buildEndElementChunk(tagIdx))
    }
    writeNode(root)

    if (useAndroidNamespace) {
      val prefixIdx = stringIndex.getValue("android")
      val uriIdx = stringIndex.getValue(ANDROID_NS)
      bodyStream.write(buildNamespaceChunk(RES_XML_END_NAMESPACE_TYPE, prefixIdx, uriIdx))
    }

    val bodyBytes = bodyStream.toByteArray()
    val totalSize = 8 + stringPoolChunk.size + resourceMapChunk.size + bodyBytes.size
    return ByteBuffer.allocate(totalSize).order(ByteOrder.LITTLE_ENDIAN).apply {
      putShort(RES_XML_TYPE)
      putShort(8)
      putInt(totalSize)
      put(stringPoolChunk)
      put(resourceMapChunk)
      put(bodyBytes)
    }.array()
  }

  private fun buildResourceMap(ids: List<Int>): ByteArray {
    val size = 8 + ids.size * 4
    return ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN).apply {
      putShort(RES_XML_RESOURCE_MAP_TYPE)
      putShort(8)
      putInt(size)
      ids.forEach { putInt(it) }
    }.array()
  }

  private fun buildNamespaceChunk(type: Short, prefixIdx: Int, uriIdx: Int): ByteArray {
    return ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN).apply {
      putShort(type)
      putShort(16)
      putInt(24)
      putInt(1)
      putInt(-1)
      putInt(prefixIdx)
      putInt(uriIdx)
    }.array()
  }

  private fun buildStartElementChunk(
    nameIdx: Int,
    attrs: List<XmlAttr>,
    stringIndex: Map<String, Int>,
  ): ByteArray {
    val size = 36 + attrs.size * 20
    return ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN).apply {
      putShort(RES_XML_START_ELEMENT_TYPE)
      putShort(16)
      putInt(size)
      putInt(1) // lineNumber
      putInt(-1) // comment
      putInt(-1) // ns
      putInt(nameIdx)
      putShort(20) // attributeStart
      putShort(20) // attributeSize
      putShort(attrs.size.toShort())
      putShort(0) // idIndex
      putShort(0) // classIndex
      putShort(0) // styleIndex
      for (attr in attrs) {
        val nsIdx = attr.namespace?.let { stringIndex[it] } ?: -1
        val attrNameIdx = stringIndex.getValue(attr.name)
        putInt(nsIdx)
        putInt(attrNameIdx)
        when (val v = attr.value) {
          is AttrValue.Str -> {
            val valIdx = stringIndex.getValue(v.value)
            putInt(valIdx)
            putShort(8)
            put(0)
            put(TYPE_STRING)
            putInt(valIdx)
          }
          is AttrValue.IntDec -> {
            putInt(-1)
            putShort(8)
            put(0)
            put(TYPE_INT_DEC)
            putInt(v.value)
          }
          is AttrValue.Bool -> {
            putInt(-1)
            putShort(8)
            put(0)
            put(TYPE_INT_BOOLEAN)
            putInt(if (v.value) -1 else 0)
          }
          is AttrValue.Ref -> {
            putInt(-1)
            putShort(8)
            put(0)
            put(TYPE_REFERENCE)
            putInt(v.resId)
          }
        }
      }
    }.array()
  }

  private fun buildEndElementChunk(nameIdx: Int): ByteArray {
    return ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN).apply {
      putShort(RES_XML_END_ELEMENT_TYPE)
      putShort(16)
      putInt(24)
      putInt(1)
      putInt(-1)
      putInt(-1)
      putInt(nameIdx)
    }.array()
  }

  internal fun buildUtf16StringPool(strings: List<String>): ByteArray {
    val offsets = IntArray(strings.size)
    val dataOut = ByteArrayOutputStream()
    for (i in strings.indices) {
      offsets[i] = dataOut.size()
      val s = strings[i]
      val len = s.length
      if (len >= 0x8000) {
        val high = ((len shr 16) or 0x8000)
        val low = len and 0xFFFF
        dataOut.write(high and 0xFF)
        dataOut.write((high shr 8) and 0xFF)
        dataOut.write(low and 0xFF)
        dataOut.write((low shr 8) and 0xFF)
      } else {
        dataOut.write(len and 0xFF)
        dataOut.write((len shr 8) and 0xFF)
      }
      val utf16 = s.toByteArray(StandardCharsets.UTF_16LE)
      dataOut.write(utf16)
      dataOut.write(0)
      dataOut.write(0)
    }
    while (dataOut.size() % 4 != 0) {
      dataOut.write(0)
    }
    val strBytes = dataOut.toByteArray()
    val headerSize = 28
    val stringsStart = headerSize + strings.size * 4
    val totalSize = stringsStart + strBytes.size
    return ByteBuffer.allocate(totalSize).order(ByteOrder.LITTLE_ENDIAN).apply {
      putShort(RES_STRING_POOL_TYPE)
      putShort(headerSize.toShort())
      putInt(totalSize)
      putInt(strings.size)
      putInt(0) // styleCount
      putInt(0) // flags = UTF-16
      putInt(stringsStart)
      putInt(0) // stylesStart
      offsets.forEach { putInt(it) }
      put(strBytes)
    }.array()
  }
}
