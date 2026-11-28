package com.example.domain.engine

import com.example.domain.model.InferredAppSuggestion
import com.example.domain.model.UnmappedIconDiagnosticItem
import java.util.Locale

/**
 * Pure-Kotlin multi-signal package inference engine for unmapped icon entries.
 * Combines SHA-256 cross-pack fingerprints, installed appfilter rules, package morphology,
 * token/pinyin similarity, and bilingual app alias heuristics to rank candidate target packages.
 */
object UnmappedIconDiagnosticsEngine {

  data class UnmappedInputIcon(
    val entryId: String,
    val packId: String,
    val packName: String,
    val packPackageName: String,
    val drawableName: String,
    val title: String,
    val imagePath: String?,
    val sha256: String,
  )

  data class InstalledAppRef(
    val packageName: String,
    val appLabel: String,
    val pinyinKey: String,
  )

  private val GENERIC_PREFIX_TOKENS = setOf(
    "ic", "icon", "app", "logo", "btn", "img", "drawable", "alt", "new", "v2", "v3", "pro", "lite",
  )

  private val GENERIC_PKG_SEGMENTS = setOf(
    "com", "cn", "org", "net", "io", "tv", "me", "co", "app", "android", "google", "client", "mobile",
    "phone", "activity", "main", "ui", "launcher", "lite", "pro", "hd", "plus", "official",
  )

