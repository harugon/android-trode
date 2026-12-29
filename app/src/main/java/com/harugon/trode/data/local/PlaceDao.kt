package com.harugon.trode.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

/** 取り込んだ場所のうち、名前も住所も付いていないものの条件 */
private const val UNNAMED_IMPORTED =
    "importedAt IS NOT NULL AND name IS NULL AND poiName IS NULL AND address IS NULL AND category = 'NONE' AND autoCategory = 'NONE'"

/**
 * 場所・訪問用DAO
 */
@Dao
interface PlaceDao {

    // ============================================================
    // 場所
    // ============================================================

    @Insert
    suspend fun insertPlace(place: PlaceEntity): Long

    @Update
    suspend fun updatePlace(place: PlaceEntity)

    @Query("SELECT * FROM places")
    fun observePlaces(): Flow<List<PlaceEntity>>

    @Query("SELECT * FROM places")
    suspend fun getPlaces(): List<PlaceEntity>

    @Query("SELECT * FROM places WHERE placeId = :placeId")
    suspend fun getPlace(placeId: Long): PlaceEntity?

    @Query("SELECT * FROM places WHERE placeId = :placeId")
    fun observePlace(placeId: Long): Flow<PlaceEntity?>

    /**
     * 名前・施設名・住所で場所を探す（有効な場所だけ）
     *
     * @param pattern LIKE の形（例: %カフェ%）。% と _ はエスケープ済みのもの（ESCAPE '\\'）
     */
    @Query(
        "SELECT * FROM places WHERE (" +
                "name LIKE :pattern ESCAPE '\\' OR poiName LIKE :pattern ESCAPE '\\' OR " +
                "address LIKE :pattern ESCAPE '\\' OR addressShort LIKE :pattern ESCAPE '\\')"
    )
    suspend fun searchPlaces(pattern: String): List<PlaceEntity>

    /** 場所の画像（施設の Wikidata から引く。施設名を「使わない」にした場所には書かない） */
    @Query(
        "UPDATE places SET imageUrl = :imageUrl, imageAttribution = :imageAttribution, " +
                "imageAttemptedAt = :attemptedAt WHERE placeId = :placeId AND poiDismissedAt IS NULL"
    )
    suspend fun updateImage(placeId: Long, imageUrl: String?, imageAttribution: String?, attemptedAt: Long)

    /**
     * ユーザーによる命名・種別指定（候補から選んだ名前なら、その施設の出どころも。自由入力なら null で外す）
     */
    @Query(
        "UPDATE places SET name = :name, category = :category, externalPlaceSource = :externalSource, " +
                "externalPlaceId = :externalId, externalPlaceAttribution = :externalAttribution, externalPlaceType = :externalType, " +
                "updatedAt = :updatedAt WHERE placeId = :placeId"
    )
    suspend fun updateNameAndCategory(
        placeId: Long,
        name: String?,
        category: String,
        externalSource: String?,
        externalId: String?,
        externalAttribution: String?,
        externalType: String?,
        updatedAt: Long
    )

    /**
     * 種別だけを変更（名前は保持）
     */
    @Query("UPDATE places SET category = :category, updatedAt = :updatedAt WHERE placeId = :placeId")
    suspend fun updateCategory(placeId: Long, category: String, updatedAt: Long)

    /**
     * 指定した種別をユーザー指定している場所から、その指定を外す（自宅・職場は1か所だけにする）
     */
    @Query(
        "UPDATE places SET category = 'NONE', updatedAt = :updatedAt " +
                "WHERE category = :category AND placeId != :exceptPlaceId"
    )
    suspend fun clearCategory(category: String, exceptPlaceId: Long, updatedAt: Long)

    @Query(
        "UPDATE places SET address = :address, addressShort = :addressShort, " +
                "geocodeAttemptedAt = :attemptedAt, updatedAt = :attemptedAt WHERE placeId = :placeId"
    )
    suspend fun updateAddress(placeId: Long, address: String?, addressShort: String?, attemptedAt: Long)

    /** 取り込んだ場所を、この端末の記録でも訪れた（以後は、ほかの場所と同じに扱う） */
    @Query("UPDATE places SET importedAt = NULL WHERE placeId IN (:placeIds)")
    suspend fun clearImported(placeIds: List<Long>)

    /** 取り込んだ場所のうち、名前も住所も付いていないもの（自宅・職場は種別で表示できるので除く） */
    @Query("SELECT * FROM places WHERE $UNNAMED_IMPORTED")
    suspend fun getUnnamedImportedPlaces(): List<PlaceEntity>

