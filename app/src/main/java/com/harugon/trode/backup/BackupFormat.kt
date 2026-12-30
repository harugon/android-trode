package com.harugon.trode.backup

import com.harugon.trode.R
import com.harugon.trode.i18n.txt
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * バックアップのファイルの形（zip）
 *
 * ```
 * manifest.json            … BackupManifest（形の版・アプリと DB の版・作った時刻・中身の数）
 * database/trode.db    … 記録の DB（VACUUM INTO で作った、書き込み途中の状態を含まない複製）
 * prefs/<名前>.xml          … 設定（BACKUP_PREFS のものだけ。秘密を含む設定は入れない）
 * ```
 *
 * クラウドストレージに送るときも、この zip をそのまま送る。月ごとに分ける形は [MonthlyFormat]。
 * android.* に依存しないため、JVMユニットテストで検証できる。
 */
object BackupFormat {

    /** 今の形の版（中身の並びを変えたら上げる） */
    const val FORMAT_VERSION = 1

    const val MANIFEST = "manifest.json"
    const val DATABASE_ENTRY = "database/trode.db"
    const val PREFS_DIR = "prefs/"

    /** DB のファイル名（DatabaseModule と同じ） */
    const val DATABASE_NAME = "trode.db"

    /**
     * バックアップに入れる設定（SharedPreferences の名前）
     *
     * 入れないもの: Webhook の送信先とシークレット・Mapbox のトークン（秘密。端末から出さない）、
     * 記録の状態・警告・診断の同意・初回の案内・自動バックアップの保存先（端末ごとのもの）
     */
    val BACKUP_PREFS = setOf(
        "timeline_settings",
        "timeline_materializer",
        "poi_lookup",
        "map_settings",
        "photo_settings",
        "app_appearance"
    )

    /** 手動バックアップのファイル名の頭 */
    const val FILE_PREFIX = "trode-backup-"

    private val fileTime = DateTimeFormatter.ofPattern("yyyyMMdd-HHmm")

    /** 例: trode-backup-20261022-0930.zip */
    fun fileName(now: Long, zone: ZoneId): String =
        "$FILE_PREFIX${fileTime.format(Instant.ofEpochMilli(now).atZone(zone))}.zip"

    val json = Json { ignoreUnknownKeys = true; prettyPrint = true }

    fun encode(manifest: BackupManifest): String = json.encodeToString(BackupManifest.serializer(), manifest)

    fun decode(text: String): BackupManifest? =
        runCatching { json.decodeFromString(BackupManifest.serializer(), text) }.getOrNull()

    /**
     * 復元してよいか
     *
     * @param currentDbVersion このアプリの DB の版
     * @return 復元できない理由（できるなら null）
     */
    fun problem(manifest: BackupManifest?, currentDbVersion: Int): String? = when {
        manifest == null -> txt(R.string.this_isnt_a_trode_backup_or_the_file_is)
        manifest.format > MonthlyFormat.BASE_FORMAT -> txt(R.string.this_backup_was_made_with_a_newer)
        manifest.dbVersion > currentDbVersion -> txt(R.string.this_backup_was_made_with_a_newer)
        manifest.dbVersion < MIN_DB_VERSION -> txt(R.string.this_backup_is_from_a_version_that_is)
        else -> null
    }

    /** zip の中の名前 → 復元の準備の場所での名前（受け取らないものは null。「../」で外に書かれないよう、決まった名前だけ） */
    fun stagedName(entry: String): String? = when {
        entry == DATABASE_ENTRY -> PendingRestore.DB_FILE
        entry.startsWith(PREFS_DIR) && entry.endsWith(".xml") ->
            entry.removePrefix(PREFS_DIR).takeIf { it.removeSuffix(".xml") in BACKUP_PREFS }
        else -> null
    }

    /** 復元できる DB の最も古い版 */
    const val MIN_DB_VERSION = 1

    /** 作成に成功した順の台帳と、現在のフォルダ内のID・名前の両方が一致するものだけを数える。 */
    fun managedFiles(saved: List<ManagedBackup>, existing: Map<String, String>): List<ManagedBackup> =
        saved.distinctBy { it.id }.filter { existing[it.id] == it.name }
}

@Serializable
data class ManagedBackup(val id: String, val name: String, val createdAt: Long)

/**
 * バックアップの中身の説明
 *
 * @property locationCount / placeCount 中身の数（復元の確認に出す）
 * @property firstRecordAt / lastRecordAt 記録の期間
 * @property months 月ごとに分けたときの本体だけが持つ、月のファイルの一覧（[MonthlyFormat]）
 */
@Serializable
data class BackupManifest(
    val format: Int = BackupFormat.FORMAT_VERSION,
    val appVersion: String,
    val appVersionCode: Int,
    val dbVersion: Int,
    val createdAt: Long,
    val locationCount: Long = 0,
    val placeCount: Long = 0,
    val firstRecordAt: Long? = null,
    val lastRecordAt: Long? = null,
    val prefs: List<String> = emptyList(),
    val months: List<MonthFile>? = null
)