  private val BILINGUAL_ALIASES: Map<String, List<String>> = mapOf(
    "wechat" to listOf("微信", "wechat", "com.tencent.mm"),
    "weixin" to listOf("微信", "wechat", "com.tencent.mm"),
    "mm" to listOf("微信", "com.tencent.mm"),
    "alipay" to listOf("支付宝", "alipay", "alipaygphone"),
    "zhifubao" to listOf("支付宝", "alipay"),
    "taobao" to listOf("淘宝", "taobao"),
    "jd" to listOf("京东", "jingdong"),
    "jingdong" to listOf("京东", "jingdong"),
    "pinduoduo" to listOf("拼多多", "pinduoduo"),
    "pdd" to listOf("拼多多", "pinduoduo"),
    "douyin" to listOf("抖音", "douyin", "aweme"),
    "tiktok" to listOf("抖音", "tiktok", "aweme"),
    "kuaishou" to listOf("快手", "kuaishou", "gifshow"),
    "bilibili" to listOf("哔哩哔哩", "b站", "bilibili", "bili"),
    "bili" to listOf("哔哩哔哩", "bilibili"),
    "weibo" to listOf("微博", "weibo"),
    "zhihu" to listOf("知乎", "zhihu"),
    "xiaohongshu" to listOf("小红书", "xhs", "xiaohongshu"),
    "rednote" to listOf("小红书", "xiaohongshu"),
    "qq" to listOf("qq", "com.tencent.mobileqq"),
    "tim" to listOf("tim", "com.tencent.tim"),
    "dingtalk" to listOf("钉钉", "dingtalk"),
    "dingding" to listOf("钉钉", "dingtalk"),
    "feishu" to listOf("飞书", "lark", "feishu"),
    "lark" to listOf("飞书", "lark"),
    "meituan" to listOf("美团", "meituan"),
    "eleme" to listOf("饿了么", "eleme"),
    "amap" to listOf("高德地图", "高德", "amap", "autonavi"),
    "gaode" to listOf("高德地图", "高德", "autonavi"),
    "baidumap" to listOf("百度地图", "baidumap"),
    "netease" to listOf("网易", "网易云音乐", "cloudmusic", "netease"),
    "cloudmusic" to listOf("网易云音乐", "cloudmusic"),
    "qqmusic" to listOf("qq音乐", "qqmusic"),
    "kugou" to listOf("酷狗音乐", "kugou"),
    "iqiyi" to listOf("爱奇艺", "iqiyi", "qiyi"),
    "youku" to listOf("优酷", "youku"),
    "wps" to listOf("wps", "kingsoft"),
    "camera" to listOf("相机", "camera"),
    "calculator" to listOf("计算器", "calculator", "calc"),
    "calc" to listOf("计算器", "calculator"),
    "calendar" to listOf("日历", "calendar"),
    "clock" to listOf("时钟", "闹钟", "clock", "deskclock"),
    "alarm" to listOf("时钟", "闹钟", "clock"),
    "gallery" to listOf("相册", "图库", "gallery", "photos"),
    "photos" to listOf("相册", "图库", "photos", "gallery"),
    "album" to listOf("相册", "图库", "gallery"),
    "settings" to listOf("设置", "系统设置", "settings"),
    "setting" to listOf("设置", "settings"),
    "browser" to listOf("浏览器", "browser", "chrome"),
    "chrome" to listOf("chrome", "浏览器"),
    "music" to listOf("音乐", "music"),
    "phone" to listOf("电话", "拨号", "phone", "dialer"),
    "dialer" to listOf("电话", "拨号", "dialer"),
    "contacts" to listOf("联系人", "通讯录", "contacts"),
    "messages" to listOf("短信", "信息", "messages", "mms"),
    "sms" to listOf("短信", "信息", "mms"),
    "notes" to listOf("便签", "备忘录", "笔记", "notes", "memo"),
    "memo" to listOf("便签", "备忘录", "memo"),
    "weather" to listOf("天气", "weather"),
    "files" to listOf("文件管理", "文件", "files", "filemanager"),
    "filemanager" to listOf("文件管理", "文件", "filemanager"),
    "market" to listOf("应用商店", "应用市场", "market", "store"),
    "store" to listOf("应用商店", "商店", "store", "market"),
    "mail" to listOf("邮件", "邮箱", "mail", "email"),
    "email" to listOf("邮件", "邮箱", "email"),
    "video" to listOf("视频", "video"),
    "recorder" to listOf("录音机", "录音", "recorder"),
    "compass" to listOf("指南针", "compass"),
    "flashlight" to listOf("手电筒", "flashlight"),
    "pan123" to listOf("123云盘", "123", "networkdisk"),
    "123pan" to listOf("123云盘", "123", "networkdisk"),
    "baidupan" to listOf("百度网盘", "网盘", "netdisk"),
    "quark" to listOf("夸克", "quark"),
    "uc" to listOf("uc浏览器", "uc"),
    "douban" to listOf("豆瓣", "douban"),
    "ctrip" to listOf("携程", "ctrip"),
    "didi" to listOf("滴滴", "didi"),
    "12306" to listOf("12306", "铁路12306"),
    "telegram" to listOf("telegram", "tg"),
    "twitter" to listOf("twitter", "x"),
    "youtube" to listOf("youtube"),
    "github" to listOf("github"),
    "clash" to listOf("clash"),
    "vpn" to listOf("vpn", "clash", "v2ray"),
  )

  private val TOKEN_SPLIT_REGEX = Regex("[^a-z0-9\\u4e00-\\u9fa5]+")
  private val HASH_DRAWABLE_REGEX = Regex("^icon[0-9a-f]{6,}$")
  private val NUMERIC_ICON_REGEX = Regex("^icon_\\d+$")

