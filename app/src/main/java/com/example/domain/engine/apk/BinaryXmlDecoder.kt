package com.example.domain.engine.apk

import java.io.ByteArrayInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Pure-Kotlin Android Binary XML (AXML) and plain-text XML decoder.
 * Decodes compiled res/xml/appfilter.xml, res/xml/drawable.xml, and AndroidManifest.xml
 * from external icon pack APKs without relying on external libraries or android.util.Xml mocks.
 */
object BinaryXmlDecoder {

  private const val RES_STRING_POOL_TYPE = 0x0001
  private const val RES_XML_TYPE = 0x0003
  private const val RES_XML_START_ELEMENT_TYPE = 0x0102
  private const val RES_XML_RESOURCE_MAP_TYPE = 0x0180
  private const val UTF8_FLAG = 0x0100

  private const val TYPE_REFERENCE = 0x01
  private const val TYPE_STRING = 0x03
  private const val TYPE_INT_DEC = 0x10
  private const val TYPE_INT_HEX = 0x11
  private const val TYPE_INT_BOOLEAN = 0x12

  private val KNOWN_ANDROID_ATTR_IDS = mapOf(
    0x01010001 to "label",
    0x01010002 to "icon",
    0x01010003 to "name",
  )

  data class DecodedElement(
    val tag: String,
    val attributes: Map<String, String>,
  )

  fun isBinaryXml(bytes: ByteArray): Boolean {
    if (bytes.size < 8) return false
    val type = (bytes[0].toInt() and 0xFF) or ((bytes[1].toInt() and 0xFF) shl 8)
    return type == RES_XML_TYPE
  }

  fun decodeElements(bytes: ByteArray): List<DecodedElement> {
    if (bytes.isEmpty()) return emptyList()
    return if (isBinaryXml(bytes)) {
      decodeBinaryElements(bytes)
    } else {
      decodePlainXmlElements(bytes)
    }
  }

  fun parseAppFilter(bytes: ByteArray): List<Pair<String, String>> {
    val elements = decodeElements(bytes)
    val result = mutableListOf<Pair<String, String>>()
    for (el in elements) {
      if (el.tag.equals("item", ignoreCase = true)) {
        val component = el.attributes["component"].orEmpty().trim()
        val drawable = el.attributes["drawable"].orEmpty().trim()
        if (component.isNotEmpty() && drawable.isNotEmpty()) {
          result += component to drawable
        }
      }
    }
    return result
  }

  fun parseDrawableNames(bytes: ByteArray): List<String> {
    val elements = decodeElements(bytes)
    val names = linkedSetOf<String>()
    for (el in elements) {
      if (el.tag.equals("item", ignoreCase = true)) {
        val drawable = el.attributes["drawable"]?.trim()
        if (!drawable.isNullOrEmpty()) {
          names += drawable
        }
      }
    }
    return names.toList()
  }

  fun parseManifestInfo(bytes: ByteArray): Pair<String?, String?> {
    val elements = decodeElements(bytes)
    var packageName: String? = null
    var appLabel: String? = null
    for (el in elements) {
      if (el.tag == "manifest" && packageName == null) {
        packageName = el.attributes["package"]?.takeIf { it.isNotBlank() }
      } else if (el.tag == "application" && appLabel == null) {
        val rawLabel = el.attributes["label"]
        if (!rawLabel.isNullOrBlank() && !rawLabel.startsWith("@")) {
          appLabel = rawLabel
        }
      }
    }
    return packageName to appLabel
  }

  private fun decodeBinaryElements(bytes: ByteArray): List<DecodedElement> {
    val result = mutableListOf<DecodedElement>()
    runCatching {
      val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
      val fileType = buf.getShort(0).toInt() and 0xFFFF
      if (fileType != RES_XML_TYPE) return emptyList()
      val headerSize = buf.getShort(2).toInt() and 0xFFFF
      val totalSize = buf.getInt(4).coerceAtMost(bytes.size)

      var offset = headerSize
      var strings: List<String> = emptyList()
      var resourceIds: IntArray = IntArray(0)

      while (offset + 8 <= totalSize) {
        val chunkType = buf.getShort(offset).toInt() and 0xFFFF
        val chunkHeaderSize = buf.getShort(offset + 2).toInt() and 0xFFFF
        val chunkSize = buf.getInt(offset + 4)
        if (chunkSize < 8 || offset + chunkSize > bytes.size) break

        when (chunkType) {
          RES_STRING_POOL_TYPE -> {
            strings = parseStringPool(bytes, offset, chunkSize)
          }
          RES_XML_RESOURCE_MAP_TYPE -> {
            val count = (chunkSize - chunkHeaderSize) / 4
            if (count > 0) {
              resourceIds = IntArray(count) { idx ->
                buf.getInt(offset + chunkHeaderSize + idx * 4)
              }
            }
          }
          RES_XML_START_ELEMENT_TYPE -> {
            if (offset + 36 <= offset + chunkSize) {
              val nameIdx = buf.getInt(offset + 20)
              val tagName = strings.getOrNull(nameIdx).orEmpty()
              val attrStart = buf.getShort(offset + 24).toInt() and 0xFFFF
              val attrSize = (buf.getShort(offset + 26).toInt() and 0xFFFF).coerceAtLeast(20)
              val attrCount = buf.getShort(offset + 28).toInt() and 0xFFFF

              val attrs = LinkedHashMap<String, String>(attrCount)
              val attrsBase = offset + 16 + attrStart
              for (i in 0 until attrCount) {
                val attrOff = attrsBase + i * attrSize
                if (attrOff + 20 > offset + chunkSize) break
                val attrNameIdx = buf.getInt(attrOff + 4)
                val rawValueIdx = buf.getInt(attrOff + 8)
                val dataType = bytes[attrOff + 15].toInt() and 0xFF
                val data = buf.getInt(attrOff + 16)

                var attrName = strings.getOrNull(attrNameIdx).orEmpty()
                if (attrName.isEmpty() && attrNameIdx in resourceIds.indices) {
                  attrName = KNOWN_ANDROID_ATTR_IDS[resourceIds[attrNameIdx]].orEmpty()
                }
                if (attrName.isEmpty()) continue

                val attrVal = when {
                  rawValueIdx >= 0 -> strings.getOrNull(rawValueIdx)
                  dataType == TYPE_STRING -> strings.getOrNull(data)
                  dataType == TYPE_REFERENCE -> "@${Integer.toHexString(data)}"
                  dataType == TYPE_INT_DEC -> data.toString()
                  dataType == TYPE_INT_HEX -> "0x${Integer.toHexString(data)}"
                  dataType == TYPE_INT_BOOLEAN -> (data != 0).toString()
                  else -> null
                }
                if (attrVal != null) {
                  attrs[attrName] = attrVal
                }
              }

              if (tagName.isNotEmpty()) {
                result += DecodedElement(tag = tagName, attributes = attrs)
              }
            }
          }
        }
        offset += chunkSize
      }
    }
    return result
  }

