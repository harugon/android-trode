package com.harugon.trode.data.local

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import java.io.File

/**
 * 滞在中に見えた Wi-Fi のアクセスポイントの一覧（WifiStayRecorder）
 *
 * @property time スキャンの結果を受け取った時刻
 * @property accessPoints 番号と電波の強さ（[encode]）。名前（SSID）は残さない
 */
@Entity(tableName = "wifi_scans", indices = [Index("time")])
data class WifiScanEntity(
    @PrimaryKey(autoGenerate = true)
    val scanId: Long = 0,
    val time: Long,
    val accessPoints: String
) {
    fun decode(): List<AccessPoint> = accessPoints.split(',').mapNotNull { entry ->
        val parts = entry.split('/')
        AccessPoint(parts[0], parts.getOrNull(1)?.toIntOrNull() ?: return@mapNotNull null, parts.getOrNull(2)?.toIntOrNull() ?: 0)
    }

    companion object {
        fun encode(found: List<AccessPoint>): String = found.joinToString(",") { "${it.bssid}/${it.level}/${it.mhz}" }
    }
}

/**
 * 見えたアクセスポイント
 *
 * @property bssid 番号（英小文字の16進をコロンで区切る）
 * @property level 電波の強さ（dBm）
 * @property mhz 周波数
 */
data class AccessPoint(val bssid: String, val level: Int, val mhz: Int) {
    /**
     * 電波を出している機器（同じ帯の、番号の近いものをまとめる）
     *
     * 業務用の機器は1台で SSID ごとに別の番号を出し、最後の桁（Cisco・Aruba など）か最初の2桁（Meraki など）を変えることが多い。
     * チャンネルは制御装置が自動で変えるので、帯だけを見る。
     */
    val radio: String get() = "${mhz / 1000}:" + bssid.drop(3).dropLast(1)

    /** 機器に元から付いた番号ではなく、あとから決めた番号か（スマートフォンのテザリングと、業務用の機器の2つ目からの番号） */
    val isVirtual: Boolean get() = bssid.take(2).toIntOrNull(16)?.let { it and 2 != 0 } ?: true
}

/**
 * つないだ Wi-Fi の変化（WifiLinkWatcher）
 *
 * @property event 変化の種類（このクラスの定数）
 * @property bssid つないだアクセスポイントの番号（[CONNECTED] だけ）。名前（SSID）は残さない
 * @property mhz 周波数（[CONNECTED] だけ）
 */
@Entity(tableName = "wifi_links", indices = [Index("time")])
data class WifiLinkEntity(
    @PrimaryKey(autoGenerate = true)
    val linkId: Long = 0,
    val time: Long,
    val event: String,
    val bssid: String? = null,
    val mhz: Int? = null
) {
    companion object {
        /** 見はじめた（これより前につながっていたかは分からない） */
        const val START = "START"

        /** 見るのをやめた */
        const val STOP = "STOP"

        /** つながった・別の機器に切り替わった */
        const val CONNECTED = "CONNECTED"

        /** つながったが、残さない決まりのもの（持ち主が位置の利用を断っている・スマートフォンのテザリング） */
        const val EXCLUDED = "EXCLUDED"

        /** つながっているが、番号を読めなかった */
        const val UNREADABLE = "UNREADABLE"

        /** 切れた */
        const val LOST = "LOST"
    }
}

@Dao
interface WifiLinkDao {
    @Insert
    suspend fun insert(link: WifiLinkEntity)

    @Query("SELECT * FROM wifi_links WHERE time BETWEEN :startTime AND :endTime ORDER BY time, linkId")
    suspend fun getBetween(startTime: Long, endTime: Long): List<WifiLinkEntity>

    /** 消した数を返す */
    @Query("DELETE FROM wifi_links WHERE time BETWEEN :startTime AND :endTime")
    suspend fun deleteBetween(startTime: Long, endTime: Long): Int
}

@Dao
interface WifiScanDao {
    @Insert
    suspend fun insert(scan: WifiScanEntity)

    @Query("SELECT * FROM wifi_scans WHERE time BETWEEN :startTime AND :endTime ORDER BY time, scanId")
    suspend fun getBetween(startTime: Long, endTime: Long): List<WifiScanEntity>

    @Query("DELETE FROM wifi_scans WHERE time BETWEEN :startTime AND :endTime")
    suspend fun deleteBetween(startTime: Long, endTime: Long)
}

/**
 * Wi-Fi の記録だけの DB
 *
 * 記録の本体（trode.db）とは分け、noBackupFilesDir に置く。バックアップ・機種変更の転送・不具合の報告の DB に入らず、
 * 使うのをやめるときも本体の版を変えずに外せる。
 */
@Database(entities = [WifiScanEntity::class, WifiLinkEntity::class], version = 1, exportSchema = false)
abstract class WifiTrialDatabase : RoomDatabase() {
    abstract fun scans(): WifiScanDao
    abstract fun links(): WifiLinkDao

    companion object {
        private const val FILE_NAME = "wifi_trial.db"

        fun open(context: Context): WifiTrialDatabase =
            Room.databaseBuilder(context, WifiTrialDatabase::class.java, File(context.noBackupFilesDir, FILE_NAME).absolutePath)
                // 古い版のアプリに戻したときは開けないので、Wi-Fi の記録を捨てる
                .fallbackToDestructiveMigration(true)
                .build()
    }
}
