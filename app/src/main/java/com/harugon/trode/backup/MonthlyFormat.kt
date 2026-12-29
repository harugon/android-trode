package com.harugon.trode.backup

import kotlinx.serialization.Serializable
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/** 自動バックアップの分け方 */
enum class BackupLayout {
    /** 毎回、すべての記録を1つの zip にする */
    FULL,

    /** 増え続ける記録を月ごとのファイルに分け、変わった月だけを置く */
    MONTHLY
}

/**
 * 月ごとに分けたバックアップの形
 *
 * ```
 * trode-2026-03-<中身のハッシュ>.zip   … その月の記録（month.db。TABLES の行だけ）
 * trode-base-20261228T003000Z.zip      … 本体（ほかの表と設定。manifest.json に月のファイルの一覧を持つ）
 * ```
 *
 * 置いたファイルは書き換えない（名前に中身のハッシュが入る）。月のファイルをすべて置いてから本体を置くので、
 * 途中で終わっても、前の本体とその月のファイルから復元できる。本体どうしは、変わっていない月のファイルを共有する。
 *
 * android.* に依存しないため、JVMユニットテストで検証できる。
 */
object MonthlyFormat {

    /** 月に分ける表（増え続けるもの。ほかの表は本体に入れる） */
    data class Table(val name: String, val id: String, val time: String, val flag: String = "0")

    /**
     * [Table.flag] は、行を残したまま書き換わる列（変わった月を見つけるために足し合わせる）。
     * これらの表の行を書き換える処理を足したら、ここにも足す。
     */
    val TABLES = listOf(
        Table("raw_locations", "rawId", "fixTime", "shouldSave"),
        Table("activity_events", "sampleId", "detectedAt"),
        Table("step_samples", "sampleId", "time"),
        Table("pressure_samples", "sampleId", "time")
    )

    /** 月のファイルの中身の版（DB の移行で [TABLES] の行の値を書き換えたら上げる。すべての月を作り直す） */
    const val CONTENT_VERSION = 1

    /** 本体の manifest の形の版（1つの zip だけを読む古い版のアプリに、位置のない DB として復元させない） */
    const val BASE_FORMAT = 2

    /** 戻せる状態を残す数（本体の数） */
    const val KEEP_SETS = 7

    const val MONTH_ENTRY = "month.db"
    const val DIR_PREFIX = "trode-monthly-"

    /** 時刻が日付にならない行を入れる「月」 */
    const val OTHER = "other"

    private val monthName = Regex("""trode-(\d{4}-\d{2}|other)-[0-9a-f]{12}.*\.zip""")
    private val baseName = Regex("""trode-base-\d{8}T\d{6}Z.*\.zip""")
    private val baseTime = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'").withZone(ZoneOffset.UTC)

    fun monthFileName(month: String, sha256: String) = "trode-$month-${sha256.take(12)}.zip"

    /** 名前の順が作った順になるよう、時刻は UTC にする */
    fun baseFileName(at: Long) = "trode-base-${baseTime.format(Instant.ofEpochMilli(at))}.zip"

    fun isMonthFile(name: String) = monthName.matches(name)
    fun isBaseFile(name: String) = baseName.matches(name)

    /**
     * 行がどの月に入るか（SQL の式）
     *
     * 月の区切りは UTC にする（端末の時間帯で区切ると、旅行で時間帯が変わるたびにすべての月が変わる）
     */
    fun monthExpression(time: String) = "IFNULL(strftime('%Y-%m', $time / 1000, 'unixepoch'), '$OTHER')"

    /** [month] の行だけを選ぶ条件（時刻の索引を使えるよう、ふつうの月は範囲で選ぶ） */
    fun monthCondition(time: String, month: String): String {
        val ym = runCatching { YearMonth.parse(month) }.getOrNull()
        // 1970年以前は「/ 1000」の丸めの向きが変わるので、式のまま比べる
        if (ym == null || ym.year !in 1971..9998) return "${monthExpression(time)} = '$month'"
        fun millis(m: YearMonth) = m.atDay(1).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        return "$time >= ${millis(ym)} AND $time < ${millis(ym.plusMonths(1))}"
    }

    /**
     * 古い本体と、どの本体からも使わなくなった月のファイルを選ぶ
     *
     * 台帳にない本体が置いてあるときは、それが使う月がわからないので、月のファイルは消さない。
     *
     * @param existing 置いてあるファイルの名前
     */
    fun prune(ledger: MonthlyLedger, existing: Set<String>, keep: Int = KEEP_SETS): Prune {
        val kept = ledger.sets.filter { it.complete }.takeLast(keep)
        val known = ledger.sets.map { it.name }.toSet()
        val bases = (known - kept.map { it.name }.toSet()).filter { it in existing }
        val used = kept.flatMap { it.files }.toSet() + ledger.months.map { it.name }
        val unknownBase = existing.any { isBaseFile(it) && it !in known }
        val months = if (unknownBase) emptyList() else existing.filter { isMonthFile(it) && it !in used }
        return Prune(kept, bases, months)
    }

    data class Prune(val kept: List<BackupSet>, val bases: List<String>, val months: List<String>)

    fun sha256(file: File): String = file.inputStream().use(::sha256)

    fun sha256(input: InputStream): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            digest.update(buffer, 0, n)
        }
        return digest.digest().toHex()
    }

    fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
}

/**
 * 置いた月のファイル
 *
 * @property fingerprint 作ったときの記録の状態（件数・ID と時刻の合計など。変わったら作り直す）
 * @property locations 位置の記録の数
 */
@Serializable
data class MonthFile(
    val month: String,
    val name: String,
    val sha256: String,
    val size: Long,
    val fingerprint: String,
    val locations: Long = 0
)

/** 置いた本体と、それが使う月のファイル（[complete] でなければ、置いている途中で終わった） */
@Serializable
data class BackupSet(val name: String, val files: List<String>, val complete: Boolean = false)

/** 置いたものの台帳（保存先ごとに端末の中に持つ） */
@Serializable
data class MonthlyLedger(val months: List<MonthFile> = emptyList(), val sets: List<BackupSet> = emptyList()) {
    fun encode(): String = BackupFormat.json.encodeToString(serializer(), this)

    companion object {
        /** 読めなければ空（すべての月を作り直して置く。置いてある本体は消さない） */
        fun decode(text: String?): MonthlyLedger =
            text?.let { runCatching { BackupFormat.json.decodeFromString(serializer(), it) }.getOrNull() } ?: MonthlyLedger()
    }
}

/** 月ごとのバックアップを置く場所（選んだフォルダ・Dropbox） */
interface MonthlyTarget {
    /** 置いてあるファイルの名前と大きさ（大きさは、保存先が教えないときは null） */
    suspend fun list(): Map<String, Long?>

    /** [file] を置き、置いたものが同じ中身か確かめる（違えば例外）。実際に付いた名前を返す */
    suspend fun put(name: String, file: File): String

    /** 置いてあるものを読み直して、中身が [file] のままか確かめる（読み直せない保存先では true） */
    suspend fun intact(file: MonthFile): Boolean

    /** 消す（消せなければ例外。消えたことにならない保存先もあるので、確かめるには [list] を読み直す） */
    suspend fun delete(name: String)
}

/** 月ごとのバックアップを読む場所（選んだフォルダ・展開した zip） */
interface MonthlySource {
    fun names(): Set<String>
    fun open(name: String): InputStream
}
