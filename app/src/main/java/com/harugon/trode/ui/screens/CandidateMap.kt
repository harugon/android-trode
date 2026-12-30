package com.harugon.trode.ui.screens

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.harugon.trode.R
import com.harugon.trode.i18n.txt
import com.harugon.trode.timeline.GeoMath
import com.harugon.trode.ui.TimelineItem
import com.harugon.trode.ui.components.MapArea
import com.harugon.trode.ui.components.MapMarker
import com.harugon.trode.ui.components.MiniMapView
import com.harugon.trode.ui.theme.LocalActivityColors
import org.maplibre.android.geometry.LatLng

// 「滞在先を変更」の地図（滞在の位置と候補の位置関係を見せ、一覧の選択と連動させる）

/**
 * 地図に出す候補
 *
 * @property key 一覧の行と同じ印（地図で押すと、その行を選ぶ）
 * @property number 一覧の行に添えた番号（番号のない候補は null）
 */
internal data class PlacePin(val key: String, val name: String, val latitude: Double, val longitude: Double, val number: Int?, val category: String?)

/**
 * 地図に出すもの
 *
 * @property radiusMeters 滞在の位置の広がり
 * @property selected 一覧で選んでいる候補（[PlacePin.key]。地図に出ていないものを選んでいれば、どの印も目立たせない）
 */
internal class PlaceMapState(
    val latitude: Double,
    val longitude: Double,
    val radiusMeters: Double,
    val pins: List<PlacePin>,
    val selected: String?,
    val onSelect: (String) -> Unit
)

/** 候補の上に出す地図（JVM のテストでは地図を描けないので、差し替えられるようにする） */
internal typealias PlaceMap = @Composable (PlaceMapState, Modifier) -> Unit

internal val CandidateMap: PlaceMap = { state, modifier -> CandidateMapView(state, modifier) }

/** 滞在の位置の円の半径（測った位置のばらつき。小さすぎ・大きすぎると、候補との関係が見えない） */
internal fun stayRadius(item: TimelineItem): Double {
    val latitude = item.centerLatitude ?: return MIN_STAY_RADIUS_M
    val longitude = item.centerLongitude ?: return MIN_STAY_RADIUS_M
    val distances = item.locations.map { GeoMath.distance(latitude, longitude, it.latitude, it.longitude) }.sorted()
    return if (distances.isEmpty()) MIN_STAY_RADIUS_M else GeoMath.percentile(distances, 0.8).coerceIn(MIN_STAY_RADIUS_M, MAX_STAY_RADIUS_M)
}

private const val MIN_STAY_RADIUS_M = 30.0
private const val MAX_STAY_RADIUS_M = 150.0

@Composable
private fun CandidateMapView(state: PlaceMapState, modifier: Modifier) {
    val colors = LocalActivityColors.current
    val stay = colors.visitOnMap.toHex()
    val other = MaterialTheme.colorScheme.outline.toHex()
    val markers = remember(state.pins, state.selected, stay, other) {
        state.pins.map { pin ->
            MapMarker(
                LatLng(pin.latitude, pin.longitude), if (pin.key == state.selected) stay else other,
                id = pin.key, label = pin.name, kind = mapMarkerKind(pin.category), order = pin.number
            )
        }
    }
    MiniMapView(
        locations = emptyList(),
        modifier = modifier.semantics { contentDescription = txt(R.string.map_of_the_stay_and_candidates, state.pins.size) },
        showByDefault = true,
        showLoadButton = false,
        markers = markers,
        area = remember(state.latitude, state.longitude, state.radiusMeters, stay) {
            MapArea(LatLng(state.latitude, state.longitude), state.radiusMeters, stay)
        },
        showLabels = true,
        onMarkerClick = state.onSelect,
        // 候補を選んだら、地図を動かしたあとでも、滞在の位置と候補がどちらも見えるように寄せ直す
        fitKey = state.selected
    )
}
