package com.harugon.trode.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/**
 * 利用状況（Firebase。Google アナリティクスなど）を送ってよいかを、いちばん最初に聞く
 *
 * 「送ってもよい」「送らない」は同じ見た目・同じ大きさにして、どちらかへ誘導しない。答えるまでは何も送らない。
 * 送る内容の説明を変えたら [com.harugon.trode.analytics.Analytics.VERSION] を上げて、聞き直す
 */
@Composable
fun AnalyticsConsentScreen(onAnswer: (Boolean) -> Unit) {
    var showPrivacy by rememberSaveable { mutableStateOf(false) }
    if (showPrivacy) {
        BackHandler { showPrivacy = false }
        PrivacyScreen { showPrivacy = false }
        return
    }
    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(modifier = Modifier.fillMaxSize().safeDrawingPadding().padding(24.dp)) {
            Column(
                modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Text("利用状況を送ってもよいですか？", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                Text(
                    "使いにくいところや、記録の途切れ・判定の間違いを見つけて直すために、アプリの使われ方を集めています。" +
                        "送り先は Google の Firebase（アナリティクスなど）で、開発者が見ます。送らなくても、すべての機能をそのまま使えます。",
                    style = MaterialTheme.typography.bodyLarge
                )
                Section(
                    "送るもの",
                    "・開いた画面と、使った機能の種類（検索、書き出し、バックアップなど）\n" +
                        "・初回の案内の、どの段階まで進んだか\n" +
                        "・記録が途切れた時間・直した移動・名前の付かなかった滞在の数の範囲（「1〜9」など）と、途切れた理由の種類\n" +
                        "・移動手段を直したときの、直す前の種類（歩行・走行・自転車・乗り物）\n" +
                        "・起動と画面の表示の速さ、施設名や画像を調べる公開サービスとの通信の速さと成否（サービスのホスト名まで）、CPU とメモリの使用量\n" +
                        "・アプリの起動と利用時間、アプリの版、機種、OS の版、言語、おおよその地域（IP アドレスから Google が推定します）\n" +
                        "・このアプリだけで使う、ランダムな ID"
                )
                Section(
                    "送らないもの",
                    "・位置、経路、場所の名前、住所、タイムライン\n" +
                        "・検索した言葉、質問、メモ、タグ、写真\n" +
                        "・広告用の ID（広告には使いません）"
                )
                Section(
                    "受け取るもの",
                    "・開発者からのお知らせ（アプリの中に表示します）\n" +
                        "・外部サービスへの問い合わせを止めるなど、不具合を抑えるための設定"
                )
                Text(
                    "答えるまでは何も送りません。あとから 設定 → プライバシー → 利用状況を送る で、いつでも変えられます。" +
                        "「クラッシュを送る」は別の設定で、ここでの答えでは変わりません。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                TextButton(onClick = { showPrivacy = true }) { Text("プライバシーポリシーを読む") }
            }
            Row(Modifier.fillMaxWidth().padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                FilledTonalButton(onClick = { onAnswer(false) }, modifier = Modifier.weight(1f).heightIn(min = 56.dp)) { Text("送らない") }
                FilledTonalButton(onClick = { onAnswer(true) }, modifier = Modifier.weight(1f).heightIn(min = 56.dp)) { Text("送ってもよい") }
            }
        }
    }
}

@Composable
private fun Section(title: String, body: String) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        Text(body, style = MaterialTheme.typography.bodyMedium)
    }
}
