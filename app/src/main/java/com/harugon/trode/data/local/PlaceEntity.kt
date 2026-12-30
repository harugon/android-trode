package com.harugon.trode.data.local

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.harugon.trode.R
import com.harugon.trode.i18n.txt

/**
 * 場所テーブル
 *
 * 設計思想:
 * - 滞在（Visit）を地理的に束ねた「よく行く場所」
 * - タイムラインエンジンが検出した滞在の中心から自動生成し、以後は同じ場所として再利用する
 * - ユーザーが付けた名前・種別は自動推定より常に優先する
 * - 周辺施設の名前（poiName）は OpenPOI API / OpenStreetMap から自動で取得した候補で、ユーザー命名より弱い
 * - ユーザーが検索の候補から選んで名前を付けたときは、その施設の出どころ（externalPlace*）を名前と一緒に持つ。
 *   名前を自由に入力したときは持たない
 * - 自動取得の施設名が合っていないときは、ユーザーが「使わない」にできる（poiDismissedAt）。
 *   施設名と、それから引いた画像を消し、以後は自動で問い合わせない（表示名は住所になる）
 *
 * - 取り込んだ滞在（ImportedSegmentEntity）だけでできた場所は、その印（importedAt）を持つ。座標を外部の検索先へ自動では送らない
 *
 * 種別（カテゴリ）:
 * - category: ユーザーが指定した種別（NONE なら未指定）
 * - autoCategory: 滞在履歴から自動推定した種別（夜間の滞在 → 自宅、平日日中 → 職場）
 */