  private fun parseStringPool(bytes: ByteArray, chunkStart: Int, chunkSize: Int): List<String> {
    if (chunkSize < 28) return emptyList()
    val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
    val stringCount = buf.getInt(chunkStart + 8).coerceAtLeast(0)
    val flags = buf.getInt(chunkStart + 16)
    val stringsStart = buf.getInt(chunkStart + 20)
    val isUtf8 = (flags and UTF8_FLAG) != 0

    val offsetsStart = chunkStart + 28
    val dataStart = chunkStart + stringsStart
    val chunkEnd = chunkStart + chunkSize
    if (offsetsStart + stringCount * 4 > chunkEnd || dataStart > chunkEnd) return emptyList()

    val result = ArrayList<String>(stringCount)
    for (i in 0 until stringCount) {
      val strRelOffset = buf.getInt(offsetsStart + i * 4)
      var pos = dataStart + strRelOffset
      if (pos < dataStart || pos >= chunkEnd) {
        result += ""
        continue
      }
      if (isUtf8) {
        // Skip UTF-16 char length (1 or 2 bytes)
        val c0 = bytes[pos++].toInt() and 0xFF
        if ((c0 and 0x80) != 0 && pos < chunkEnd) pos++
        if (pos >= chunkEnd) {
          result += ""
          continue
        }
        // Read UTF-8 byte length (1 or 2 bytes)
        val b0 = bytes[pos++].toInt() and 0xFF
        val byteLen = if ((b0 and 0x80) != 0 && pos < chunkEnd) {
          val b1 = bytes[pos++].toInt() and 0xFF
          ((b0 and 0x7F) shl 8) or b1
        } else {
          b0
        }
        val safeLen = byteLen.coerceIn(0, (chunkEnd - pos).coerceAtLeast(0))
        result += String(bytes, pos, safeLen, StandardCharsets.UTF_8)
      } else {
        if (pos + 2 > chunkEnd) {
          result += ""
          continue
        }
        val len0 = buf.getShort(pos).toInt() and 0xFFFF
        pos += 2
        val charLen = if ((len0 and 0x8000) != 0 && pos + 2 <= chunkEnd) {
          val len1 = buf.getShort(pos).toInt() and 0xFFFF
          pos += 2
          ((len0 and 0x7FFF) shl 16) or len1
        } else {
          len0
        }
        val byteLen = (charLen * 2).coerceIn(0, (chunkEnd - pos).coerceAtLeast(0))
        result += String(bytes, pos, byteLen, StandardCharsets.UTF_16LE)
      }
    }
    return result
  }

  private fun decodePlainXmlElements(bytes: ByteArray): List<DecodedElement> {
    val result = mutableListOf<DecodedElement>()
    runCatching {
      val factory = DocumentBuilderFactory.newInstance().apply {
        isNamespaceAware = false
        runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
        runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
        runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
      }
      val doc = factory.newDocumentBuilder().parse(ByteArrayInputStream(bytes))
      val allNodes = doc.getElementsByTagName("*")
      for (i in 0 until allNodes.length) {
        val node = allNodes.item(i)
        val attrsMap = LinkedHashMap<String, String>()
        val namedMap = node.attributes
        if (namedMap != null) {
          for (a in 0 until namedMap.length) {
            val attr = namedMap.item(a)
            val rawName = attr.nodeName
            val shortName = rawName.substringAfter(':')
            attrsMap[shortName] = attr.nodeValue.orEmpty()
            if (rawName != shortName) {
              attrsMap[rawName] = attr.nodeValue.orEmpty()
            }
          }
        }
        result += DecodedElement(tag = node.nodeName.substringAfter(':'), attributes = attrsMap)
      }
    }
    return result
  }
}
