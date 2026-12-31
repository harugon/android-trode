package com.harugon.trode.ui.screens.settings

import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Flight
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.Storefront
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material.icons.filled.Train
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalUriHandler
import com.harugon.trode.BuildConfig
import com.harugon.trode.R
import com.harugon.trode.i18n.isJapaneseText
import com.harugon.trode.i18n.txt
import com.harugon.trode.timeline.PoiSource
import com.harugon.trode.ui.components.LocalMapSettings
import com.harugon.trode.update.AppUpdates

/**
 * 設定 → アプリについて（バージョン・アップデート・地図と施設データの出典）
 *
 * アップデートの欄は、配信サーバーの URL を渡してビルドしたとき（自動アップデートを入れたとき）だけ出す。
 *
 * 地図の出典は、実際に表示しているスタイル（ダークの切り替えを含む）に合わせる。
 */
@Composable
internal fun AboutSettingsScreen(
    onBack: (() -> Unit)?,
    section: SettingsSection? = null
) {
    val uriHandler = LocalUriHandler.current
    val appliedMap = LocalMapSettings.current
    val updatesAvailable = AppUpdates.isAvailable
    val start = when (section) {
        SettingsSection.UPDATE -> if (updatesAvailable) 1 else 0
        SettingsSection.CREDITS -> if (updatesAvailable) 3 else 1
        else -> 0
    }

    SettingsScaffold(
        SettingsCategory.ABOUT.title, onBack,
        listState = rememberLazyListState(start)
    ) {
        item {
            SettingsCard {
                SettingsInfoItem(
                    icon = Icons.Default.Info,
                    title = txt(R.string.version),
                    value = BuildConfig.VERSION_NAME
                )
                SettingsDivider()
                SettingsClickableItem(
                    icon = Icons.Default.Code,
                    title = txt(R.string.source_code),
                    subtitle = txt(R.string.open_on_github),
                    onClick = { uriHandler.openUri("https://github.com/harugon/android-trode") },
                    showChevron = false
                )
            }
        }
        if (updatesAvailable) {
            item { SettingsSectionHeader(txt(R.string.update)) }
            item { AppUpdates.SettingsContent() }
        }
        item { SettingsSectionHeader(txt(R.string.map_and_venue_data_sources)) }
        item {
            SettingsCard {
                SettingsClickableItem(
                    icon = Icons.Default.Map,
                    title = txt(R.string.map_and_venue_data),
                    subtitle = txt(R.string.map_venue_names, appliedMap.credit, PoiSource.OPEN_STREET_MAP.credit),
                    onClick = { uriHandler.openUri(PoiSource.OPEN_STREET_MAP.creditUrl) },
                    showChevron = false
                )
                SettingsDivider()
                SettingsClickableItem(
                    icon = Icons.Default.Storefront,
                    title = txt(R.string.venue_data_openpoi_api),
                    subtitle = txt(R.string.overture_maps_national_land_numerical, PoiSource.OPEN_POI.credit),
                    onClick = { uriHandler.openUri(PoiSource.OPEN_POI.creditUrl) },
                    showChevron = false
                )
                SettingsDivider()
                SettingsClickableItem(
                    icon = Icons.Default.Storefront,
                    title = txt(R.string.venue_data_wikipedia),
                    subtitle = txt(R.string.article_titles_and_coordinates_used_to, PoiSource.WIKIPEDIA.credit),
                    onClick = { uriHandler.openUri(PoiSource.WIKIPEDIA.creditUrl) },
                    showChevron = false
                )
                SettingsDivider()
                SettingsClickableItem(
                    icon = Icons.Default.Storefront,
                    title = txt(R.string.venue_data_fsq_os_places),
                    subtitle = txt(R.string.used_on_this_device, PoiSource.FSQ_OS_PLACES.credit),
                    onClick = { uriHandler.openUri(PoiSource.FSQ_OS_PLACES.creditUrl) },
                    showChevron = false
                )
                SettingsDivider()
                SettingsClickableItem(
                    icon = Icons.Default.Map,
                    title = txt(R.string.municipality_borders_in_japan_national),
                    subtitle = txt(R.string.based_on_mlit_national_land_numerical_2),
                    onClick = { uriHandler.openUri("https://nlftp.mlit.go.jp/ksj/") },
                    showChevron = false
                )
                SettingsDivider()
                SettingsClickableItem(
                    icon = Icons.Default.Map,
                    title = txt(R.string.country_borders_natural_earth),
                    subtitle = txt(R.string.made_with_natural_earth_public_domain),
                    onClick = { uriHandler.openUri("https://www.naturalearthdata.com") },
                    showChevron = false
                )
                SettingsDivider()
                SettingsClickableItem(
                    icon = Icons.Default.Map,
                    title = txt(R.string.area_borders),
                    subtitle = txt(R.string.made_with_area_borders),
                    onClick = { uriHandler.openUri("https://www.census.gov/geographies/mapping-files/time-series/geo/cartographic-boundary.html") },
                    showChevron = false
                )
                SettingsDivider()
                SettingsClickableItem(
                    icon = Icons.Default.Flight,
                    title = txt(R.string.airports_airportsdata),
                    subtitle = txt(R.string.airportsdata_mit),
                    onClick = { uriHandler.openUri("https://github.com/mborsetti/airportsdata") },
                    showChevron = false
                )
                SettingsDivider()
                SettingsClickableItem(
                    icon = Icons.Default.Train,
                    title = txt(R.string.railways_and_stations_in_japan_national),
                    subtitle = txt(R.string.based_on_mlit_national_land_numerical_3),
                    onClick = { uriHandler.openUri("https://nlftp.mlit.go.jp/ksj/gml/datalist/KsjTmplt-N02-2025.html") },
                    showChevron = false
                )
            }
        }
        if (isJapaneseText()) {
            item { SettingsSectionHeader(txt(R.string.ask_your_history)) }
            item {
                SettingsCard {
                    SettingsClickableItem(
                        icon = Icons.Default.AutoAwesome,
                        title = txt(R.string.gemini_nano_ml_kit),
                        subtitle = txt(R.string.on_device_ai_that_reads_your_questions),
                        onClick = { uriHandler.openUri("https://developers.google.com/ml-kit/genai-terms") },
                        showChevron = false
                    )
                }
            }
        }
        item { SettingsSectionHeader(txt(R.string.font)) }
        item {
            SettingsCard {
                SettingsClickableItem(
                    icon = Icons.Default.TextFields,
                    title = txt(R.string.font_for_large_numbers_google_sans_flex),
                    subtitle = txt(R.string.sil_open_font_license_1_1_only_numbers),
                    onClick = { uriHandler.openUri("https://openfontlicense.org") },
                    showChevron = false
                )
            }
        }
    }
}
