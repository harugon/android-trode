package com.harugon.trode.ui

import com.harugon.trode.R
import com.harugon.trode.data.local.ExternalPlaceRef
import com.harugon.trode.data.local.LocationEntity
import com.harugon.trode.data.local.NoteEntity
import com.harugon.trode.data.local.PlaceEntity
import com.harugon.trode.diagnostics.TripStepCount
import com.harugon.trode.i18n.txt
import com.harugon.trode.photos.LinkedPhoto
import com.harugon.trode.photos.PlaceImage
import com.harugon.trode.timeline.ContinuedStay
import com.harugon.trode.timeline.Flights
import com.harugon.trode.timeline.ImportedTripTypes
import com.harugon.trode.timeline.LocalPlace
import com.harugon.trode.timeline.MovementMode
import com.harugon.trode.timeline.PlaceKind
import com.harugon.trode.timeline.RailCheck
import com.harugon.trode.timeline.SectionEstimate
import com.harugon.trode.timeline.VehicleKind

/**
 * タイムラインに表示するためのデータクラス
 *
 * タイムラインエンジンの1区間（滞在・移動・記録なし）を、画面に出す形にしたもの（MainViewModel で変換）。
 * 区間の種類は [kind]、移動手段は [mode] で見分ける（表示用の日本語の文言は識別に使わない）。
 *
 * 注意:
 * - locations は前処理済み（精度・外れ値除去済み）の点で、時刻順に並んでいる
 * - 電車の移動は、locations を線路に乗せた点にしている（RailPaths）。測った点そのものは [measuredLocations]
 * - 住所は滞在先の場所（places）のもの
 */