@Entity(
    tableName = "places",
    indices = [Index("latitude"), Index("longitude")]
)
data class PlaceEntity(
    @PrimaryKey(autoGenerate = true)
    val placeId: Long = 0,

    /** 場所の中心（緯度） */
    val latitude: Double,

    /** 場所の中心（経度） */
    val longitude: Double,

    /** 同じ場所とみなす半径（メートル） */
    val radiusMeters: Double,

    /** ユーザーが付けた名前（null なら未命名） */
    val name: String? = null,

    /** ユーザーが名前を候補から選んだ施設の検索先（ExternalPlaceRef.SOURCE_*。自由入力の名前なら null） */
    val externalPlaceSource: String? = null,

    /** ユーザーが名前を候補から選んだ施設の、検索先での ID（形は ExternalPlaceRef.SOURCE_* を参照） */
    val externalPlaceId: String? = null,

    /** ユーザーが名前を候補から選んだ施設の種類（ExternalPlaceRef.facilityType。分からなければ null） */
    val externalPlaceType: String? = null,

    /** ユーザーが名前を候補から選んだ施設の出典（OpenPOI のライセンスと出典表示の JSON） */
    val externalPlaceAttribution: String? = null,

    /** ユーザーが指定した種別 */
    val category: String = CATEGORY_NONE,

    /** 自動推定した種別 */
    val autoCategory: String = CATEGORY_NONE,

    /** 住所（例: 東京都千代田区丸の内1丁目9） */
    val address: String? = null,

    /** 短い住所（例: 千代田区丸の内1丁目） */
    val addressShort: String? = null,

    /** 逆ジオコードを最後に試みた時刻（失敗時の連続リトライ防止） */
    val geocodeAttemptedAt: Long? = null,

    /** 周辺施設の名前（OpenPOI API / OpenStreetMap から自動取得。例: スターバックス 丸の内店） */
    val poiName: String? = null,

    /** 周辺施設の種類（OpenStreetMap のタグ。例: amenity=cafe。OpenPOI は分類。例: openpoi:cafe） */
    val poiType: String? = null,

    /** 周辺施設の取得を最後に試みた時刻（見つからなかった場所の再問い合わせ間隔の管理） */
    val poiAttemptedAt: Long? = null,

    /** ユーザーが自動取得の施設名を「使わない」にした時刻（null なら使う。設定中は自動で問い合わせない） */
    val poiDismissedAt: Long? = null,

    /**
     * 周辺施設のデータの出典（OpenPOI API が施設ごとに返すライセンスと出典表示の JSON。
     * 例: {"licenses":["CDLA-Permissive-2.0"],"attributions":["Overture Maps Foundation, overturemaps.org"]}）
     *
     * OpenPOI は結果を保存するときに一緒に保存するよう求めている。OpenStreetMap は施設ごとの出典がないので null。
     */
    val poiAttribution: String? = null,

    /**
     * 自動では施設名を決められなかったときの、近くの施設の候補（PoiCandidate の配列の JSON。施設ごとの出典も含む）
     *
     * 「記録の確認」で挙げ、滞在先を選ぶ画面に出す（[com.harugon.trode.timeline.FacilityChooser]）。名前が決まったら null。
     */
    val poiHeld: String? = null,

    /**
     * 周辺施設の Wikidata の ID（OpenStreetMap の wikidata タグ。例: Q801124）。場所の画像を Wikimedia Commons から引くのに使う
     *
     * 施設に ID がなければ、チェーン店のブランドの ID を brand:Q… の形で入れる（ロゴを引く。[com.harugon.trode.photos.WikidataRef]）
     */
    val poiWikidata: String? = null,

    /** 場所の画像（Wikimedia Commons の縮小画像の URL）。自分の写真がない場所に出す */
    val imageUrl: String? = null,

    /** 場所の画像の出典（作者・ライセンス。画像と一緒に表示する） */
    val imageAttribution: String? = null,

    /** 場所の画像を最後に探した時刻（見つからなかった場所を何度も問い合わせない） */
    val imageAttemptedAt: Long? = null,

    /**
     * 取り込んだ滞在からこの場所を作った時刻（この端末の記録からできた場所・取り込んだ後に実際に訪れた場所は null）
     *
     * 値がある間は、施設名の検索先・住所の検索へ座標を自動では送らない（一度に何百か所もでき、昔の自宅も含まれるため）。
     * 取り込んだ記録を消すとき、使われなくなった場所を一緒に消す目印にもする。
     */
    val importedAt: Long? = null,

    val createdAt: Long,
    val updatedAt: Long
) {
    /** ユーザーが名前を候補から選んだ施設の出どころ（自由入力の名前・未命名なら null） */
    val externalPlace: ExternalPlaceRef?
        get() = externalPlaceSource?.let { ExternalPlaceRef(it, externalPlaceId, externalPlaceAttribution, externalPlaceType) }

    /** ユーザー指定を優先した実効種別 */
    val effectiveCategory: String
        get() = if (category != CATEGORY_NONE) category else autoCategory

    /** どこなのかが分かっているか（名前・自宅/職場・施設名のどれかがある。false なら [displayName] は住所などで、場所を特定できていない） */
    val isIdentified: Boolean
        get() = !name.isNullOrBlank() || categoryLabel(effectiveCategory) != null || !poiName.isNullOrBlank()

    /**
     * 表示名: ユーザー命名 > 種別（自宅/職場） > 周辺施設 > 短い住所 > 既定
     */
    val displayName: String
        get() = name?.takeIf { it.isNotBlank() }
            ?: categoryLabel(effectiveCategory)
            ?: poiName?.takeIf { it.isNotBlank() }
            ?: addressShort
            ?: address
            ?: UNKNOWN_PLACE_NAME

    companion object {
        const val CATEGORY_NONE = "NONE"
        const val CATEGORY_HOME = "HOME"
        const val CATEGORY_WORK = "WORK"
        const val CATEGORY_OTHER = "OTHER"

        val UNKNOWN_PLACE_NAME: String get() = txt(R.string.unnamed_place)

        fun categoryLabel(category: String): String? = when (category) {
            CATEGORY_HOME -> txt(R.string.home)
            CATEGORY_WORK -> txt(R.string.work)
            else -> null
        }
    }
}

/**
 * 訪問テーブル
 *
 * タイムライン計算結果のうち「どの場所に・いつからいつまで」滞在したかを保存する。
 * 日付ごとに再計算した結果で置き換えるため、日付の範囲内にクリップした時刻で保存する。
 * 自宅・職場の推定や「よく行く場所」の集計に使う。
 */
@Entity(
    tableName = "visits",
    indices = [Index("startTime"), Index("placeId")]
)
data class VisitEntity(
    @PrimaryKey(autoGenerate = true)
    val visitId: Long = 0,
    val placeId: Long,
    val startTime: Long,
    val endTime: Long,
    val latitude: Double,
    val longitude: Double
)

/**
 * 場所ごとの訪問集計
 */
data class PlaceVisitStats(
    val placeId: Long,
    val visitCount: Int,
    val totalDurationMs: Long,
    val lastVisitAt: Long
)

/**
 * 場所と、初めて訪れた時刻
 */
data class PlaceFirstVisit(
    val placeId: Long,
    val firstVisitAt: Long
)
