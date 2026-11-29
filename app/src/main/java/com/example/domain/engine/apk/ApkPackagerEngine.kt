package com.example.domain.engine.apk

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.util.Base64
import java.util.Date
import java.util.zip.CRC32
import java.util.zip.Deflater

/**
 * Pure-Kotlin Android 14-compatible APK Packager & Signer.
 *
 * Guarantees:
 * - Uncompressed (STORED) & 4-byte aligned resources.arsc (mandatory on Android 11-14+)
 * - Explicit android:exported="true" & targetSdk=34 in binary AndroidManifest.xml
 * - JAR v1 signature (META-INF/MANIFEST.MF, CERT.SF, CERT.RSA) + APK Signature Scheme v2 block
 */
object ApkPackagerEngine {

  private const val APK_SIG_BLOCK_MAGIC_LO = 0x20676953204b5041L // "APK Sig "
  private const val APK_SIG_BLOCK_MAGIC_HI = 0x3234206b636f6c42L // "Block 42"
  private const val APK_SIGNATURE_SCHEME_V2_BLOCK_ID = 0x7109871a
  private const val SIG_ALG_RSA_PKCS1_SHA256 = 0x0103

  data class IconEntryInput(
    val componentInfo: String,
    val drawableName: String,
    val pngBytes: ByteArray,
  )

  data class StreamingIconEntryInput(
    val componentInfo: String,
    val drawableName: String,
    val pngFile: File,
  )

  data class SigningIdentity(
    val keyPair: KeyPair,
    val certDer: ByteArray,
  )