data class TimelineItem(
    val kind: Kind,                         // 滞在 / 移動 / 記録なし
    val startTime: Long,                    // 開始時刻
    val endTime: Long,                      // 終了時刻
    val locations: List<LocationEntity> = emptyList(),  // この期間中の場所リスト（フィルタ・ソート済み。電車の移動は線路に乗せた点のことがある）
    val recordedLocations: List<LocationEntity>? = null, // 線路に乗せる前の、測った点（[locations] を線路に乗せたときだけ）
    // 滞在先の場所の住所
    val address: String? = null,            // 完全住所
    val addressShort: String? = null,       // 短い住所（市区町村）
    // タイムラインエンジン由来の情報
    val placeId: Long? = null,              // 滞在先の場所ID
    val placeName: String? = null,          // 滞在先の表示名（ユーザー命名 > 自宅/職場 > 住所）
    val placeCategory: String? = null,      // 滞在先の実効種別（ユーザー指定 > 自動推定、PlaceEntity.CATEGORY_*）
    val placeUserCategory: String? = null,  // ユーザーが指定した種別（編集ダイアログの初期値）
    val placeKind: PlaceKind? = null,       // 滞在先の施設の種類（自宅・職場・分からない場所は null。色を決める）
    val placeLabel: String? = null,         // 滞在先の種類のラベル（例: カフェ・職場。分からない場所・名前と同じなら null）
    val placeImage: PlaceImage? = null,     // 滞在先の画像（施設の写真・チェーン店のロゴ。自宅・職場には出さない）
    val isPlaceUnknown: Boolean = false,    // 滞在先を特定できず、placeName は住所などか（PlaceEntity.isIdentified）
    val isPlaceNamed: Boolean = false,      // ユーザーが名前または種別を設定済みか
    val hasPoiName: Boolean = false,        // 周辺施設の名前を自動取得済みか（位置を送信済みの場所）
    val placeExternal: ExternalPlaceRef? = null, // ユーザーが名前を候補から選んだ施設の出どころ（自由入力なら null）
    val autoPoiName: String? = null,        // 自動取得した周辺施設の名前（ユーザー命名があっても持つ）
    val autoFacility: ExternalPlaceRef? = null, // 自動取得した周辺施設の出どころ（「呼び方だけ変える」ときに名前へ付ける）
    val isAutoPoiDismissed: Boolean = false, // ユーザーが、自動取得した施設とは別の場所として登録したか
    val isOngoing: Boolean = false,         // 現在進行中か
    val centerLatitude: Double? = null,     // 滞在中心
    val centerLongitude: Double? = null,
    val distanceMeters: Double = 0.0,       // 移動の距離（エンジンが GPS の揺れを除いて測ったもの）
    val averageSpeedKmh: Double? = null,    // 移動の平均速度
    val inferenceLabel: String? = null,     // 推定した移動の表示名（例: 乗り物（推定））
    val inferenceDescription: String? = null, // 推定の説明
    val isFlightInferred: Boolean = false,  // 速さなどから飛行機とみなした移動か（Flights）
    val isShipInferred: Boolean = false,    // 海の上を通ったので船とみなした移動か（Voyages）
    val startPlace: LocalPlace? = null,     // 始まりにいた国とタイムゾーン（端末と同じ国・時差の所だけにいた日は null）
    val endPlace: LocalPlace? = null,       // 終わりにいた国とタイムゾーン
    val inferredMs: Long = 0,               // 位置が取れず前後を直線で結んだ区間の合計時間（推定の移動でなくても、トンネルなど一部だけのこともある）
    val mode: MovementMode? = null,         // 移動手段（移動のみ。ユーザーの修正を反映済み）
    val isModeCorrected: Boolean = false,   // ユーザーが移動手段を修正したか
    val vehicleKind: VehicleKind? = null,   // 「車/電車」の移動の乗り物（手で直したもの > Android Auto の接続 > 地図と照らし合わせて見分けたもの > 同じ区間の移動からの推定。どれもなければ null）
    val isVehicleKindCorrected: Boolean = false, // 乗り物（電車・車）をユーザーが手で直したか
    val isCarLinked: Boolean = false,       // Android Auto につながっていたので車とみなしたか（手で直していないときだけ）
    val vehicleEstimate: SectionEstimate? = null, // 乗り物を同じ区間の移動から推定したか（じかに確かめていないときだけ。[vehicleKind] は推定した乗り物）
    val routeVia: String? = null,           // 経由した道路・路線（例: 国道246号 → 首都高速3号渋谷線 経由）
    val rail: RailCheck? = null,            // 鉄道の路線と、「合っている」「修正する」と答えるための選択肢（鉄道に乗っていなさそうなら null）
    val routeUndecidedReason: String? = null, // 地図と照らし合わせても電車か車か決めきれなかったわけ（RouteEvidence.undecidedReason）
    val isImported: Boolean = false,        // 他のアプリ（Google タイムライン）から取り込んだ区間か
    val importedDetail: ImportedTripTypes.Detail? = null, // 取り込んだ移動の、移動手段より細かい種類（飛行機・バスなど。手で直したら null）
    val isPlaceChosen: Boolean = false,     // 滞在先の場所をユーザーが選んだか（false なら位置から自動で当てはめた）
    val isVisitCorrected: Boolean = false,  // ユーザーが滞在を直したか（分けた・つなげた・時刻や場所）
    val hasFormerStay: Boolean = false,     // ユーザーが移動の一部にした滞在を含むか（移動のみ。滞在に戻せる）
    val gapReason: String? = null,          // 記録なしの理由（分かれば。RecordingGaps）
    val steps: TripStepCount? = null,       // 移動の間に歩いた歩数（移動のみ。歩数を記録していて1歩以上のとき。TripSteps）
    val continued: ContinuedStay? = null,   // 前の日から・次の日へ続く滞在の、続き（日付の変わり目で切っていなければ null）
    val photos: List<LinkedPhoto> = emptyList(), // この区間に撮った・追加した写真（写真の設定がオンのとき）
    val notes: List<NoteEntity> = emptyList() // この区間に付けたメモ（Notes.attach。滞在をつなげると2つ以上になることがある）
) {
    enum class Kind { VISIT, TRIP, GAP }

    /** 測った点（線路に乗せる前の点。位置の記録の一覧・速度や高さのグラフに使う） */
    val measuredLocations: List<LocationEntity>
        get() = recordedLocations ?: locations

    val isVisit: Boolean get() = kind == Kind.VISIT

    /**
     * 飛行機での移動か（自動で見分けた・手で選んだ・取り込み元の種類）
     *
     * どれでもなくても、手段を直していない「車/電車」で、地上の乗り物では届かない速さなら飛行機とみなす（前の版の判定で保存した日）。
     */
    val isFlight: Boolean
        get() = kind == Kind.TRIP && (isFlightInferred || vehicleKind == VehicleKind.PLANE || importedDetail == ImportedTripTypes.Detail.AIRPLANE ||
            (mode == MovementMode.VEHICLE && vehicleKind == null && !isModeCorrected && Flights.isTooFast(averageSpeedKmh ?: 0.0, distanceMeters)))

    /** 船での移動か（自動で見分けた・手で選んだ・取り込み元の種類） */
    val isShip: Boolean
        get() = kind == Kind.TRIP && (isShipInferred || vehicleKind == VehicleKind.SHIP || importedDetail == ImportedTripTypes.Detail.SHIP)

    /** 飛行機か船での移動なら、その乗り物（空と海の上では位置が途切れやすく、地図の道路・線路とも照らし合わせない） */
    val carrier: VehicleKind?
        get() = if (isFlight) VehicleKind.PLANE else if (isShip) VehicleKind.SHIP else null

    /** 出た所と着いた所で時差があるか（時刻の差が、かかった時間と合わない） */
    val changesClock: Boolean
        get() = startPlace != null && endPlace != null && startPlace.offsetAt(startTime) != endPlace.offsetAt(endTime)

    /** 国や時差の違う所へ移ったか */
    val changesPlace: Boolean
        get() = startPlace?.differsFrom(endPlace, endTime) == true
    val isGap: Boolean get() = kind == Kind.GAP

    /** 滞在先の見た目の種類（一覧の色を決める） */
    /** 名前を付けるよう促すか（自宅・職場と推定できた場所は、そう表示できているので促さない） */
    val needsPlaceName: Boolean
        get() = placeId != null && !isPlaceNamed && placeCategory != PlaceEntity.CATEGORY_HOME && placeCategory != PlaceEntity.CATEGORY_WORK
    val placeLook: PlaceLook get() = PlaceLook.of(placeCategory, placeKind)

    /** 移動の表示名（推定した移動 > 取り込んだ細かい種類 > 手で直した・地図で見分けた乗り物 > 移動手段） */
    val tripTitle: String
        get() = inferenceLabel ?: importedDetail?.label ?: vehicleKind?.label ?: mode?.label ?: txt(R.string.trip_2)

    /** 前の日から続いている滞在か（[startTime] は日付の変わり目で、来た時刻ではない） */
    val continuesFromPreviousDay: Boolean get() = continued?.from != null

    /** 次の日へ続いている滞在か（[endTime] は日付の変わり目で、出た時刻ではない） */
    val continuesToNextDay: Boolean get() = continued?.to != null

    /** この日の中での長さ（次の日へ続くなら0時まで。[endTime] はその1ms前なので、そのままでは1分短くなる） */
    val dayDurationMs: Long get() = endTime - startTime + if (continuesToNextDay) 1 else 0

    // 期間（分）を計算する便利機能
    fun getDurationMinutes(): Long {
        return (endTime - startTime) / (1000 * 60)
    }
}

/** 終了時刻は滞在中に変わる。位置の配列や写真を保存状態に含めない。 */
internal val TimelineItem.visitKey: String get() = "$startTime:$placeId"

/**
 * [visitKey] の滞在を探す
 *
 * 初めての場所の滞在は、覚えたときにはまだ場所が決まっておらず、後から付くことがあるので、同じ時刻に始まる滞在を同じものとみなす。
 * 決まっていた場所が変わったとき（別の場所に直した・場所を削除した）は、取り違えないよう見つからないことにする。
 */
internal fun List<TimelineItem>.findVisit(key: String): TimelineItem? {
    val visits = filter { it.isVisit }
    return visits.firstOrNull { it.visitKey == key }
        ?: visits.singleOrNull { it.copy(placeId = null).visitKey == key }
}