  fun diagnose(
    unmappedIcons: List<UnmappedInputIcon>,
    installedApps: List<InstalledAppRef>,
    sha256ToPkgs: Map<String, Set<String>>,
    installedDrawableToPkgs: Map<String, Set<String>>,
    otherPackDrawableToPkgs: Map<String, Set<String>>,
  ): List<UnmappedIconDiagnosticItem> {
    if (unmappedIcons.isEmpty()) return emptyList()

    val appByPkg = installedApps.associateBy { it.packageName }
    val precomputedApps = installedApps.map { app ->
      val labelLower = app.appLabel.lowercase(Locale.ROOT).trim()
      val pkgLower = app.packageName.lowercase(Locale.ROOT)
      val pkgSegments = pkgLower.split('.').filter { it.length >= 2 && !GENERIC_PKG_SEGMENTS.contains(it) }.toSet()
      val labelTokens = tokenize(labelLower)
      PreparedApp(
        ref = app,
        labelLower = labelLower,
        pkgLower = pkgLower,
        pkgSegments = pkgSegments,
        labelTokens = labelTokens,
      )
    }

    return unmappedIcons.map { icon ->
      val suggestions = inferForSingleIcon(
        icon = icon,
        appByPkg = appByPkg,
        preparedApps = precomputedApps,
        sha256ToPkgs = sha256ToPkgs,
        installedDrawableToPkgs = installedDrawableToPkgs,
        otherPackDrawableToPkgs = otherPackDrawableToPkgs,
      )
      UnmappedIconDiagnosticItem(
        entryId = icon.entryId,
        packId = icon.packId,
        packName = icon.packName,
        packPackageName = icon.packPackageName,
        drawableName = icon.drawableName,
        title = icon.title,
        imagePath = icon.imagePath,
        suggestions = suggestions,
      )
    }.sortedWith(
      compareByDescending<UnmappedIconDiagnosticItem> { it.topSuggestion?.confidenceScore ?: 0 }
        .thenBy { it.title },
    )
  }

  private data class PreparedApp(
    val ref: InstalledAppRef,
    val labelLower: String,
    val pkgLower: String,
    val pkgSegments: Set<String>,
    val labelTokens: List<String>,
  )

