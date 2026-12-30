package com.harugon.trode.ui.screens.settings

import com.harugon.trode.BuildConfig
import com.harugon.trode.ui.navigation.Routes
import com.harugon.trode.ui.screens.settings.SettingsCategory.*
import java.text.Normalizer

/** 検索から開くときだけ、目的の見出しまで移動する。入力内容はルートに含めない。 */
internal enum class SettingsSection(val category: SettingsCategory) {
    THEME(DISPLAY), MAP_LANGUAGE(DISPLAY), PHOTOS(DISPLAY), POI(PLACES), TRIP(PLACES), WEBHOOK_OPTIONS(WEBHOOK),
    CRASHES(QUALITY), EVENTS(QUALITY), ACCURACY(ADVANCED), STAY(ADVANCED), UPDATE(ABOUT), CREDITS(ABOUT);

    val route = "${category.route}/$name"
}

internal data class SettingsResult(
    val title: String,
    val category: SettingsCategory,
    val aliases: String = "",
    val destination: String = category.route
) {
    constructor(title: String, section: SettingsSection, aliases: String) :
        this(title, section.category, aliases, section.route)
}

private const val ANALYTICS_TITLE = "利用状況を送る"

private val settingsIndex = listOf(
    SettingsResult("記録の権限とバッテリー", RECORDING, "GPS 電池 位置情報 最適化 省電力 身体活動 バックグラウンド 常に許可", Routes.ONBOARDING),
    SettingsResult("Wi-Fi で店と滞在を見分ける", RECORDING, "wifi 判定 記録を消す ワイファイ 無線 アクセスポイント ビル 地下街 店"),
    SettingsResult("画面の明るさ", SettingsSection.THEME, "テーマ ダークモード ライトモード 外観"),
    SettingsResult("壁紙の色を使う", DISPLAY, "カラー 配色 ダイナミックカラー"),
    SettingsResult("地図のスタイル", DISPLAY, "Mapbox トークン アクセスキー 国土地理院 ダーク 地図の色", SettingsCategory.MAP_STYLE_ROUTE),
    SettingsResult("地図の表示言語", SettingsSection.MAP_LANGUAGE, "地名 日本語 現地語 英語 端末の言語"),
    SettingsResult("写真をタイムラインに表示", SettingsSection.PHOTOS, "フォト 画像 アルバム"),
    SettingsResult("自宅・職場", PLACES, "家 勤務先 会社"),
    SettingsResult("施設名の自動取得と検索先", SettingsSection.POI, "POI OpenStreetMap OpenPOI FSQ Foursquare 端末内 店 駅"),
    SettingsResult("施設データのダウンロード", REGIONS, "FSQ Foursquare 国 地域 日本 端末内 取り込み SQLite 容量 店 駅 OpenStreetMap"),
    SettingsResult("電車・車の自動判別", SettingsSection.TRIP, "路線 道路 経由 経路 乗り物 結果を消す"),
    SettingsResult("通知の設定", NOTIFICATIONS, "警告 ロック画面"),
    SettingsResult("ウィジェットに場所の名前を出す", NOTIFICATIONS, "ホーム画面"),
    SettingsResult("バックアップと復元", DATA, "自動 保存 復旧 機種変更", Routes.BACKUP),
    SettingsResult("Google タイムラインを取り込む", DATA, "インポート 移行 読み込み ロケーション履歴 マップ 過去 Timeline.json", Routes.IMPORT),
    SettingsResult("編集の履歴", DATA, "修正 取り消し 元に戻す", Routes.EDIT_HISTORY),
    SettingsResult("データをエクスポート", DATA, "出力 書き出し 期間指定 GPX CSV JSON", Routes.EXPORT),
    SettingsResult("データの削除", DATA, "消去 全件 すべて 消す", SettingsCategory.DELETE_ROUTE),
    SettingsResult("Webhook で送信", WEBHOOK, "自動送信 サーバー"),
    SettingsResult("Webhook の送信設定と履歴", SettingsSection.WEBHOOK_OPTIONS, "URL 署名 シークレット 送信先 頻度 テスト送信 再送 詳しさ"),
    SettingsResult("権限と外部への送信", PRIVACY, "位置情報 身体活動 写真 アクセス許可"),
    SettingsResult(ANALYTICS_TITLE, PRIVACY, "アナリティクス 計測 Google Firebase 速度 お知らせ 解析 同意"),
    SettingsResult("プライバシーポリシー", PRIVACY, "個人情報", Routes.PRIVACY),
    SettingsResult("記録の確認", QUALITY, "記録の品質 誤判定 確認候補 品質チェック 未確認 確認済み 保留 合っている 修正 正しい 正しくない", Routes.quality()),
    SettingsResult("記録の問題", QUALITY, "記録漏れ 途切れ 空白 測位 精度 急変", Routes.recordProblems()),
    SettingsResult("電池の減り方", QUALITY, "バッテリー 消費"),
    SettingsResult("電池の制限と省電力", QUALITY, "バッテリー 省電力モード スリープ Doze 制限"),
    SettingsResult("クラッシュログ", SettingsSection.CRASHES, "異常終了 不具合 送信 Crashlytics Firebase ANR 応答なし"),
    SettingsResult("記録の途切れも送る", SettingsSection.CRASHES, "Crashlytics 診断 送信 停止 原因"),
    SettingsResult("記録の出来事", SettingsSection.EVENTS, "開始 停止 再起動 ログ"),
    SettingsResult("精度フィルター", SettingsSection.ACCURACY, "GPS 誤差 測位"),
    SettingsResult("滞在とみなす時間", SettingsSection.STAY, "判定 滞在時間"),
    SettingsResult("経路のなめらか補正", ADVANCED, "GPS スムージング"),
    SettingsResult("過去の日にも適用", ADVANCED, "再計算 再判定 タイムライン"),
    SettingsResult("技術診断", ADVANCED, "歩数 速度 精度 比較 記録制御 ログ 衛星 GNSS 電波 高さ 標高 気圧 Wi-Fi", Routes.DIAGNOSTICS),
    SettingsResult("バージョン", ABOUT, "version"),
    SettingsResult("アップデート", SettingsSection.UPDATE, "自動更新 アプリ更新 インストール"),
    SettingsResult("ソースコード", ABOUT, "GitHub リポジトリ"),
    SettingsResult("地図・施設データの出典", SettingsSection.CREDITS, "ライセンス 著作権 Wikipedia 国土数値情報 鉄道 市区町村")
)

