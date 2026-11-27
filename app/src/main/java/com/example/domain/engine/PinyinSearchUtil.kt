package com.example.domain.engine

import java.text.Collator
import java.util.Locale

/**
 * Lightweight zero-dependency Pinyin initial & multi-script search helper.
 * Uses GB2312 collator boundaries on Android JVM to derive accurate first-letter initials
 * without pulling in bulky third-party Pinyin tables.
 */
object PinyinSearchUtil {

  private val collator: Collator = Collator.getInstance(Locale.CHINA)

  private val boundaryChars = charArrayOf(
    '啊', '芭', '擦', '搭', '蛾', '发', '噶', '哈', '击', '喀',
    '垃', '妈', '拿', '哦', '啪', '期', '然', '撒', '塌', '挖',
    '昔', '压', '匝',
  )

  private val boundaryLetters = charArrayOf(
    'a', 'b', 'c', 'd', 'e', 'f', 'g', 'h', 'j', 'k',
    'l', 'm', 'n', 'o', 'p', 'q', 'r', 's', 't', 'w',
    'x', 'y', 'z',
  )

  fun buildSearchKey(label: String, packageName: String = ""): String {
    val initials = StringBuilder(label.length)
    for (ch in label) {
      when {
        ch.isLetterOrDigit() && ch.code < 128 -> initials.append(ch.lowercaseChar())
        ch in '\u4e00'..'\u9fa5' -> initials.append(getInitialLetter(ch))
      }
    }
    return "${label.lowercase(Locale.ROOT)}|${initials}|${packageName.lowercase(Locale.ROOT)}"
  }

  fun matches(searchKey: String, query: String): Boolean {
    val q = query.trim().lowercase(Locale.ROOT)
    if (q.isEmpty()) return true
    return searchKey.contains(q)
  }

  private fun getInitialLetter(ch: Char): Char {
    val target = ch.toString()
    if (collator.compare(target, "啊") < 0) return ch
    for (i in boundaryChars.indices.reversed()) {
      if (collator.compare(target, boundaryChars[i].toString()) >= 0) {
        return boundaryLetters[i]
      }
    }
    return 'a'
  }
}
