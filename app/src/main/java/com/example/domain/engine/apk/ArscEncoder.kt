package com.example.domain.engine.apk

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets

/**
 * Pure-Kotlin Android Resource Table (resources.arsc) compiler.
 * Generates string, drawable, and xml resource entries so launcher Resources.getIdentifier()
 * and Resources.getXml() resolve dynamically packed icon drawables natively.
 */
object ArscEncoder {

  private const val RES_TABLE_TYPE: Short = 0x0002
  private const val RES_TABLE_PACKAGE_TYPE: Short = 0x0200
  private const val RES_TABLE_TYPE_TYPE: Short = 0x0201
  private const val RES_TABLE_TYPE_SPEC_TYPE: Short = 0x0202
  private const val TYPE_STRING: Byte = 0x03

  data class CompiledResources(
    val arscBytes: ByteArray,
    val appNameResId: Int,
    val appIconResId: Int,
    val appFilterResId: Int,
    val drawableXmlResId: Int,
  )

  fun encode(
    packageName: String,
    appLabel: String,
    drawablePaths: List<Pair<String, String>>, // (resName, "res/drawable-nodpi/xxx.png")
  ): CompiledResources {
    // Global string pool: [appLabel, drawable paths..., "res/xml/appfilter.xml", "res/xml/drawable.xml"]
    val globalStrings = mutableListOf<String>()
    globalStrings += appLabel // index 0
    val drawableGlobalIndices = drawablePaths.map { (_, path) ->
      globalStrings.add(path)
      globalStrings.lastIndex
    }
    globalStrings += "res/xml/appfilter.xml"
    val appFilterGlobalIdx = globalStrings.lastIndex
    globalStrings += "res/xml/drawable.xml"
    val drawableXmlGlobalIdx = globalStrings.lastIndex

    // Type names: 1=string, 2=drawable, 3=xml
    val typeStrings = listOf("string", "drawable", "xml")

    // Key names pool
    val keyStrings = mutableListOf<String>()
    keyStrings += "app_name" // 0
    val drawableKeyIndices = drawablePaths.map { (name, _) ->
      keyStrings.add(name)
      keyStrings.lastIndex
    }
    keyStrings += "appfilter"
    val appFilterKeyIdx = keyStrings.lastIndex
    keyStrings += "drawable"
    val drawableXmlKeyIdx = keyStrings.lastIndex

    val globalPoolBytes = BinaryXmlEncoder.buildUtf16StringPool(globalStrings)
    val typePoolBytes = BinaryXmlEncoder.buildUtf16StringPool(typeStrings)
    val keyPoolBytes = BinaryXmlEncoder.buildUtf16StringPool(keyStrings)

    // Type 1: string (app_name)
    val stringTypeSpec = buildTypeSpec(typeId = 1, count = 1)
    val stringTypeChunk = buildTypeChunk(
      typeId = 1,
      entries = listOf(0 to 0), // keyIdx=0 -> globalStrIdx=0
    )

    // Type 2: drawable (all icons)
    val drawableEntries = drawableKeyIndices.zip(drawableGlobalIndices)
    val drawableTypeSpec = buildTypeSpec(typeId = 2, count = drawableEntries.size)
    val drawableTypeChunk = buildTypeChunk(typeId = 2, entries = drawableEntries)

    // Type 3: xml (appfilter, drawable)
    val xmlEntries = listOf(
      appFilterKeyIdx to appFilterGlobalIdx,
      drawableXmlKeyIdx to drawableXmlGlobalIdx,
    )
    val xmlTypeSpec = buildTypeSpec(typeId = 3, count = xmlEntries.size)
    val xmlTypeChunk = buildTypeChunk(typeId = 3, entries = xmlEntries)

    val pkgBody = ByteArrayOutputStream().apply {
      write(typePoolBytes)
      write(keyPoolBytes)
      write(stringTypeSpec)
      write(stringTypeChunk)
      write(drawableTypeSpec)
      write(drawableTypeChunk)
      write(xmlTypeSpec)
      write(xmlTypeChunk)
    }.toByteArray()

    val pkgHeaderSize = 288
    val pkgTotalSize = pkgHeaderSize + pkgBody.size
    val pkgChunk = ByteBuffer.allocate(pkgTotalSize).order(ByteOrder.LITTLE_ENDIAN).apply {
      putShort(RES_TABLE_PACKAGE_TYPE)
      putShort(pkgHeaderSize.toShort())
      putInt(pkgTotalSize)
      putInt(0x7F) // packageId = 0x7f
      // 128 UTF-16 chars (256 bytes) package name
      val nameBytes = packageName.take(127).toByteArray(StandardCharsets.UTF_16LE)
      val paddedName = ByteArray(256)
      System.arraycopy(nameBytes, 0, paddedName, 0, minOf(nameBytes.size, 254))
      put(paddedName)
      putInt(pkgHeaderSize) // typeStrings offset
      putInt(typeStrings.size) // lastPublicType
      putInt(pkgHeaderSize + typePoolBytes.size) // keyStrings offset
      putInt(keyStrings.size) // lastPublicKey
      putInt(0) // typeIdOffset
      put(pkgBody)
    }.array()

    val tableTotalSize = 12 + globalPoolBytes.size + pkgChunk.size
    val arscBytes = ByteBuffer.allocate(tableTotalSize).order(ByteOrder.LITTLE_ENDIAN).apply {
      putShort(RES_TABLE_TYPE)
      putShort(12)
      putInt(tableTotalSize)
      putInt(1) // packageCount
      put(globalPoolBytes)
      put(pkgChunk)
    }.array()

    return CompiledResources(
      arscBytes = arscBytes,
      appNameResId = 0x7F010000,
      appIconResId = 0x7F020000,
      appFilterResId = 0x7F030000,
      drawableXmlResId = 0x7F030001,
    )
  }

