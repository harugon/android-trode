package com.harugon.trode.time

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 今の時刻・タイムゾーンを AppClock 以外から読んでいないかを、ソースから確かめる
 *
 * 直接読む箇所が1つでも残ると、テストでその処理の「今」やタイムゾーンを決められなくなる。
 * SimpleDateFormat は決めないと端末のタイムゾーンを暗黙に使うので、作るときに inZone でタイムゾーンを決める。
 */
class ClockUsageTest {

    private val sources = File("src/main/java").walkTopDown().filter { it.extension == "kt" }.toList()

    /** 時刻・タイムゾーンを直接読む書き方（AppClock の実装だけが使ってよい） */
    private val forbidden = listOf(
        Regex("""System\.currentTimeMillis\(\)"""),
        Regex("""ZoneId\.systemDefault\(\)"""),
        Regex("""TimeZone\.getDefault\(\)"""),
        Regex("""SystemClock\.elapsedRealtime\(\)"""),
        Regex("""(LocalDate|LocalDateTime|LocalTime|ZonedDateTime|Instant|OffsetDateTime)\.now\("""),
        Regex("""Calendar\.getInstance\(\)"""),
        Regex("""[^\w.]Date\(\)""")
    )

    @Test
    fun `時刻・タイムゾーンは AppClock から読む`() {
        assertTrue("ソースが見つからない", sources.isNotEmpty())
        val violations = sources.filterNot { it.name == "AppClock.kt" }.flatMap { file ->
            file.readLines().mapIndexedNotNull { i, line ->
                val code = line.substringBefore("//")
                if (forbidden.any { it.containsMatchIn(code) }) "${file.path}:${i + 1}: ${line.trim()}" else null
            }
        }
        assertTrue("AppClock を使わずに時刻・タイムゾーンを読んでいる:\n" + violations.joinToString("\n"), violations.isEmpty())
    }

    @Test
    fun `SimpleDateFormat は作るときにタイムゾーンを決める`() {
        val violations = sources.flatMap { file ->
            file.readLines().mapIndexedNotNull { i, line ->
                val code = line.substringBefore("//")
                if (!code.trimStart().startsWith("import") && code.contains("SimpleDateFormat(") && !code.contains("inZone(")) {
                    "${file.path}:${i + 1}: ${line.trim()}"
                } else null
            }
        }
        assertTrue("タイムゾーンを決めていない SimpleDateFormat:\n" + violations.joinToString("\n"), violations.isEmpty())
    }
}
