package com.harugon.trode.data.local

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * アプリケーションデータベース
 *
 * テーブル構成:
 * - 観測（取り戻せないので原則そのまま残す）
 *   - raw_locations: 測位点（却下した点も shouldSave / rejectReason 付きで残す）
 *   - activity_events: 行動認識（AR）のサンプル
 *   - event_geocode: 記録中に取得した住所（場所の住所の補完に、位置で引いて再利用する）
 *   - pressure_samples: 気圧センサーの値（記録中だけ。高さの変わり方を見るため。今は記録と技術診断の集計だけ）
 *   - car_links: 記録中に Android Auto で車につながっていた時間
 *   - imported_segments: 他のアプリから取り込んだ滞在・移動（Google タイムライン。経路の点は raw_locations に provider = IMPORT で入れる）
 * - 判定の結果（観測から作り直せる）
 *   - places / visits: 場所と、日ごとの訪問
 *   - timeline_days / timeline_items: 確定した日のタイムライン
 *   - mode_corrections: ユーザーによる移動手段の修正
 *   - trip_routes: 「車/電車」の移動を地図と照らし合わせた結果（電車か車か・経由した道の名前）
 * - ユーザーの修正と編集の記録
 *   - visit_corrections: 滞在の修正（分ける・つなげる・時刻・場所・移動の一部にする）
 *   - photo_overrides: 写真の紐付けの修正（外した写真・追加した写真）
 *   - notes: 訪問・移動・日・場所に付けたメモとタグ
 *   - confirmations: 滞在・移動・記録の候補・1日を「正しい」「正しくない」とした印
 *   - edit_history: 編集の記録（取り消しのため）
 * - 診断（端末の中にだけ残す）
 *   - recording_events: 記録の開始・停止、端末の起動、アプリの終了理由など
 *   - battery_samples: 電池残量の推移
 *   - step_samples: 端末本体の歩数センサーの値（設定でオフにしていなければ。移動の詳細に出す。移動手段の判定の補助）
 *
 * 設計思想:
 * - 観測は Raw として保存し、意味付け（滞在・移動・場所）は後段の TimelineEngine が時刻の範囲で
 *   位置と AR を組み合わせて行う。eventId は記録側が同じ行動状態の続きをまとめる印で、
 *   タイムラインの計算には使わない
 * - 確定した日の判定は保存し、黙って変わらないようにする（作り直しは明示的に行う）
 *
 * バージョン履歴:
 * - v1: 最初の版
 * - v2: raw_locations に、使ったみちびきの数と衛星の高さ（gnssQzssUsed / gnssElevation）、
 *       Android Auto につながっていた時間（car_links）を追加。
 *       1日まとめて確かめた滞在・移動の印（confirmations）を、1つずつの「正しい」と分ける（表の形は同じ）
 *
 * スキーマは app/schemas にバージョンごとに書き出す。版を上げるときは、既存の記録を残すマイグレーションを書き、
 * 書き出したスキーマから作った旧版の DB を最新版まで上げるテストを足す（位置の記録は取り戻せないため）。
 */
@Database(
    entities = [
        ActivityEntity::class,
        LocationEntity::class,
        EventGeocodeEntity::class,
        PlaceEntity::class,
        VisitEntity::class,
        TimelineDayEntity::class,
        TimelineItemEntity::class,
        ModeCorrectionEntity::class,
        VisitCorrectionEntity::class,
        PhotoOverrideEntity::class,
        EditHistoryEntity::class,
        RecordingEventEntity::class,
        BatterySampleEntity::class,
        StepSampleEntity::class,
        TripRouteEntity::class,
        VehicleKindCorrectionEntity::class,
        PressureSampleEntity::class,
        ImportedSegmentEntity::class,
        RailDecisionEntity::class,
        NoteEntity::class,
        ConfirmationEntity::class,
        CarLinkEntity::class
    ],
    version = AppDatabase.VERSION,
    exportSchema = true
)
abstract class AppDatabase : RoomDatabase() {

    /** アクティビティイベント用DAO */
    abstract fun activityDao(): ActivityDao

