package com.harugon.trode.data.local

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

/**
 * 「車/電車」の移動を地図と照らし合わせた結果（電車か車か・経由した道路や路線の名前）
 *
 * 移動手段の修正と同じく、区間の ID ではなく時刻の範囲で持ち、範囲の大半が重なる移動に当てはめる
 * （今日のタイムラインは記録が増えるたびに組み直され、境目が少しずれるため）。
 * 地図との照合は外部への問い合わせが要るので、1つの移動につき1回だけ行い、結果をここに残す。
 * 決めきれなかったとき（[kind] が null）も残し、同じ移動を問い合わせ直さない。
 *
 * @property kind VehicleKind の名前（決めきれなければ null）
 * @property names 経由した道路・路線の名前（通った順に改行でつなぐ。なければ空文字）
 * @property path 移動の点を線路に乗せた経路（RailPaths の形式。乗せられなかったら null）。
 *                乗り物が電車のときだけ、地図の線・リプレイに使う
 * @property evidence 電車か車かを決めた手がかり（RouteEvidence の形式）。
 *                    決めきれなかったとき、移動の詳細にわけを出す
 */
@Entity(
    tableName = "trip_routes",
    indices = [Index("startTime")]
)
data class TripRouteEntity(
    @PrimaryKey(autoGenerate = true)
    val routeId: Long = 0,
    val startTime: Long,
    val endTime: Long,
    val kind: String?,
    val names: String,
    val checkedAt: Long,
    val path: String? = null,
    val evidence: String? = null
) {
    val nameList: List<String>
        get() = if (names.isEmpty()) emptyList() else names.split('\n')
}

/**
 * 移動の経路の照合結果用DAO
 */
@Dao
abstract class TripRouteDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun insert(route: TripRouteEntity): Long

    /** [start]〜[end] に重なる照合結果（表示中の日の分） */
    @Query("SELECT * FROM trip_routes WHERE endTime > :start AND startTime < :end ORDER BY startTime")
    abstract fun observeOverlapping(start: Long, end: Long): Flow<List<TripRouteEntity>>

    @Query("SELECT * FROM trip_routes WHERE endTime > :start AND startTime < :end ORDER BY startTime")
    abstract suspend fun getOverlapping(start: Long, end: Long): List<TripRouteEntity>

    /** すべての照合結果の、乗り物と名前（経路と手がかりは大きいので読まない。画面からは、設定を確かめる SectionKindRepository.savedRoutes で読む） */
    @Query("SELECT routeId, startTime, endTime, kind, names, checkedAt, NULL AS path, NULL AS evidence FROM trip_routes ORDER BY startTime")
    abstract suspend fun getAllNames(): List<TripRouteEntity>

    /**
     * すべての照合結果の、乗り物だけ（経路・名前・手がかりは読まない。同じ区間の推定の根拠に使う）
     *
     * 決めきれなかったもの（kind が null）も返す。ここで除くと、調べ直して決めきれなかった移動に、前の古い結果が
     * 当てはまってしまう（どの結果を採るかは、画面と同じ TripRoutes.findRecord で決める）。
     */
    @Query("SELECT routeId, startTime, endTime, kind, '' AS names, checkedAt, NULL AS path, NULL AS evidence FROM trip_routes ORDER BY startTime")
    abstract fun observeKinds(): Flow<List<TripRouteEntity>>

    /** [start]〜[end] に採用した位置の記録が残っているか（記録を消した移動を照合しない・結果を残さない） */
    @Query("SELECT EXISTS(SELECT 1 FROM raw_locations WHERE fixTime BETWEEN :start AND :end AND shouldSave = 1)")
    abstract suspend fun hasLocationsBetween(start: Long, end: Long): Boolean

    /**
     * [start]〜[end] の採用した位置の記録の指紋（件数と ID の合計。記録がなければ "0:0"）
     *
     * 照合を始めたときと比べ、移動の一部の位置を削除したことを見分ける（[hasLocationsBetween] は1件でも残っていれば true）。
     * 削除した位置の時刻や、それをもとに線路に乗せた経路を、外へ送ったり結果に残したりしないため。
     */
    @Query("SELECT COUNT(*) || ':' || COALESCE(SUM(rawId), 0) FROM raw_locations WHERE fixTime BETWEEN :start AND :end AND shouldSave = 1")
    abstract suspend fun locationFingerprint(start: Long, end: Long): String

    /**
     * 移動の記録がまだ残っているときだけ照合結果を保存する
     *
     * 問い合わせている間に記録が削除されると、削除した移動の結果が戻ってしまう。記録の削除
     * （TimelineMaterializer.deleteRecords など）も1つのトランザクションなので、確かめてから保存するまでの間に
     * 削除が割り込むことはない。
     *
     * @param replacing 調べ直したときの、入れ替える前の結果の ID
     * @param fingerprint 照合を始めたときの [locationFingerprint]。違えば（一部の位置を削除した）保存しない
     * @return 保存したか
     */
    @Transaction
    open suspend fun insertIfRecorded(route: TripRouteEntity, replacing: Long? = null, fingerprint: String? = null): Boolean {
        if (!hasLocationsBetween(route.startTime, route.endTime)) return false
        if (fingerprint != null && locationFingerprint(route.startTime, route.endTime) != fingerprint) return false
        replacing?.let { deleteById(it) }
        insert(route)
        return true
    }

    @Query("DELETE FROM trip_routes WHERE routeId = :routeId")
    abstract suspend fun deleteById(routeId: Long)

    /** 記録を消した範囲に重なる照合結果を消す（経路の名前も、どこを通ったかを表すため） */
    @Query("DELETE FROM trip_routes WHERE endTime > :start AND startTime < :end")
    abstract suspend fun deleteOverlapping(start: Long, end: Long)

    @Query("DELETE FROM trip_routes")
    abstract suspend fun deleteAll()
}