    /** [getUnnamedImportedPlaces] の数を監視する */
    @Query("SELECT COUNT(*) FROM places WHERE $UNNAMED_IMPORTED")
    fun observeUnnamedImportedCount(): Flow<Int>

    /**
     * 取り込んだ滞在からできて、もうどこからも使われていない場所を消す（ユーザーが名前・種別・メモを付けた場所は残す）
     */
    @Query(
        "DELETE FROM places WHERE importedAt IS NOT NULL AND name IS NULL AND category = 'NONE' " +
                "AND placeId NOT IN (SELECT placeId FROM visits) " +
                "AND placeId NOT IN (SELECT placeId FROM timeline_items WHERE placeId IS NOT NULL) " +
                "AND placeId NOT IN (SELECT placeId FROM imported_segments WHERE placeId IS NOT NULL) " +
                "AND placeId NOT IN (SELECT placeId FROM visit_corrections WHERE placeId IS NOT NULL) " +
                "AND placeId NOT IN (SELECT placeId FROM photo_overrides WHERE placeId IS NOT NULL) " +
                "AND placeId NOT IN (SELECT placeId FROM notes WHERE placeId IS NOT NULL)"
    )
    suspend fun deleteUnusedImportedPlaces(): Int

    /**
     * 自動取得の施設名（問い合わせの間にユーザーが「使わない」にした場所には書かない。[held] は決められなかったときの候補）
     */
    @Query(
        "UPDATE places SET poiName = :poiName, poiType = :poiType, poiAttribution = :poiAttribution, poiHeld = :held, " +
                "poiAttemptedAt = :attemptedAt, updatedAt = :attemptedAt WHERE placeId = :placeId AND poiDismissedAt IS NULL"
    )
    suspend fun updatePoi(placeId: Long, poiName: String?, poiType: String?, poiAttribution: String?, attemptedAt: Long, held: String? = null)

    @Query("UPDATE places SET poiWikidata = :wikidata WHERE placeId = :placeId AND poiDismissedAt IS NULL")
    suspend fun updatePoiWikidata(placeId: Long, wikidata: String?)

    /**
     * 自動取得の施設名とそれから引いた画像を、まとめて書き込む（ユーザーが「使わない」にした・戻したとき）
     */
    @Query(
        "UPDATE places SET poiName = :poiName, poiType = :poiType, poiAttribution = :poiAttribution, " +
                "poiHeld = :poiHeld, poiWikidata = :poiWikidata, poiAttemptedAt = :poiAttemptedAt, imageUrl = :imageUrl, " +
                "imageAttribution = :imageAttribution, imageAttemptedAt = :imageAttemptedAt, " +
                "poiDismissedAt = :dismissedAt, updatedAt = :updatedAt WHERE placeId = :placeId"
    )
    suspend fun updateAutoPoi(
        placeId: Long,
        poiName: String?,
        poiType: String?,
        poiAttribution: String?,
        poiHeld: String?,
        poiWikidata: String?,
        poiAttemptedAt: Long?,
        imageUrl: String?,
        imageAttribution: String?,
        imageAttemptedAt: Long?,
        dismissedAt: Long?,
        updatedAt: Long
    )

    @Query("UPDATE places SET poiAttemptedAt = :attemptedAt WHERE placeId = :placeId")
    suspend fun markPoiAttempted(placeId: Long, attemptedAt: Long)

    @Query("UPDATE places SET geocodeAttemptedAt = :attemptedAt WHERE placeId = :placeId")
    suspend fun markGeocodeAttempted(placeId: Long, attemptedAt: Long)

    @Query("UPDATE places SET autoCategory = :autoCategory WHERE placeId = :placeId")
    suspend fun updateAutoCategory(placeId: Long, autoCategory: String)

    /** 中心を訪問から求め直す（PlaceRefiner） */
    @Query("UPDATE places SET latitude = :latitude, longitude = :longitude, updatedAt = :updatedAt WHERE placeId = :placeId")
    suspend fun updateCenter(placeId: Long, latitude: Double, longitude: Double, updatedAt: Long)

    @Query("DELETE FROM places WHERE placeId = :placeId")
    suspend fun deletePlace(placeId: Long)

    @Query("DELETE FROM places")
    suspend fun deleteAllPlaces()

    // ============================================================
    // 訪問
    // ============================================================

    @Insert
    suspend fun insertVisits(visits: List<VisitEntity>)

