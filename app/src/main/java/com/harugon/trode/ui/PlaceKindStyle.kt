package com.harugon.trode.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountBalance
import androidx.compose.material.icons.filled.FitnessCenter
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Hotel
import androidx.compose.material.icons.filled.LocalGasStation
import androidx.compose.material.icons.filled.LocalHospital
import androidx.compose.material.icons.filled.Park
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Restaurant
import androidx.compose.material.icons.filled.School
import androidx.compose.material.icons.filled.ShoppingBag
import androidx.compose.material.icons.filled.Train
import androidx.compose.material.icons.filled.Work
import androidx.compose.ui.graphics.vector.ImageVector
import com.harugon.trode.R
import com.harugon.trode.data.local.PlaceEntity
import com.harugon.trode.i18n.txt
import com.harugon.trode.timeline.FsqOsPlaces
import com.harugon.trode.timeline.OpenPlacesApi
import com.harugon.trode.timeline.PlaceKind
import com.harugon.trode.timeline.PlaceKinds
import com.harugon.trode.timeline.PoiSource

/**
 * 場所の見た目の種類（自宅・職場・施設の種類）。場所の一覧・検索・統計で、同じ絵と同じ色を使う
 *
 * 色は [com.harugon.trode.ui.theme.ActivityColors.place] が配る。
 */
enum class PlaceLook(val icon: ImageVector) {
    HOME(Icons.Default.Home),
    WORK(Icons.Default.Work),
    FOOD(Icons.Default.Restaurant),
    SHOPPING(Icons.Default.ShoppingBag),
    TRANSIT(Icons.Default.Train),

    /** ガソリンスタンド（色は交通と同じで、絵だけを変える） */
    FUEL(Icons.Default.LocalGasStation),
    LEARNING(Icons.Default.School),
    MEDICAL(Icons.Default.LocalHospital),
    SPORTS(Icons.Default.FitnessCenter),
    OUTING(Icons.Default.Park),
    LODGING(Icons.Default.Hotel),
    PUBLIC(Icons.Default.AccountBalance),

    /** 種類の分からない場所 */
    PLACE(Icons.Default.Place);

    companion object {
        /** 種別（自宅・職場）を先に見て、なければ施設の種類で決める（[fuelStation] は交通のうちのガソリンスタンド） */
        fun of(category: String?, kind: PlaceKind?, fuelStation: Boolean = false): PlaceLook = when (category) {
            PlaceEntity.CATEGORY_HOME -> HOME
            PlaceEntity.CATEGORY_WORK -> WORK
            else -> if (fuelStation && kind == PlaceKind.TRANSIT) FUEL else kind?.look ?: PLACE
        }

        fun of(place: PlaceEntity?): PlaceLook =
            of(place?.effectiveCategory, place?.let(PlaceKinds::of), place?.let(PlaceKinds::isFuelStation) ?: false)
    }
}

/** 施設の種類の見た目 */
val PlaceKind.look: PlaceLook
    get() = when (this) {
        PlaceKind.FOOD -> PlaceLook.FOOD
        PlaceKind.SHOPPING -> PlaceLook.SHOPPING
        PlaceKind.TRANSIT -> PlaceLook.TRANSIT
        PlaceKind.LEARNING -> PlaceLook.LEARNING
        PlaceKind.MEDICAL -> PlaceLook.MEDICAL
        PlaceKind.SPORTS -> PlaceLook.SPORTS
        PlaceKind.OUTING -> PlaceLook.OUTING
        PlaceKind.LODGING -> PlaceLook.LODGING
        PlaceKind.PUBLIC -> PlaceLook.PUBLIC
    }

/** 場所の種類のアイコン */
val PlaceKind.icon: ImageVector get() = look.icon

/** 場所のアイコン（自宅・職場 > 場所の種類 > ピン） */
fun placeIcon(place: PlaceEntity?): ImageVector = PlaceLook.of(place).icon

/**
 * 種類の細かい言い方（自分で付けた名前から分かればそれを、なければ施設の種類の名前。例: カフェ）
 *
 * 検索先の大分類までしか分からなければ null（「駅・交通」に「旅行・交通」を重ねても、同じことの言い換えにしかならない）。
 */
private fun kindDetail(place: PlaceEntity): String? =
    PlaceKinds.ownNameLabel(place) ?: PlaceKinds.typeOf(place)?.let(PoiSource::typeLabel)?.takeIf { it != txt(R.string.venue) && it !in COARSE_LABELS }

/** 検索先の大分類の名前 */
private val COARSE_LABELS: Set<String> = FsqOsPlaces.TOP_LABELS.values.toSet() + OpenPlacesApi.TOP_CATEGORIES.map { it.label }

/**
 * 場所の種類の文言（例: 飲食・カフェ。施設の種類の名前が種類と同じなら種類だけ。種類が分からなければ null）
 *
 * ガソリンスタンドは、「駅・交通」を付けると駅のように読めるので、それだけを書く。
 */
fun placeKindText(place: PlaceEntity): String? {
    val kind = PlaceKinds.of(place) ?: return null
    if (PlaceKinds.isFuelStation(place)) kindDetail(place)?.let { return it }
    return listOfNotNull(kind.label, kindDetail(place)?.takeIf { it != kind.label }).joinToString(txt(R.string.dot_separator))
}

/**
 * タイムラインの滞在に付けるラベル（例: カフェ・職場。細かい種類が分からなければ「飲食」。種類が分からなければ null）
 *
 * 名前と同じ言葉（名前が「自宅」の自宅など）は、繰り返さない。
 */
fun placeLabel(place: PlaceEntity): String? =
    (PlaceEntity.categoryLabel(place.effectiveCategory) ?: PlaceKinds.of(place)?.let { kindDetail(place) ?: it.label })
        ?.takeIf { it != place.displayName }