  private fun buildTypeSpec(typeId: Int, count: Int): ByteArray {
    val size = 16 + count * 4
    return ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN).apply {
      putShort(RES_TABLE_TYPE_SPEC_TYPE)
      putShort(16)
      putInt(size)
      put(typeId.toByte())
      put(0) // res0
      putShort(0) // res1
      putInt(count)
      repeat(count) { putInt(0) }
    }.array()
  }

  private fun buildTypeChunk(
    typeId: Int,
    entries: List<Pair<Int, Int>>, // (keyIdx, globalStringIdx)
  ): ByteArray {
    val headerSize = 84 // 8 (ResChunk_header) + 12 (id,flags,res,entryCount,entriesStart) + 64 (ResTable_config)
    val offsetsSize = entries.size * 4
    val entriesStart = headerSize + offsetsSize
    val entryByteSize = 16 // 8 (ResTable_entry) + 8 (Res_value)
    val totalSize = entriesStart + entries.size * entryByteSize

    return ByteBuffer.allocate(totalSize).order(ByteOrder.LITTLE_ENDIAN).apply {
      putShort(RES_TABLE_TYPE_TYPE)
      putShort(headerSize.toShort())
      putInt(totalSize)
      put(typeId.toByte())
      put(0) // flags
      putShort(0) // reserved
      putInt(entries.size)
      putInt(entriesStart)
      // ResTable_config (64 bytes)
      putInt(64)
      put(ByteArray(60))
      // Offsets
      for (i in entries.indices) {
        putInt(i * entryByteSize)
      }
      // Entries
      for ((keyIdx, globalStrIdx) in entries) {
        // ResTable_entry
        putShort(8) // size
        putShort(0) // flags
        putInt(keyIdx)
        // Res_value
        putShort(8) // size
        put(0) // res0
        put(TYPE_STRING)
        putInt(globalStrIdx)
      }
    }.array()
  }
}