  private fun inferForSingleIcon(
    icon: UnmappedInputIcon,
    appByPkg: Map<String, InstalledAppRef>,
    preparedApps: List<PreparedApp>,
    sha256ToPkgs: Map<String, Set<String>>,
    installedDrawableToPkgs: Map<String, Set<String>>,
    otherPackDrawableToPkgs: Map<String, Set<String>>,
  ): List<InferredAppSuggestion> {
    val bestByPkg = LinkedHashMap<String, Pair<Int, String>>() // pkg -> (score, reason)

    fun offer(pkg: String, score: Int, reason: String) {
      val prev = bestByPkg[pkg]
      if (prev == null || score > prev.first) {
        bestByPkg[pkg] = score to reason
      }
    }

    val drawableLower = icon.drawableName.lowercase(Locale.ROOT).trim()
    val titleLower = icon.title.lowercase(Locale.ROOT).trim()

    // 1. Cross-pack exact SHA-256 fingerprint match (highest confidence)
    if (icon.sha256.isNotEmpty()) {
      sha256ToPkgs[icon.sha256]?.forEach { pkg ->
        val bonus = if (appByPkg.containsKey(pkg)) 100 else 94
        offer(pkg, bonus, "跨包哈希图像一致")
      }
    }

    // 2. Installed system pack appfilter rule match (e.g. icon650a3ba8 / ic_wechat)
    installedDrawableToPkgs[drawableLower]?.forEach { pkg ->
      val score = if (appByPkg.containsKey(pkg)) 96 else 88
      offer(pkg, score, "系统图标包规则匹配")
    }

    // 3. Other local managed pack drawable name match
    otherPackDrawableToPkgs[drawableLower]?.forEach { pkg ->
      val score = if (appByPkg.containsKey(pkg)) 93 else 84
      offer(pkg, score, "同资源名跨包继承")
    }

    // 4. Dotted package name morphology (e.g. com_tencent_mm -> com.tencent.mm)
    val dotted = drawableLower.replace('_', '.')
    if (dotted.contains('.')) {
      val exact = appByPkg[dotted]
      if (exact != null) {
        offer(exact.packageName, 95, "包名直接识别")
      } else {
        for (app in preparedApps) {
          if (app.pkgLower == dotted || (dotted.length >= 8 && app.pkgLower.startsWith(dotted))) {
            offer(app.ref.packageName, 90, "包名前缀匹配")
          }
        }
      }
    }

    // 5. Token & alias heuristic against installed apps
    val isHashDrawable = HASH_DRAWABLE_REGEX.matches(drawableLower) ||
      NUMERIC_ICON_REGEX.matches(drawableLower)
    if (!isHashDrawable || !titleLower.startsWith("icon")) {
      val rawTokens = (tokenize(drawableLower) + tokenize(titleLower)).distinct()
      val meaningfulTokens = rawTokens.filter { it.length >= 2 && !GENERIC_PREFIX_TOKENS.contains(it) && !it.all(Char::isDigit) }

      val expandedAliasTerms = LinkedHashSet<String>()
      for (tok in rawTokens) {
        BILINGUAL_ALIASES[tok]?.let { expandedAliasTerms.addAll(it) }
      }
      // Also check combined stem without underscores/spaces (e.g. "123pan", "cloudmusic")
      val compactDrawable = drawableLower.removePrefix("ic_").removePrefix("icon_").replace("_", "")
      BILINGUAL_ALIASES[compactDrawable]?.let { expandedAliasTerms.addAll(it) }

      for (app in preparedApps) {
        // Exact title match
        if (titleLower.length >= 2 && !titleLower.startsWith("icon") && app.labelLower == titleLower) {
          offer(app.ref.packageName, 92, "应用名称精确一致")
          continue
        }

        // Alias match
        var aliasScore = 0
        for (alias in expandedAliasTerms) {
          val aLower = alias.lowercase(Locale.ROOT)
          if (app.labelLower == aLower || app.pkgLower == aLower) {
            aliasScore = maxOf(aliasScore, 88)
          } else if (app.labelLower.contains(aLower) || app.pkgSegments.contains(aLower) || app.pkgLower.contains(aLower)) {
            aliasScore = maxOf(aliasScore, 83)
          }
        }
        if (aliasScore > 0) {
          offer(app.ref.packageName, aliasScore, "中英文别名智能推测")
          continue
        }

        // Token & package segment match
        var bestTokScore = 0
        var bestTokReason = ""
        for (tok in meaningfulTokens) {
          when {
            app.pkgSegments.contains(tok) -> {
              val s = if (tok.length >= 4) 85 else 76
              if (s > bestTokScore) {
                bestTokScore = s
                bestTokReason = "包名关键词「$tok」推测"
              }
            }
            app.labelLower == tok -> {
              if (86 > bestTokScore) {
                bestTokScore = 86
                bestTokReason = "名称匹配「$tok」"
              }
            }
            tok.length >= 3 && (app.labelLower.contains(tok) || app.labelTokens.any { it == tok }) -> {
              if (78 > bestTokScore) {
                bestTokScore = 78
                bestTokReason = "名称包含「$tok」"
              }
            }
            tok.length >= 3 && PinyinSearchUtil.matches(app.ref.pinyinKey, tok) -> {
              if (72 > bestTokScore) {
                bestTokScore = 72
                bestTokReason = "拼音特征「$tok」推测"
              }
            }
          }
        }
        if (bestTokScore > 0) {
          offer(app.ref.packageName, bestTokScore, bestTokReason)
        }
      }
    }

    return bestByPkg.entries
      .map { (pkg, pair) ->
        val label = appByPkg[pkg]?.appLabel ?: pkg
        InferredAppSuggestion(
          packageName = pkg,
          appLabel = label,
          confidenceScore = pair.first,
          reason = pair.second,
        )
      }
      .sortedWith(compareByDescending<InferredAppSuggestion> { it.confidenceScore }.thenBy { it.appLabel })
      .take(4)
  }

  private fun tokenize(input: String): List<String> {
    if (input.isBlank()) return emptyList()
    return input.lowercase(Locale.ROOT)
      .split(TOKEN_SPLIT_REGEX)
      .filter { it.isNotBlank() }
  }
}
