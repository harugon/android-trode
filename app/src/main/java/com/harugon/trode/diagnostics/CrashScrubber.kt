package com.harugon.trode.diagnostics

/**
 * クラッシュの記録から、位置や秘密の情報になりうる文字列を消す
 *
 * 例外のメッセージには、まれに座標・住所の URL・Webhook の送信先・アクセストークンが混ざる。
 * 端末内のクラッシュログ（共有できる）と、外部へのクラッシュ送信の両方で使う。
 */
object CrashScrubber {

    private val patterns = listOf(
        // URL（Webhook の送信先・地図のスタイルとトークンなど）
        Regex("""https?://\S+""") to "<url>",
        // 個人のファイルパス
        Regex("""(?<![\w])/[^\s]+""") to "<path>",
        // Mapbox のトークン
        Regex("""\b(pk|sk|tk)\.[A-Za-z0-9._-]{10,}""") to "<token>",
        Regex("""(access_token|token|secret|key)=[^&\s]+""", RegexOption.IGNORE_CASE) to "$1=<redacted>",
        // 座標（小数点以下4桁以上の数。約10m より細かい）
        Regex("""-?\d{1,3}\.\d{4,}""") to "<num>"
    )

    fun scrub(text: String): String = patterns.fold(text) { acc, (regex, replacement) -> regex.replace(acc, replacement) }
}