    /** Raw位置ログ用DAO */
    abstract fun locationDao(): LocationDao

    /** 住所キャッシュ用DAO */
    abstract fun eventGeocodeDao(): EventGeocodeDao

    /** 場所・訪問用DAO */
    abstract fun placeDao(): PlaceDao

    /** 確定した日のタイムライン・移動手段の修正用DAO */
    abstract fun timelineSnapshotDao(): TimelineSnapshotDao

    /** 写真の紐付けの修正用DAO */
    abstract fun photoOverrideDao(): PhotoOverrideDao

    /** 編集の記録用DAO */
    abstract fun editHistoryDao(): EditHistoryDao

    /** 診断（記録の出来事・電池）用DAO */
    abstract fun diagnosticsDao(): DiagnosticsDao

    /** 移動の経路の照合結果用DAO */
    abstract fun tripRouteDao(): TripRouteDao
    abstract fun vehicleKindCorrectionDao(): VehicleKindCorrectionDao

    /** 気圧センサーの値用DAO */
    abstract fun pressureSampleDao(): PressureSampleDao

    /** 他のアプリから取り込んだ滞在・移動用DAO */
    abstract fun importedSegmentDao(): ImportedSegmentDao

    /** 鉄道の乗りつぶしの決定用DAO */
    abstract fun railDecisionDao(): RailDecisionDao

    /** メモとタグ用DAO */
    abstract fun noteDao(): NoteDao

    /** 確認済みの印用DAO */
    abstract fun confirmationDao(): ConfirmationDao

    companion object {
        /**
         * このアプリの DB の版（上げるときは、ここを変えて [MIGRATIONS] に足す）
         *
         * 端末の DB がこれより新しい（新しい版のアプリで上げたあとに、古い版を上書きで入れた）ときは、
         * Room で開かない（[DatabaseGate]）。Room は下げるマイグレーションがないと例外を投げて落ちる。
         */
        const val VERSION = 4

        /**
         * v1 → v2: みちびきの数と衛星の高さの列・車につながっていた時間の表を追加し、1日まとめて付けた印を分ける
         *
         * - これまでの位置は、みちびきの数と衛星の高さを記録していないので null にする。車につながっていた時間は空で用意する
         * - 1日まとめて付けた印（日の印と同時に付けたもの）は、1つずつ見たとは限らないので、場所の選び方の学習に使わないよう分ける
         *
         * SQL は Room が書き出すスキーマ（app/schemas の 2.json）と完全に一致させること（違うと起動時に検証エラー）。
         */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `raw_locations` ADD COLUMN `gnssQzssUsed` INTEGER")
                db.execSQL("ALTER TABLE `raw_locations` ADD COLUMN `gnssElevation` REAL")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `car_links` (" +
                            "`linkId` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                            "`startTime` INTEGER NOT NULL, `endTime` INTEGER NOT NULL)"
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_car_links_startTime` ON `car_links` (`startTime`)")
                db.execSQL(
                    "UPDATE `confirmations` SET `target` = 'DAY_' || `target` WHERE `target` IN ('VISIT', 'TRIP') AND EXISTS (" +
                            "SELECT 1 FROM `confirmations` AS `d` WHERE `d`.`target` = 'DAY' " +
                            "AND `d`.`localDate` = `confirmations`.`localDate` AND `d`.`createdAt` = `confirmations`.`createdAt`)"
                )
            }
        }

        /** v2 → v3: 滞在の修正に、「滞在ではなく移動の一部」の列を追加する（これまでの修正は、どれも滞在のまま） */
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `visit_corrections` ADD COLUMN `asTrip` INTEGER NOT NULL DEFAULT 0")
            }
        }

        /** v3 → v4: 自動では施設名を決められなかった場所に、近くの施設の候補を残せるようにする（これまでの場所は null） */
        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `places` ADD COLUMN `poiHeld` TEXT")
            }
        }

        /** すべてのマイグレーション（既存の記録を残す。位置の記録は取り戻せないので、消して作り直すことはしない） */
        val MIGRATIONS: Array<Migration> = arrayOf(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4)
    }
}