private fun normalized(text: String) = Normalizer.normalize(text, Normalizer.Form.NFKC).lowercase()

internal fun matchesRecordingToggle(query: String): Boolean {
    val text = normalized(query).trim()
    return "位置情報の記録".contains(text) || text in listOf("開始", "停止", "記録を止める", "記録を開始", "記録を停止", "記録停止")
}

internal fun searchSettings(
    query: String,
    dropboxAvailable: Boolean = BuildConfig.DROPBOX_APP_KEY.isNotEmpty(),
    analyticsAvailable: Boolean = BuildConfig.FIREBASE_AVAILABLE,
    updatesAvailable: Boolean = false
): List<SettingsResult> {
    val text = normalized(query).trim()
    if (text.isEmpty()) return emptyList()
    val words = text.split(Regex("\\s+"))
    val categories = SettingsCategory.entries.filter { text in it.title }.map { SettingsResult(it.title, it) }
    return (settingsIndex + categories).filter { result ->
        if (result.destination == SettingsSection.UPDATE.route && !updatesAvailable) return@filter false
        if (result.title == ANALYTICS_TITLE && !analyticsAvailable) return@filter false
        val extra = if (dropboxAvailable && result.destination == Routes.BACKUP) " Dropbox ドロップボックス" else ""
        val terms = normalized(result.title + " " + result.aliases + extra)
        words.all { it in terms || it in result.category.title } && words.any { it in terms }
    }.sortedByDescending { text in normalized(it.title) }
}
