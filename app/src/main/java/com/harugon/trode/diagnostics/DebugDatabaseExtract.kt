package com.harugon.trode.diagnostics

import android.database.sqlite.SQLiteDatabase
import java.io.File

/**
 * 記録の DB の複製から、指定した期間の行だけを残す（不具合の報告に入れる DB）
 *
 * 表ごとに「期間の外の行」を消す決まり（[RULES]）を持つ。区間・滞在・修正は、それぞれの時刻が期間に重なるものだけを残す。
 * 場所は、残った滞在・区間・修正が参照するものだけを残す。編集の履歴・メモと、作り直し待ちの日の区間は入れない。
 * 決まりのない表（新しく足した表）は、中身をすべて消す（期間の外の記録を、気づかずに報告へ入れない）。
 * 表を足したときは、テスト（DebugDatabaseExtractTest）が決まりを足すよう知らせる。
 */
object DebugDatabaseExtract {

    /**
     * 消す行の条件（:from 以上 :to 未満の時間に重なる行を残す）。上から順に消す（場所は最後）
     */
    val RULES: List<Pair<String, String>> = listOf(
        "activity_events" to "detectedAt < :from OR detectedAt >= :to",
        "raw_locations" to "fixTime < :from OR fixTime >= :to",
        "event_geocode" to "fixTime < :from OR fixTime >= :to",
        "visits" to "endTime <= :from OR startTime >= :to",
        // 作り直し待ち（stale）の日は、消した記録（場所を消した等）の座標がまだ残っていることがあるので入れない。
        // その日の区間も、下の timeline_items で一緒に外れる（タイムラインは JSON を入れれば作り直したものが入る）
        "timeline_days" to "dayEnd <= :from OR dayStart >= :to OR stale = 1",
        // 日の区切りだけで絞ると、前後の余白にかかった日の区間がすべて残るので、区間の時刻でも絞る
        "timeline_items" to "dayStart NOT IN (SELECT dayStart FROM timeline_days) OR endTime <= :from OR startTime >= :to",
        "mode_corrections" to "endTime <= :from OR startTime >= :to",
        "visit_corrections" to "endTime <= :from OR startTime >= :to",
        "vehicle_kind_corrections" to "endTime <= :from OR startTime >= :to",
        "car_links" to "endTime <= :from OR startTime >= :to",
        "rail_decisions" to "endTime <= :from OR startTime >= :to",
        "confirmations" to "endTime <= :from OR startTime >= :to",
        "trip_routes" to "endTime <= :from OR startTime >= :to",
        "photo_overrides" to "COALESCE(endTime, takenAt, 0) <= :from OR COALESCE(startTime, takenAt, 0) >= :to",
        // 編集の履歴は、編集した日時と中身の日（過去の場所の名前・修正前の値など）が別なので、期間では絞れない。入れない
        "edit_history" to "1 = 1",
        // メモは本人が書いた文なので、不具合の報告には入れない
        "notes" to "1 = 1",
        "recording_events" to "time < :from OR time >= :to",
        "battery_samples" to "time < :from OR time >= :to",
        "step_samples" to "time < :from OR time >= :to",
        "pressure_samples" to "time < :from OR time >= :to",
        "imported_segments" to "endTime <= :from OR startTime >= :to",
        "places" to "placeId NOT IN (" +
                "SELECT placeId FROM visits UNION " +
                "SELECT placeId FROM timeline_items WHERE placeId IS NOT NULL UNION " +
                "SELECT placeId FROM imported_segments WHERE placeId IS NOT NULL UNION " +
                "SELECT placeId FROM visit_corrections WHERE placeId IS NOT NULL UNION " +
                "SELECT placeId FROM photo_overrides WHERE placeId IS NOT NULL)"
    )

    /** Room・SQLite が使う表（中身は記録ではないので残す） */
    private val SYSTEM_TABLES = setOf("room_master_table", "android_metadata", "sqlite_sequence")

    /**
     * [file]（記録の DB の複製）を、[from] 以上 [to] 未満の時間の行だけにして詰める
     *
     * @return 表ごとの残った行の数（報告の説明に書く）
     */
    fun keepRange(file: File, from: Long, to: Long): Map<String, Long> {
        val db = SQLiteDatabase.openDatabase(file.absolutePath, null, SQLiteDatabase.OPEN_READWRITE)
        try {
            val tables = db.rawQuery("SELECT name FROM sqlite_master WHERE type = 'table' AND name NOT LIKE 'sqlite_%'", null).use { c ->
                buildList { while (c.moveToNext()) add(c.getString(0)) }
            }
            db.beginTransaction()
            try {
                for ((table, where) in RULES) {
                    if (table !in tables) continue
                    db.execSQL("DELETE FROM `$table` WHERE " + where.replace(":from", from.toString()).replace(":to", to.toString()))
                }
                // 決まりのない表は空にする
                tables.filter { t -> t !in SYSTEM_TABLES && RULES.none { it.first == t } }.forEach { db.execSQL("DELETE FROM `$it`") }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
            db.execSQL("VACUUM")
            return tables.filter { it !in SYSTEM_TABLES }.associateWith { t ->
                db.rawQuery("SELECT COUNT(*) FROM `$t`", null).use { c -> if (c.moveToFirst()) c.getLong(0) else 0L }
            }
        } finally {
            db.close()
        }
    }
}