    /**
     * [startTime]〜[endTime] と重なる訪問を消す
     *
     * 開始時刻だけで選ぶと、タイムゾーンが変わって日の区切りがずれたとき、前の区切りで保存した訪問が
     * 範囲の外に残って二重に数えられる。訪問は日の範囲に切り詰めて保存しているので、同じタイムゾーンなら
     * 隣の日の訪問とは重ならない。
     */
    @Query("DELETE FROM visits WHERE endTime >= :startTime AND startTime <= :endTime")
    suspend fun deleteVisitsOverlapping(startTime: Long, endTime: Long)

    /**
     * 指定範囲の訪問をまとめて置き換える（日付単位の再計算結果の保存）
     */
    @Transaction
    suspend fun replaceVisits(startTime: Long, endTime: Long, visits: List<VisitEntity>) {
        deleteVisitsOverlapping(startTime, endTime)
        if (visits.isNotEmpty()) insertVisits(visits)
    }

    @Query("SELECT * FROM visits WHERE placeId = :placeId")
    suspend fun getVisitsForPlace(placeId: Long): List<VisitEntity>

    /** 場所の訪問（新しい順。場所の詳細画面の訪問履歴） */
    @Query("SELECT * FROM visits WHERE placeId = :placeId ORDER BY startTime DESC")
    fun observeVisitsForPlace(placeId: Long): Flow<List<VisitEntity>>

    /** 検索も場所詳細と同じ規則で、日をまたぐ訪問をつないで集計する。 */
    @Query("SELECT * FROM visits WHERE placeId IN (:placeIds)")
    suspend fun getVisitsForPlaces(placeIds: List<Long>): List<VisitEntity>

    @Query("SELECT * FROM visits WHERE endTime >= :since ORDER BY startTime ASC")
    suspend fun getVisitsSince(since: Long): List<VisitEntity>

    /** 滞在の場所の「正しい」「正しくない」（場所の選び方の学習に使う） */
    @Query("SELECT * FROM confirmations WHERE target IN ('VISIT', 'DAY_VISIT', 'VISIT_NOT') AND placeId IS NOT NULL AND endTime >= :since ORDER BY createdAt, confirmationId")
    suspend fun getPlaceMarks(since: Long): List<ConfirmationEntity>

    @Query("SELECT * FROM confirmations WHERE target IN ('VISIT', 'DAY_VISIT', 'VISIT_NOT') AND placeId IS NOT NULL AND endTime >= :since ORDER BY createdAt, confirmationId")
    fun observePlaceMarks(since: Long): Flow<List<ConfirmationEntity>>

    /**
     * ユーザーが名前か種別を決めた場所の、ただ1つの訪問（名前を付けた滞在なので、滞在先もユーザーが決めたものとみなす）
     *
     * 訪問が2つ以上ある場所では、どの滞在を見て名前を付けたのか分からないので、どれも決めたものとみなさない。駅で待っていただけの
     * 滞在から自動でできた場所に、あとの日に店の名前を付けると、駅の滞在まで「正しい」ことになってしまう。
     * 「正しくない」とした滞在がある場所でも、残った訪問を代わりにしない。
     */
    @Query(
        "SELECT v.* FROM visits v JOIN places p ON p.placeId = v.placeId " +
                "WHERE (p.name IS NOT NULL OR p.category != 'NONE') AND v.endTime >= :since " +
                "AND NOT EXISTS (SELECT 1 FROM visits o WHERE o.placeId = v.placeId AND o.visitId != v.visitId) " +
                "AND NOT EXISTS (SELECT 1 FROM confirmations c WHERE c.target = 'VISIT_NOT' AND c.placeId = v.placeId)"
    )
    suspend fun getNamedSingleVisits(since: Long): List<VisitEntity>

    /** ユーザーが滞在先を選んだ滞在（場所の選び方の学習に使う） */
    @Query("SELECT * FROM visit_corrections WHERE placeId IS NOT NULL AND endTime >= :since ORDER BY createdAt, correctionId")
    suspend fun getPlaceCorrections(since: Long): List<VisitCorrectionEntity>

    /** [since] より後に終わった訪問（場所タブ。訪問が変わったら流し直す） */
    @Query("SELECT * FROM visits WHERE endTime >= :since ORDER BY startTime ASC")
    fun observeVisitsSince(since: Long): Flow<List<VisitEntity>>

    /** 場所ごとの、初めて訪れた時刻（年間のまとめで「初めて訪れた場所」を見分ける） */
    @Query("SELECT placeId, MIN(startTime) AS firstVisitAt FROM visits GROUP BY placeId")
    suspend fun getFirstVisits(): List<PlaceFirstVisit>

    @Query("DELETE FROM visits")
    suspend fun deleteAllVisits()

    @Query("DELETE FROM visits WHERE placeId = :placeId")
    suspend fun deleteVisitsForPlace(placeId: Long)
}