/**
 * 「車/電車」の移動の乗り物を、ユーザーが手で直したもの（車・バス・電車・飛行機・船）
 *
 * 地図との照合の結果（trip_routes）とは分けて持つ。照合の設定をオフにしても、調べた結果を消しても残す
 * （ユーザーが自分で決めたことなので）。移動手段の修正（mode_corrections）と同じく、時刻の範囲で持ち、
 * 範囲の大半が重なる移動に当てはめる。書き込みは移動手段の修正と1つの編集として行い、取り消せる
 * （TimelineMaterializer.correctTrip）。
 *
 * @property kind 乗り物の名前（ChosenVehicle.storedName。VehicleKind の名前か、バスなら BUS）
 */
@Entity(
    tableName = "vehicle_kind_corrections",
    indices = [Index("startTime")]
)
data class VehicleKindCorrectionEntity(
    @PrimaryKey(autoGenerate = true)
    val correctionId: Long = 0,
    val startTime: Long,
    val endTime: Long,
    val kind: String,
    val createdAt: Long
)

/**
 * 乗り物をじかに決める記録（ユーザーの手直しと、Android Auto につながっていた時間）用DAO
 */
@Dao
abstract class VehicleKindCorrectionDao {
    /** 取り消しでは、もとの ID で入れ直す */
    @Insert
    abstract suspend fun insert(correction: VehicleKindCorrectionEntity): Long

    @Query("SELECT * FROM vehicle_kind_corrections WHERE endTime > :start AND startTime < :end ORDER BY startTime")
    abstract fun observeOverlapping(start: Long, end: Long): Flow<List<VehicleKindCorrectionEntity>>

    @Query("SELECT * FROM vehicle_kind_corrections WHERE endTime > :start AND startTime < :end ORDER BY startTime")
    abstract suspend fun getOverlapping(start: Long, end: Long): List<VehicleKindCorrectionEntity>

    /** すべての手直し（鉄道の乗りつぶしで、全期間の移動が電車か車かを知るのに使う） */
    @Query("SELECT * FROM vehicle_kind_corrections ORDER BY startTime")
    abstract suspend fun getAll(): List<VehicleKindCorrectionEntity>

    /** [getAll] を監視する（同じ区間の推定の根拠に使う） */
    @Query("SELECT * FROM vehicle_kind_corrections ORDER BY startTime")
    abstract fun observeAll(): Flow<List<VehicleKindCorrectionEntity>>

    @Query("DELETE FROM vehicle_kind_corrections WHERE correctionId IN (:ids)")
    abstract suspend fun deleteByIds(ids: List<Long>)

    /** [start]〜[end] の分だけを消す（はみ出す部分は残す。残す分の1つは、編集の取り消しで消せるよう ID を引き継ぐ） */
    @Transaction
    open suspend fun cut(start: Long, end: Long) {
        val overlapping = getOverlapping(start, end)
        if (overlapping.isEmpty()) return
        deleteByIds(overlapping.map { it.correctionId })
        for (row in overlapping) {
            listOfNotNull(
                row.copy(endTime = start).takeIf { row.startTime < start }, row.copy(startTime = end).takeIf { row.endTime > end }
            ).forEachIndexed { i, rest -> insert(if (i == 0) rest else rest.copy(correctionId = 0)) }
        }
    }

    @Query("DELETE FROM vehicle_kind_corrections")
    abstract suspend fun deleteAll()

    @Insert
    abstract suspend fun insertCarLink(link: CarLinkEntity): Long

    /** つながっている時間を [end] まで延ばす（@return 延ばした行の数。記録を消されていれば 0） */
    @Query("UPDATE car_links SET endTime = :end WHERE linkId = :linkId")
    abstract suspend fun extendCarLink(linkId: Long, end: Long): Int

    @Query("SELECT * FROM car_links WHERE endTime > :start AND startTime < :end ORDER BY startTime")
    abstract fun observeCarLinks(start: Long, end: Long): Flow<List<CarLinkEntity>>

    @Query("SELECT * FROM car_links WHERE endTime > :start AND startTime < :end ORDER BY startTime")
    abstract suspend fun getCarLinks(start: Long, end: Long): List<CarLinkEntity>

    /** いちばんあとに始まった接続（つながっている間は、これを延ばし続けている） */
    @Query("SELECT * FROM car_links ORDER BY startTime DESC, linkId DESC LIMIT 1")
    abstract suspend fun getNewestCarLink(): CarLinkEntity?

    @Query("DELETE FROM car_links WHERE linkId IN (:ids)")
    abstract suspend fun deleteCarLinksByIds(ids: List<Long>)

    @Query("DELETE FROM car_links")
    abstract suspend fun deleteAllCarLinks()

    /**
     * [start]〜[end] の分だけを消す（はみ出す部分は残す）
     *
     * つながっている間の行は、終わりの時刻をあとから延ばす。保存した終わりがまだ [start] の前でも、延ばしたときに消した時間が戻らないよう、
     * いちばん新しい行も ID を替えて残し直す（[extendCarLink] が 0 を返し、そこから新しい行になる）。
     */
    @Transaction
    open suspend fun deleteCarLinksBetween(start: Long, end: Long) {
        val found = (getCarLinks(start, end) + listOfNotNull(getNewestCarLink()?.takeIf { it.startTime < end })).distinct()
        if (found.isEmpty()) return
        deleteCarLinksByIds(found.map { it.linkId })
        for (link in found) {
            if (link.startTime < start) insertCarLink(link.copy(linkId = 0, endTime = minOf(link.endTime, start)))
            if (link.endTime > end) insertCarLink(link.copy(linkId = 0, startTime = end))
        }
    }
}