  fun generateSelfSignedIdentity(): SigningIdentity {
    val kpg = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }
    val kp = kpg.generateKeyPair()
    val certDer = buildSelfSignedX509Certificate(kp)
    return SigningIdentity(kp, certDer)
  }

  fun packageSignedApk(
    packageName: String,
    appName: String,
    versionCode: Int,
    versionName: String,
    appIconPng: ByteArray,
    entries: List<IconEntryInput>,
    identity: SigningIdentity,
  ): ByteArray {
    val tmpApk = File.createTempFile("craft_apk_mem_", ".apk")
    val tmpDir = File.createTempFile("craft_apk_stage_", "").apply {
      delete()
      mkdirs()
    }
    return try {
      val streamEntries = entries.mapIndexed { idx, e ->
        val f = File(tmpDir, "ic_$idx.png")
        f.writeBytes(e.pngBytes)
        StreamingIconEntryInput(e.componentInfo, e.drawableName, f)
      }
      packageSignedApkToFile(
        outputFile = tmpApk,
        packageName = packageName,
        appName = appName,
        versionCode = versionCode,
        versionName = versionName,
        appIconPng = appIconPng,
        entries = streamEntries,
        identity = identity,
      )
      tmpApk.readBytes()
    } finally {
      tmpApk.delete()
      tmpDir.deleteRecursively()
    }
  }

  private sealed class ZipPayloadSource {
    abstract val uncompressedSize: Int
    abstract val crc32: Int
    abstract val sha256Digest: ByteArray
    abstract fun openStream(): InputStream

    class Memory(
      val bytes: ByteArray,
      val shouldCompress: Boolean,
    ) : ZipPayloadSource() {
      override val uncompressedSize: Int = bytes.size
      override val crc32: Int = CRC32().apply { update(bytes) }.value.toInt()
      override val sha256Digest: ByteArray = MessageDigest.getInstance("SHA-256").digest(bytes)
      override fun openStream(): InputStream = bytes.inputStream()
    }

    class DiskFile(val file: File) : ZipPayloadSource() {
      override val uncompressedSize: Int
      override val crc32: Int
      override val sha256Digest: ByteArray

      init {
        val crc = CRC32()
        val md = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(16 * 1024)
        var size = 0L
        BufferedInputStream(FileInputStream(file), 16 * 1024).use { input ->
          while (true) {
            val read = input.read(buf)
            if (read <= 0) break
            crc.update(buf, 0, read)
            md.update(buf, 0, read)
            size += read
          }
        }
        uncompressedSize = size.toInt()
        crc32 = crc.value.toInt()
        sha256Digest = md.digest()
      }

      override fun openStream(): InputStream = BufferedInputStream(FileInputStream(file), 16 * 1024)
    }
  }

  /**
   * Streams a complete Android 14-compatible signed APK directly to [outputFile]
   * without holding the full ZIP or all icon PNGs in heap memory.
   */
  fun packageSignedApkToFile(
    outputFile: File,
    packageName: String,
    appName: String,
    versionCode: Int,
    versionName: String,
    appIconPng: ByteArray,
    entries: List<StreamingIconEntryInput>,
    identity: SigningIdentity,
  ) {
    packageSignedApkToFile(
      outputFile = outputFile,
      packageName = packageName,
      appName = appName,
      versionCode = versionCode,
      versionName = versionName,
      appIconPng = appIconPng,
      primaryEntries = entries,
      alternateEntries = emptyList(),
      identity = identity,
    )
  }

  fun packageSignedApkToFile(
    outputFile: File,
    packageName: String,
    appName: String,
    versionCode: Int,
    versionName: String,
    appIconPng: ByteArray,
    primaryEntries: List<StreamingIconEntryInput>,
    alternateEntries: List<StreamingIconEntryInput>,
    identity: SigningIdentity,
  ) {
    val launcherDrawablePair = "ic_pack_launcher" to "res/drawable-nodpi/ic_pack_launcher.png"
    val allPrimaryPairs = primaryEntries.map { it.drawableName to "res/drawable-nodpi/${it.drawableName}.png" }
    val allAltPairs = alternateEntries.map { it.drawableName to "res/drawable-nodpi/${it.drawableName}.png" }
    val allDrawablePairs = listOf(launcherDrawablePair) + allPrimaryPairs + allAltPairs

    val arsc = ArscEncoder.encode(
      packageName = packageName,
      appLabel = appName,
      drawablePaths = allDrawablePairs,
    )

    val manifestBytes = BinaryXmlEncoder.encodeManifest(
      packageName = packageName,
      appLabelResId = arsc.appNameResId,
      appIconResId = arsc.appIconResId,
      versionCode = versionCode,
      versionName = versionName,
      minSdk = 26,
      targetSdk = 34,
    )

    val appFilterBinary = BinaryXmlEncoder.encodeAppFilter(
      primaryEntries.map { it.componentInfo to it.drawableName },
    )
    val drawableBinary = BinaryXmlEncoder.encodeDrawableXml(
      (primaryEntries + alternateEntries).map { it.drawableName },
    )

    val appFilterText = buildString {
      append("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<resources>\n")
      for (e in primaryEntries) {
        append("  <item component=\"${escapeXml(e.componentInfo)}\" drawable=\"${escapeXml(e.drawableName)}\" />\n")
      }
      append("</resources>\n")
    }.toByteArray(StandardCharsets.UTF_8)

    val rawContentEntries = linkedMapOf<String, ZipPayloadSource>(
      "AndroidManifest.xml" to ZipPayloadSource.Memory(manifestBytes, shouldCompress = true),
      "resources.arsc" to ZipPayloadSource.Memory(arsc.arscBytes, shouldCompress = false),
      "res/xml/appfilter.xml" to ZipPayloadSource.Memory(appFilterBinary, shouldCompress = true),
      "res/xml/drawable.xml" to ZipPayloadSource.Memory(drawableBinary, shouldCompress = true),
      "assets/appfilter.xml" to ZipPayloadSource.Memory(appFilterText, shouldCompress = true),
      launcherDrawablePair.second to ZipPayloadSource.Memory(appIconPng, shouldCompress = false),
    )
    for (entry in primaryEntries) {
      rawContentEntries["res/drawable-nodpi/${entry.drawableName}.png"] = ZipPayloadSource.DiskFile(entry.pngFile)
    }
    for (entry in alternateEntries) {
      rawContentEntries["res/drawable-nodpi/${entry.drawableName}.png"] = ZipPayloadSource.DiskFile(entry.pngFile)
    }

    val (manifestMf, certSf, certRsa) = buildJarV1SignaturesFromDigests(rawContentEntries, identity)
    val allEntries = linkedMapOf<String, ZipPayloadSource>()
    allEntries.putAll(rawContentEntries)
    allEntries["META-INF/MANIFEST.MF"] = ZipPayloadSource.Memory(manifestMf, shouldCompress = true)
    allEntries["META-INF/CERT.SF"] = ZipPayloadSource.Memory(certSf, shouldCompress = true)
    allEntries["META-INF/CERT.RSA"] = ZipPayloadSource.Memory(certRsa, shouldCompress = true)

    val cdRecords = mutableListOf<CentralDirRecord>()
    var section1Size = 0L
    val ioBuf = ByteArray(16 * 1024)

    outputFile.parentFile?.mkdirs()
    BufferedOutputStream(FileOutputStream(outputFile), 64 * 1024).use { fileOut ->
      for ((name, source) in allEntries) {
        val nameBytes = name.toByteArray(StandardCharsets.UTF_8)
        val localHeaderOffset = section1Size.toInt()

        var compressedPayload: ByteArray? = null
        var method = 0
        if (source is ZipPayloadSource.Memory && source.shouldCompress) {
          val deflated = deflateRaw(source.bytes)
          if (deflated.size < source.bytes.size) {
            method = 8
            compressedPayload = deflated
          }
        }
        val payloadSize = compressedPayload?.size ?: source.uncompressedSize

        // For STORED entries (especially resources.arsc), pad extra field so data starts on 4-byte boundary
        val extraLen = if (method == 0) {
          val unalignedDataOffset = localHeaderOffset + 30 + nameBytes.size
          val mod = unalignedDataOffset % 4
          if (mod == 0) 0 else 4 - mod
        } else {
          0
        }

        val lfh = ByteBuffer.allocate(30 + nameBytes.size + extraLen).order(ByteOrder.LITTLE_ENDIAN).apply {
          putInt(0x04034b50)
          putShort(20)
          putShort(0x0800.toShort())
          putShort(method.toShort())
          putShort(0)
          putShort(0x5421)
          putInt(source.crc32)
          putInt(payloadSize)
          putInt(source.uncompressedSize)
          putShort(nameBytes.size.toShort())
          putShort(extraLen.toShort())
          put(nameBytes)
          if (extraLen > 0) put(ByteArray(extraLen))
        }.array()

        fileOut.write(lfh)
        section1Size += lfh.size

        if (compressedPayload != null) {
          fileOut.write(compressedPayload)
          section1Size += compressedPayload.size
        } else {
          source.openStream().use { input ->
            while (true) {
              val read = input.read(ioBuf)
              if (read <= 0) break
              fileOut.write(ioBuf, 0, read)
              section1Size += read
            }
          }
        }

        cdRecords += CentralDirRecord(
          nameBytes = nameBytes,
          method = method,
          crc = source.crc32,
          compressedSize = payloadSize,
          uncompressedSize = source.uncompressedSize,
          localHeaderOffset = localHeaderOffset,
        )
      }
      fileOut.flush()
    }

    val cdOut = ByteArrayOutputStream()
    for (rec in cdRecords) {
      val cdfh = ByteBuffer.allocate(46 + rec.nameBytes.size).order(ByteOrder.LITTLE_ENDIAN).apply {
        putInt(0x02014b50)
        putShort(20)
        putShort(20)
        putShort(0x0800.toShort())
        putShort(rec.method.toShort())
        putShort(0)
        putShort(0x5421)
        putInt(rec.crc)
        putInt(rec.compressedSize)
        putInt(rec.uncompressedSize)
        putShort(rec.nameBytes.size.toShort())
        putShort(0)
        putShort(0)
        putShort(0)
        putShort(0)
        putInt(0)
        putInt(rec.localHeaderOffset)
        put(rec.nameBytes)
      }.array()
      cdOut.write(cdfh)
    }
    val cdBytes = cdOut.toByteArray()

    val eocdForDigest = buildEocd(
      entryCount = cdRecords.size,
      cdSize = cdBytes.size,
      cdOffset = section1Size.toInt(),
    )

    val v2ContentDigest = computeApkV2DigestFromFile(outputFile, section1Size, cdBytes, eocdForDigest)
    val apkSigBlock = buildApkV2SigningBlock(v2ContentDigest, identity)

    val finalCdOffset = section1Size.toInt() + apkSigBlock.size
    val finalEocd = buildEocd(
      entryCount = cdRecords.size,
      cdSize = cdBytes.size,
      cdOffset = finalCdOffset,
    )

    BufferedOutputStream(FileOutputStream(outputFile, true), 64 * 1024).use { appendOut ->
      appendOut.write(apkSigBlock)
      appendOut.write(cdBytes)
      appendOut.write(finalEocd)
      appendOut.flush()
    }
  }

  private fun buildJarV1SignaturesFromDigests(
    entries: Map<String, ZipPayloadSource>,
    identity: SigningIdentity,
  ): Triple<ByteArray, ByteArray, ByteArray> {
    val sha256 = MessageDigest.getInstance("SHA-256")
    val b64 = Base64.getEncoder()

    val mfSb = StringBuilder("Manifest-Version: 1.0\r\nCreated-By: CraftIcon Studio\r\n\r\n")
    val sfEntriesSb = StringBuilder()

    for ((name, source) in entries) {
      val entryDigest = b64.encodeToString(source.sha256Digest)
      val section = "Name: $name\r\nSHA-256-Digest: $entryDigest\r\n\r\n"
      mfSb.append(section)
      val sectionDigest = b64.encodeToString(sha256.digest(section.toByteArray(StandardCharsets.UTF_8)))
      sfEntriesSb.append("Name: $name\r\nSHA-256-Digest: $sectionDigest\r\n\r\n")
    }

    val mfBytes = mfSb.toString().toByteArray(StandardCharsets.UTF_8)
    val mfDigest = b64.encodeToString(sha256.digest(mfBytes))
    val sfHeader = "Signature-Version: 1.0\r\nCreated-By: CraftIcon Studio\r\nSHA-256-Digest-Manifest: $mfDigest\r\n\r\n"
    val sfBytes = (sfHeader + sfEntriesSb.toString()).toByteArray(StandardCharsets.UTF_8)
    val pkcs7Bytes = buildPkcs7SignedData(sfBytes, identity)
    return Triple(mfBytes, sfBytes, pkcs7Bytes)
  }

  private fun buildEocd(entryCount: Int, cdSize: Int, cdOffset: Int): ByteArray {
    return ByteBuffer.allocate(22).order(ByteOrder.LITTLE_ENDIAN).apply {
      putInt(0x06054b50)
      putShort(0)
      putShort(0)
      putShort(entryCount.toShort())
      putShort(entryCount.toShort())
      putInt(cdSize)
      putInt(cdOffset)
      putShort(0)
    }.array()
  }

  private fun computeApkV2DigestFromFile(
    section1File: File,
    section1Size: Long,
    section3: ByteArray,
    section4: ByteArray,
  ): ByteArray {
    val chunkHashes = mutableListOf<ByteArray>()
    val chunkSize = 1024 * 1024
    val buf = ByteArray(chunkSize)

    if (section1Size == 0L) {
      chunkHashes += digestChunk(buf, 0, 0)
    } else {
      BufferedInputStream(FileInputStream(section1File), 64 * 1024).use { input ->
        var remaining = section1Size
        while (remaining > 0L) {
          val toRead = minOf(chunkSize.toLong(), remaining).toInt()
          var filled = 0
          while (filled < toRead) {
            val read = input.read(buf, filled, toRead - filled)
            if (read <= 0) break
            filled += read
          }
          if (filled <= 0) break
          chunkHashes += digestChunk(buf, 0, filled)
          remaining -= filled
        }
      }
    }

    for (section in listOf(section3, section4)) {
      var offset = 0
      if (section.isEmpty()) {
        chunkHashes += digestChunk(section, 0, 0)
      }
      while (offset < section.size) {
        val len = minOf(chunkSize, section.size - offset)
        chunkHashes += digestChunk(section, offset, len)
        offset += len
      }
    }

    val topDigest = MessageDigest.getInstance("SHA-256")
    topDigest.update(0x5a)
    topDigest.update(int32Le(chunkHashes.size))
    for (h in chunkHashes) {
      topDigest.update(h)
    }
    return topDigest.digest()
  }

  private fun digestChunk(bytes: ByteArray, offset: Int, len: Int): ByteArray {
    val md = MessageDigest.getInstance("SHA-256")
    md.update(0xa5.toByte())
    md.update(int32Le(len))
    md.update(bytes, offset, len)
    return md.digest()
  }

  private fun buildApkV2SigningBlock(
    contentDigest: ByteArray,
    identity: SigningIdentity,
  ): ByteArray {
    // signed data:
    //   uint32 len + sequence of (uint32 len + uint32 sigAlg + uint32 len + digest)
    //   uint32 len + sequence of (uint32 len + X509 cert)
    //   uint32 len + additional attributes (0 bytes)
    val digestPayload = ByteBuffer.allocate(4 + 4 + contentDigest.size).order(ByteOrder.LITTLE_ENDIAN).apply {
      putInt(SIG_ALG_RSA_PKCS1_SHA256)
      putInt(contentDigest.size)
      put(contentDigest)
    }.array()
    val digestsSequence = lengthPrefixed(digestPayload)
    val certsSequence = lengthPrefixed(identity.certDer)

    val signedDataBytes = ByteBuffer.allocate(
      4 + digestsSequence.size + 4 + certsSequence.size + 4,
    ).order(ByteOrder.LITTLE_ENDIAN).apply {
      putInt(digestsSequence.size)
      put(digestsSequence)
      putInt(certsSequence.size)
      put(certsSequence)
      putInt(0) // additional attributes length = 0
    }.array()

    val signatureBytes = Signature.getInstance("SHA256withRSA").run {
      initSign(identity.keyPair.private)
      update(signedDataBytes)
      sign()
    }

    val sigPayload = ByteBuffer.allocate(4 + 4 + signatureBytes.size).order(ByteOrder.LITTLE_ENDIAN).apply {
      putInt(SIG_ALG_RSA_PKCS1_SHA256)
      putInt(signatureBytes.size)
      put(signatureBytes)
    }.array()
    val signaturesSequence = lengthPrefixed(sigPayload)
    val pubKeyBytes = identity.keyPair.public.encoded

    val signerBytes = ByteBuffer.allocate(
      4 + signedDataBytes.size + 4 + signaturesSequence.size + 4 + pubKeyBytes.size,
    ).order(ByteOrder.LITTLE_ENDIAN).apply {
      putInt(signedDataBytes.size)
      put(signedDataBytes)
      putInt(signaturesSequence.size)
      put(signaturesSequence)
      putInt(pubKeyBytes.size)
      put(pubKeyBytes)
    }.array()

    val v2SchemeValue = lengthPrefixed(lengthPrefixed(signerBytes))

    // ID-value pair: uint64(4 + v2SchemeValue.size), uint32(ID), value
    val pairSize = 8 + 4 + v2SchemeValue.size
    // Block size = pair + 8 (size-of-block footer) + 16 (magic)
    val blockSizeExcludingHeader = pairSize + 8 + 16
    val totalBlockSize = 8 + blockSizeExcludingHeader

    return ByteBuffer.allocate(totalBlockSize).order(ByteOrder.LITTLE_ENDIAN).apply {
      putLong(blockSizeExcludingHeader.toLong())
      putLong((4 + v2SchemeValue.size).toLong())
      putInt(APK_SIGNATURE_SCHEME_V2_BLOCK_ID)
      put(v2SchemeValue)
      putLong(blockSizeExcludingHeader.toLong())
      putLong(APK_SIG_BLOCK_MAGIC_LO)
      putLong(APK_SIG_BLOCK_MAGIC_HI)
    }.array()
  }

  private fun buildSelfSignedX509Certificate(kp: KeyPair): ByteArray {
    val now = System.currentTimeMillis()
    val notBefore = Date(now - 86_400_000L)
    val notAfter = Date(now + 30L * 365 * 86_400_000L)

    val dn = Der.seq(
      Der.set(
        Der.seq(
          Der.oid("2.5.4.3"), // CN
          Der.utf8("CraftIcon Studio Pack Signer"),
        ),
      ),
    )
    val sigAlgId = Der.seq(
      Der.oid("1.2.840.113549.1.1.11"), // sha256WithRSAEncryption
      Der.nullVal(),
    )
    val validity = Der.seq(Der.utcTime(notBefore), Der.utcTime(notAfter))
    val serial = Der.integer(BigInteger.valueOf(now and 0x7FFFFFFFL))
    val version = Der.contextExplicit(0, Der.integer(BigInteger.valueOf(2))) // v3

    val tbs = Der.seq(
      version,
      serial,
      sigAlgId,
      dn,
      validity,
      dn,
      kp.public.encoded,
    )

    val sigBytes = Signature.getInstance("SHA256withRSA").run {
      initSign(kp.private)
      update(tbs)
      sign()
    }
    val derCert = Der.seq(tbs, sigAlgId, Der.bitString(sigBytes))
    // Validate via Android/JVM CertificateFactory
    val parsed = CertificateFactory.getInstance("X.509").generateCertificate(derCert.inputStream()) as X509Certificate
    return parsed.encoded
  }

  private fun buildPkcs7SignedData(contentToSign: ByteArray, identity: SigningIdentity): ByteArray {
    val cert = CertificateFactory.getInstance("X.509")
      .generateCertificate(identity.certDer.inputStream()) as X509Certificate

    val sha256Oid = Der.seq(Der.oid("2.16.840.1.101.3.4.2.1"), Der.nullVal())
    val rsaOid = Der.seq(Der.oid("1.2.840.113549.1.1.1"), Der.nullVal())
    val contentInfo = Der.seq(Der.oid("1.2.840.113549.1.7.1")) // data

    val signature = Signature.getInstance("SHA256withRSA").run {
      initSign(identity.keyPair.private)
      update(contentToSign)
      sign()
    }

    val issuerAndSerial = Der.seq(
      cert.issuerX500Principal.encoded,
      Der.integer(cert.serialNumber),
    )
    val signerInfo = Der.seq(
      Der.integer(BigInteger.ONE),
      issuerAndSerial,
      sha256Oid,
      rsaOid,
      Der.octetString(signature),
    )

    val signedData = Der.seq(
      Der.integer(BigInteger.ONE),
      Der.set(sha256Oid),
      contentInfo,
      Der.contextConstructed(0, identity.certDer),
      Der.set(signerInfo),
    )

    return Der.seq(
      Der.oid("1.2.840.113549.1.7.2"), // signedData
      Der.contextExplicit(0, signedData),
    )
  }

  private fun deflateRaw(input: ByteArray): ByteArray {
    val deflater = Deflater(Deflater.DEFAULT_COMPRESSION, true)
    deflater.setInput(input)
    deflater.finish()
    val out = ByteArrayOutputStream(input.size)
    val buf = ByteArray(8192)
    while (!deflater.finished()) {
      val count = deflater.deflate(buf)
      out.write(buf, 0, count)
    }
    deflater.end()
    return out.toByteArray()
  }

  private fun lengthPrefixed(bytes: ByteArray): ByteArray {
    return ByteBuffer.allocate(4 + bytes.size).order(ByteOrder.LITTLE_ENDIAN).apply {
      putInt(bytes.size)
      put(bytes)
    }.array()
  }

  private fun int32Le(value: Int): ByteArray =
    ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(value).array()

  private fun escapeXml(s: String): String =
    s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

  private data class CentralDirRecord(
    val nameBytes: ByteArray,
    val method: Int,
    val crc: Int,
    val compressedSize: Int,
    val uncompressedSize: Int,
    val localHeaderOffset: Int,
  )

  private object Der {
    fun seq(vararg items: ByteArray): ByteArray = tag(0x30, concat(*items))
    fun set(vararg items: ByteArray): ByteArray = tag(0x31, concat(*items))
    fun nullVal(): ByteArray = byteArrayOf(0x05, 0x00)
    fun octetString(bytes: ByteArray): ByteArray = tag(0x04, bytes)
    fun utf8(text: String): ByteArray = tag(0x0C, text.toByteArray(StandardCharsets.UTF_8))
    fun integer(value: BigInteger): ByteArray = tag(0x02, value.toByteArray())
    fun bitString(bytes: ByteArray): ByteArray = tag(0x03, byteArrayOf(0x00) + bytes)
    fun contextExplicit(index: Int, inner: ByteArray): ByteArray = tag(0xA0 or index, inner)
    fun contextConstructed(index: Int, inner: ByteArray): ByteArray = tag(0xA0 or index, inner)

    fun utcTime(date: Date): ByteArray {
      val sdf = java.text.SimpleDateFormat("yyMMddHHmmss'Z'", java.util.Locale.US).apply {
        timeZone = java.util.TimeZone.getTimeZone("UTC")
      }
      return tag(0x17, sdf.format(date).toByteArray(StandardCharsets.US_ASCII))
    }

    fun oid(dotNotation: String): ByteArray {
      val parts = dotNotation.split('.').map { it.toInt() }
      val out = ByteArrayOutputStream()
      out.write(parts[0] * 40 + parts[1])
      for (i in 2 until parts.size) {
        var v = parts[i]
        val stack = mutableListOf<Int>()
        stack += v and 0x7F
        v = v ushr 7
        while (v > 0) {
          stack += (v and 0x7F) or 0x80
          v = v ushr 7
        }
        for (b in stack.reversed()) out.write(b)
      }
      return tag(0x06, out.toByteArray())
    }

    private fun tag(tagByte: Int, content: ByteArray): ByteArray {
      val out = ByteArrayOutputStream()
      out.write(tagByte)
      val len = content.size
      when {
        len < 128 -> out.write(len)
        len < 256 -> {
          out.write(0x81)
          out.write(len)
        }
        len < 65536 -> {
          out.write(0x82)
          out.write(len shr 8)
          out.write(len and 0xFF)
        }
        else -> {
          out.write(0x83)
          out.write(len shr 16)
          out.write((len shr 8) and 0xFF)
          out.write(len and 0xFF)
        }
      }
      out.write(content)
      return out.toByteArray()
    }

    private fun concat(vararg chunks: ByteArray): ByteArray {
      val out = ByteArrayOutputStream()
      for (c in chunks) out.write(c)
      return out.toByteArray()
    }
  }
}
