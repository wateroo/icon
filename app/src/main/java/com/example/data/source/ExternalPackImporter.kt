package com.example.data.source

import android.content.Context
import android.net.Uri
import android.util.Xml
import com.example.domain.engine.PinyinSearchUtil
import com.example.domain.engine.apk.BinaryXmlEncoder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.xmlpull.v1.XmlPullParser
import java.io.File
import java.io.InputStreamReader
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID
import java.util.zip.ZipInputStream

data class ImportedPackResult(
  val packId: String,
  val name: String,
  val packageName: String,
  val iconCount: Int,
  val entries: List<ImportedIconEntry>,
)

data class ImportedIconEntry(
  val entryId: String,
  val drawableName: String,
  val title: String,
  val category: String,
  val mappedPackages: List<String>,
  val pngBytes: ByteArray?,
  val sha256: String,
)

object ExternalPackImporter {

  suspend fun importPackFromUri(context: Context, uri: Uri): Result<ImportedPackResult> = withContext(Dispatchers.IO) {
    runCatching {
      val displayName = queryDisplayName(context, uri) ?: "imported_pack_${System.currentTimeMillis()}"
      val cleanName = displayName.substringBeforeLast('.').ifBlank { "外部导入图标包" }
      val packId = "pack_ext_${UUID.randomUUID().toString().take(8)}"
      val pkgName = "com.crafticon.ext.${cleanName.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9]"), "")}".take(36)

      val vaultDir = File(context.filesDir, "managed_packs/$packId").apply { mkdirs() }
      val entries = mutableListOf<ImportedIconEntry>()
      val appFilterMappings = mutableMapOf<String, MutableList<String>>() // drawableName -> targetPackages

      context.contentResolver.openInputStream(uri)?.use { inputStream ->
        ZipInputStream(inputStream).use { zis ->
          var entry = zis.nextEntry
          val rawDrawables = HashMap<String, ByteArray>()

          while (entry != null) {
            val name = entry.name
            if (!entry.isDirectory) {
              val lowerName = name.lowercase(Locale.ROOT)
              if (lowerName.contains("appfilter.xml")) {
                val text = zis.bufferedReader().readText()
                parseAppFilterString(text, appFilterMappings)
              } else if (lowerName.endsWith(".png") || lowerName.endsWith(".webp")) {
                val fileName = File(name).nameWithoutExtension
                if (fileName.isNotBlank()) {
                  val bytes = zis.readBytes()
                  rawDrawables[fileName] = bytes
                }
              }
            }
            zis.closeEntry()
            entry = zis.nextEntry
          }

          // If no appfilter, map drawables directly
          for ((drawableName, bytes) in rawDrawables) {
            val sha = sha256Bytes(bytes)
            val imgFile = File(vaultDir, "$drawableName.png")
            imgFile.writeBytes(bytes)

            val targetPkgs = appFilterMappings[drawableName] ?: emptyList()
            val display = drawableName.replace('_', ' ').replaceFirstChar { it.uppercase() }
            entries += ImportedIconEntry(
              entryId = "${packId}_$drawableName",
              drawableName = drawableName,
              title = display,
              category = cleanName,
              mappedPackages = targetPkgs,
              pngBytes = bytes,
              sha256 = sha,
            )
          }
        }
      }

      require(entries.isNotEmpty()) { "未能从所选文件解包出有效的图标或 appfilter.xml" }

      ImportedPackResult(
        packId = packId,
        name = cleanName,
        packageName = pkgName,
        iconCount = entries.size,
        entries = entries,
      )
    }
  }

  private fun parseAppFilterString(content: String, outMappings: MutableMap<String, MutableList<String>>) {
    runCatching {
      val parser = Xml.newPullParser().apply {
        setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        setInput(InputStreamReader(content.byteInputStream()))
      }
      var event = parser.eventType
      while (event != XmlPullParser.END_DOCUMENT) {
        if (event == XmlPullParser.START_TAG && parser.name == "item") {
          val component = parser.getAttributeValue(null, "component").orEmpty()
          val drawable = parser.getAttributeValue(null, "drawable").orEmpty()
          if (component.startsWith("ComponentInfo{") && drawable.isNotBlank()) {
            val targetPkg = component.removePrefix("ComponentInfo{").substringBefore('/').trim()
            if (targetPkg.isNotEmpty()) {
              outMappings.getOrPut(drawable) { mutableListOf() }.add(targetPkg)
            }
          }
        }
        event = parser.next()
      }
    }
  }

  private fun queryDisplayName(context: Context, uri: Uri): String? {
    return runCatching {
      context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
        if (c.moveToFirst()) c.getString(0) else null
      }
    }.getOrNull()
  }

  private fun sha256Bytes(bytes: ByteArray): String {
    return runCatching {
      val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
      digest.joinToString("") { "%02x".format(it) }
    }.getOrDefault("")
  }
}
