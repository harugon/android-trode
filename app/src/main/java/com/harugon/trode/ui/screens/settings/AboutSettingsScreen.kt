package com.harugon.trode.ui.screens.settings

import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.Storefront
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material.icons.filled.Train
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import com.harugon.trode.BuildConfig
import com.harugon.trode.timeline.PoiSource
import com.harugon.trode.ui.components.LocalMapSettings
import com.harugon.trode.update.AppUpdates
import com.harugon.trode.update.UpdateCheckResult
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.launch

/**
 * 設定 → アプリについて（バージョン・更新の確認・地図と施設データの出典）
 *
 * 更新の確認は、google-services.json を入れて作った配布版だけ出す。
 *
 * 地図の出典は、実際に表示しているスタイル（ダークの切り替えを含む）に合わせる。
 */
@Composable
internal fun AboutSettingsScreen(
    onBack: (() -> Unit)?,
    section: SettingsSection? = null
) {
    val uriHandler = LocalUriHandler.current
    val appliedMap = LocalMapSettings.current.effective
    val context = LocalContext.current
    val updates = remember {
        EntryPointAccessors.fromApplication(context.applicationContext, AppUpdatesEntryPoint::class.java).appUpdates()
    }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val start = when (section) {
        SettingsSection.UPDATE -> 0
        SettingsSection.CREDITS -> if (updates.available) 2 else 1
        else -> 0
    }

    SettingsScaffold(
        SettingsCategory.ABOUT.title, onBack, snackbar,
        listState = rememberLazyListState(start)
    ) {
        item {
            SettingsCard {
                SettingsInfoItem(
                    icon = Icons.Default.Info,
                    title = "バージョン",
                    value = BuildConfig.VERSION_NAME
                )
                SettingsDivider()
                SettingsClickableItem(
                    icon = Icons.Default.Code,
                    title = "ソースコード",
                    subtitle = "GitHub で開く",
                    onClick = { uriHandler.openUri("https://github.com/harugon/android-trode") },
                    showChevron = false
                )
                if (updates.available) {
                    SettingsDivider()
                    SettingsClickableItem(
                        icon = Icons.Default.SystemUpdate,
                        title = "更新を確認",
                        subtitle = "Firebase App Distribution の新しい版があるか確かめる",
                        onClick = {
                            updates.checkNow { result ->
                                val message = when (result) {
                                    UpdateCheckResult.UP_TO_DATE -> "新しい版はありません"
                                    UpdateCheckResult.STARTED -> "更新を始めます"
                                    UpdateCheckResult.CANCELED -> "更新をやめました"
                                    UpdateCheckResult.FAILED -> "更新を確認できませんでした"
                                    UpdateCheckResult.UNAVAILABLE -> "このビルドでは更新を確認できません"
                                }
                                scope.launch { snackbar.showSnackbar(message) }
                            }
                        },
                        showChevron = false
                    )
                }
            }
        }
        item { SettingsSectionHeader("地図・施設データの出典") }
        item {
            SettingsCard {
                SettingsClickableItem(
                    icon = Icons.Default.Map,
                    title = "地図・施設データ",
                    subtitle = "地図: ${appliedMap.credit} ／ 施設名: ${PoiSource.OPEN_STREET_MAP.credit}",
                    onClick = { uriHandler.openUri(PoiSource.OPEN_STREET_MAP.creditUrl) },
                    showChevron = false
                )
                SettingsDivider()
                SettingsClickableItem(
                    icon = Icons.Default.Storefront,
                    title = "施設データ（OpenPOI API）",
                    subtitle = "${PoiSource.OPEN_POI.credit}（Overture Maps・国土数値情報など。出典とライセンスの一覧）",
                    onClick = { uriHandler.openUri(PoiSource.OPEN_POI.creditUrl) },
                    showChevron = false
                )
                SettingsDivider()
                SettingsClickableItem(
                    icon = Icons.Default.Storefront,
                    title = "施設データ（Wikipedia）",
                    subtitle = "${PoiSource.WIKIPEDIA.credit}（編集画面でランドマークを探すときに使う記事の題名と座標）",
                    onClick = { uriHandler.openUri(PoiSource.WIKIPEDIA.creditUrl) },
                    showChevron = false
                )
                SettingsDivider()
                SettingsClickableItem(
                    icon = Icons.Default.Storefront,
                    title = "施設データ（FSQ OS Places）",
                    subtitle = "${PoiSource.FSQ_OS_PLACES.credit}（端末の中で使う）",
                    onClick = { uriHandler.openUri(PoiSource.FSQ_OS_PLACES.creditUrl) },
                    showChevron = false
                )
                SettingsDivider()
                SettingsClickableItem(
                    icon = Icons.Default.Map,
                    title = "市区町村の境界（国土数値情報）",
                    subtitle = "国土交通省「国土数値情報（行政区域データ）」を加工（端末の中で使う）",
                    onClick = { uriHandler.openUri("https://nlftp.mlit.go.jp/ksj/") },
                    showChevron = false
                )
                SettingsDivider()
                SettingsClickableItem(
                    icon = Icons.Default.Train,
                    title = "鉄道の線路と駅（国土数値情報）",
                    subtitle = "国土交通省「国土数値情報（鉄道データ）」（CC BY 4.0）を加工（端末の中で使う）",
                    onClick = { uriHandler.openUri("https://nlftp.mlit.go.jp/ksj/gml/datalist/KsjTmplt-N02-2025.html") },
                    showChevron = false
                )
            }
        }
        item { SettingsSectionHeader("履歴に聞く") }
        item {
            SettingsCard {
                SettingsClickableItem(
                    icon = Icons.Default.AutoAwesome,
                    title = "Gemini Nano（ML Kit）",
                    subtitle = "質問の文を読む、端末の中のAI。Googleの利用規約",
                    onClick = { uriHandler.openUri("https://developers.google.com/ml-kit/genai-terms") },
                    showChevron = false
                )
            }
        }
        item { SettingsSectionHeader("書体") }
        item {
            SettingsCard {
                SettingsClickableItem(
                    icon = Icons.Default.TextFields,
                    title = "大きな数字の書体（Google Sans Flex）",
                    subtitle = "SIL Open Font License 1.1（数字と英字だけを切り出して同梱）",
                    onClick = { uriHandler.openUri("https://openfontlicense.org") },
                    showChevron = false
                )
            }
        }
    }
}

@EntryPoint
@InstallIn(SingletonComponent::class)
internal interface AppUpdatesEntryPoint {
    fun appUpdates(): AppUpdates
}
