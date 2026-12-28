package com.harugon.trode.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.harugon.trode.ui.components.ReadableLazyColumn

/**
 * プライバシーポリシー（docs/privacy-policy.md と同じ内容。変えるときは両方を直す）
 */
object PrivacyPolicy {

    const val UPDATED = "2026年12月28日"

    val sections: List<Pair<String, String>> = listOf(
        "このアプリについて" to
                "Trode（以下「このアプリ」）は、行った場所と移動を自動で記録し、日々のタイムラインにするアプリです。" +
                "広告は入っていません。利用状況は、最初の画面で同意したときだけ送ります（下の「外に送るもの」）。運営者がアカウントを作ったり、位置やタイムラインを集めたりすることはありません。",
        "端末の中に保存するもの" to
                "・位置（緯度・経度・精度・速度・高さ・測位に使った衛星の数と電波の強さなど）と、歩く・乗り物に乗るなどの動き（身体活動）\n" +
                "・そこから作った滞在・移動・場所（名前・住所・施設名・自宅や職場の推定）\n" +
                "・あなたの修正（滞在・移動手段・場所の名前、編集の履歴）\n" +
                "・訪問・移動・日・場所に書いたメモとタグ（バックアップには入ります。外部連携・書き出し・不具合の報告には入れません）\n" +
                "・確認済みの印（「正しい」「正しくない」とした滞在・移動・候補と、まとめて確認した日。「正しい」「正しくない」は、次からの場所の選び方に、端末の中で使います。種類・時刻の範囲・場所・移動手段で残します。バックアップには入り、外部連携・書き出しには入れません）\n" +
                "・乗った鉄道の確認（「この路線で正しい」「正しくない」「鉄道ではない」と答えたもの。次からの路線の選び方に、端末の中で使います。乗った路線は、アプリに同梱した線路のデータと端末の中で照らし合わせ、外へ送りません）\n" +
                "・「履歴に聞く」の説明を読んだこと（聞いた質問は保存しません。画面を閉じると消えます）\n" +
                "・取り込んだ Google タイムラインの滞在・移動・経路（取り込んだときだけ。ファイルは端末の中で読み、ファイルそのものは残しません。設定 → バックアップとデータ →「タイムラインを取り込む」からまとめて消せます）\n" +
                "・写真を表示する設定にしたときの、写真の紐付けの修正（写真そのものは取り込みません）\n" +
                "・この端末の歩数センサーの値（移動の詳細に歩数を出すため。設定でオフにできます。接続したウォッチ・歩数計や、ヘルスケアのアプリの歩数は読みません）\n" +
                "・この端末の気圧センサーの値（記録中だけ。高さの変化を確かめ、上の階の店と下での待ち時間などを見分けるため）\n" +
                "・この端末が Android Auto で車につながっていた時間（記録中だけ。移動が車だったことを見分けるため。どの車かは分からず、残しません。外部連携・書き出しには入れません）\n" +
                "・滞在中に見えた Wi-Fi のアクセスポイントの番号・電波の強さ・周波数と、つないだ Wi-Fi の番号・周波数・つながった時刻・切れた時刻（設定でオフにできます。同じ建物の店を見分け、位置の誤差で滞在が分かれるのを防ぐため。名前（SSID）は残しません。設定 → 記録とセンサー で消せます。バックアップ・機種変更の転送には入りません）\n" +
                "・診断情報（記録の開始と停止、端末の起動、アプリの終了の理由、電池残量、電池まわりの状態（省電力モード・システムによるアプリの制限・スリープ）、クラッシュログ）\n" +
                "・アプリに同梱または設定から取り込んだ FSQ OS Places のデータ（Foursquare が公開している施設の名前と座標。施設名を端末の中で探すのに使い、探した座標は外へ送りません。バックアップには入りません）\n" +
                "・利用状況を送ってよいかの答えと、同意したときの計測用の ID・まだ送っていない利用状況（バックアップ・機種変更の転送には入りません）。同意している間に Firebase から受け取ったお知らせと設定（バックアップには入りませんが、機種変更の転送には入ることがあります）\n" +
                "・Webhook の送信履歴（直近10件の時刻・種類・成否。送信先URLを変更すると消えます）\n" +
                "これらは端末の中にだけ保存し、次の「外に送るもの」を除いて、外へは送りません。",
        "外に送るもの" to
                "・地図の表示: 表示している範囲の地図の画像を、国土地理院、または設定した場合は Mapbox から読み込みます\n" +
                "・住所: 滞在した場所の住所を、Android の住所変換（Google のサービス）で調べます。取り込んだだけの場所は、取り込みの画面か場所の詳細で「住所を調べる」を押したときだけ調べます\n" +
                "・位置と身体活動の取得: Google Play 開発者サービスの位置情報・行動認識を使います\n" +
                "・OpenStreetMap（Overpass API）の送り先: ふだんは FOSSGIS（ドイツ）の公開サーバーに送ります。そこが混雑などで使えないときだけ、" +
                "同じ仕組みの予備の公開サーバー（オーストリアの Private.coffee、日本の OSMF Japan）に送り直します\n" +
                "・施設名（検索先を OpenPOI API か OpenStreetMap に変えたときだけ）: 滞在した場所の座標を、選んだ OpenPOI API または OpenStreetMap（Overpass API）に送り、近くの店や駅の名前を調べます。初期値の FSQ OS Places は端末の中で探し、座標を送りません。" +
                "自宅と推定した場所と、夜に長く過ごした場所の座標は送りません\n" +
                "・電車か車かと経由（設定でオンにしたときだけ。初期値はオフ）: 画面で開いた日の「車/電車」の移動について、経路から約150mおきに選んだ点を OpenStreetMap（Overpass API）に送り、" +
                "近くの線路と道路を調べます。移動の始まりと終わりから400m以内の点と、時刻は送りません。送った点はあとから取り消せません。" +
                "電車の経路を線路に沿わせる計算は、返ってきた線路の形を使って端末の中で行い、そのために追加で送るものはありません。" +
                "同じ場所から同じ場所への移動は、手直しや前に調べた結果から端末の中で推定し、根拠がそろっていて、最近も確かめた区間は送りません\n" +
                "・施設名の候補: 場所の編集画面の「近くの施設」で、その場所の座標と選んだ範囲を、画面で選んだ OpenPOI API・Wikipedia・OpenStreetMap（Overpass API）に送ります（FSQ OS Places は端末の中で探し、送りません）。" +
                "自動取得で施設名が付いた場所は画面を開いたとき、それ以外は「近くの施設を探す」を押したときだけ送ります\n" +
                "・履歴に聞く（初めて開いたときの説明で「OK」を押したときだけ）: 機種・アプリ・処理にかかった時間・文字の量などの利用状況の統計が、Google（ML Kit）に送られます。" +
                "質問の文と、合う場所が見つからないときの場所の名前・種類は端末の中の Gemini Nano が読み、質問の文・記録・答えは送りません。Gemini Nano が端末にないときは、「ダウンロード」を押すと Google から受け取ります\n" +
                "・施設名の手動検索: 場所の編集画面で「Open Placesで検索」の検索を押したときだけ、その場所の中心の座標と選んだカテゴリを Open Places API に送ります\n" +
                "・場所の画像: 有名な施設とチェーン店のブランドの Wikidata の ID を Wikidata・Wikimedia Commons に送り、写真やロゴを読み込みます。" +
                "場所タブでは、訪れた市区町村の名前（例: 岐阜市）を日本語版 Wikipedia に送り、その市区町村の画像を読み込みます（どちらも座標は送りません）\n" +
                "・外部連携（設定したときだけ）: あなたが指定した送信先（Webhook）に、日ごとのタイムライン・場所の一覧・記録の状態を送ります。取り込んだだけの場所は、「過去の記録を送る」を押したときだけ一覧に入れます\n" +
                "・Dropbox への自動バックアップ（つないだときだけ）: あなたの Dropbox のアプリ専用のフォルダに、選んだもの（フルバックアップ・日ごとのタイムラインの JSON）を送ります\n" +
                "・アプリ内の更新（google-services.json を入れて作った配布版だけ）: 更新の確認とダウンロードの通信を Firebase App Distribution に送ります。" +
                "テスターとして Google アカウントでサインインすることがあります。位置・場所・タイムラインは送らず、利用状況の計測への同意とは別です\n" +
                "・不具合の報告（あなたが作って送ったときだけ）: 選んだ期間の記録（位置・場所・手直し・確認済みの印・乗った鉄道の確認・Android Auto につながっていた時間を含む DB・タイムラインの JSON・滞在の判定の理由・滞在中の Wi-Fi の似かたの数値・つながった回数と切れた回数。アクセスポイントの番号は入れません）、判定と表示の設定、端末と記録の状態、" +
                "クラッシュログ、アプリのログのうち選んだものを1つの zip にまとめ、あなたが選んだメールなどで送ります。アプリが勝手に送ることはありません\n" +
                "・利用状況の計測（最初の画面で同意したときだけ）: 開いた画面と使った機能の種類・成否、初回の案内の進み具合、記録が途切れた時間・直した移動・名前の付かなかった滞在の数の範囲と途切れた理由の種類、直す前の移動手段の種類、起動と画面の表示の速さ、施設名や画像を調べる公開サービスとの通信の速さと成否（サービスのホスト名まで）、CPU とメモリの使用量、起動と利用時間、アプリの版・機種・OS の版・言語、おおよその地域（IP アドレスから Google が推定）、このアプリだけで使うランダムな ID を、Firebase（Google アナリティクス・Performance Monitoring など）に送ります。同意している間は、開発者からのお知らせと、不具合を抑えるための設定（外部サービスへの問い合わせを止めるなど）を Firebase から受け取ります。" +
                "位置・場所の名前・住所・タイムライン・検索した言葉・質問・メモは送らず、広告には使いません。答えるまで・断ったあとは送りません。設定 → プライバシー →「利用状況を送る」でいつでもやめられ、" +
                "やめると未送信の分と計測用の ID を端末から消します（すでに送った分は消えません）\n" +
                "・クラッシュの送信（同意したときだけ）: アプリが異常終了したり応答しなくなったりしたときに、エラーの内容と、" +
                "そのときの電池まわりの状態（省電力モード・システムによるアプリの制限・スリープ）、アプリの版・機種・OS の版、このアプリだけで使うランダムな ID を Firebase Crashlytics（Google）に送ります。" +
                "利用状況の計測にも同意していれば、直前に開いた画面と使った機能の種類も添えます。" +
                "位置・場所・タイムラインは送らず、エラーの文面にまぎれた座標・URL・トークンも消してから送ります\n" +
                "・記録の途切れの診断（クラッシュの送信に加えて同意したときだけ）: 記録が30分以上途切れたとき（記録を止めていたとき・アプリの更新を除く）に、" +
                "途切れの理由・長さ・始まりの電池まわりの状態と、前後の記録の出来事（記録の開始と停止、端末の起動、アプリの終了の理由、" +
                "記録を止める設定、省電力モードとスリープの切り替え）とその時刻を Firebase Crashlytics（Google）に送ります。異常終了のときも直前の記録の出来事を添えます。" +
                "位置・場所・タイムラインは送らず、同意する前の途切れも送りません",
        "権限の使い道" to
                "・位置情報（常に許可を含む）: 記録のため。端末の再起動後に記録を再開するために「常に許可」が要ります\n" +
                "・身体活動: 歩く・乗り物に乗るなどの判定と、（設定でオフにしていなければ）この端末の歩数センサーを読むため\n" +
                "・Wi-Fi の状態の読み取りとスキャン（設定でオフにできます）: 滞在中に見えたアクセスポイントと、つないだ Wi-Fi の変化を記録し、場所の判定に使うため\n" +
                "・通知: 記録中の表示と、記録が途切れそうなときのお知らせのため\n" +
                "・写真（設定でオンのときだけ）: 撮影時刻でタイムラインに写真を並べるため。写真の位置情報は読みません\n" +
                "・アプリのインストール（アプリ内の更新を入れた配布版だけ）: このアプリの新しい版を入れるため。ほかのアプリは入れません",
        "バックアップ" to
                "「バックアップと復元」で作るファイルには、記録と設定が入ります（Webhook の送信先とシークレット、Mapbox のトークンは入りません）。" +
                "保存先はあなたが選び、このアプリが勝手に外へ送ることはありません。" +
                "Dropbox につないだときは、あなたの Dropbox のアプリ専用のフォルダ（アプリ/Trode）にだけ送ります（ほかのファイルは見ません）。" +
                "Dropbox の認可の情報は端末の中だけに置きます。Android のクラウドへのバックアップには何も入りません。機種変更の転送（端末どうしで移す方法）では、記録と設定が新しい端末へ移ります（Webhook の送信先とシークレット、Mapbox のトークン、Dropbox の認可の情報、自動バックアップの保存先、Wi-Fi の記録、利用状況とクラッシュを送る同意は移りません）。",
        "削除" to
                "記録は、場所ごと（場所の詳細画面）、" +
                "すべて（設定 → バックアップとデータ → データの削除 →「端末内の記録をすべて削除」）のいずれでも消せます。アプリをアンインストールすると、端末の中の記録はすべて消えます。" +
                "外部連携や Dropbox にすでに送ったデータは、送信先からは消えません（Dropbox のものは Dropbox で消せます）。",
        "お問い合わせ" to
                "このアプリの不具合・ご質問は、配布しているリポジトリ（GitHub）の Issue からお知らせください。",
        "改定" to
                "内容を変えるときは、アプリとリポジトリのこの文書を更新します。最終更新: $UPDATED"
    )
}

/**
 * プライバシーポリシーの画面
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PrivacyScreen(onBack: () -> Unit) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("プライバシーポリシー") },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "戻る") }
                }
            )
        }
    ) { padding ->
        ReadableLazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            items(PrivacyPolicy.sections) { (heading, body) ->
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(heading, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(body, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}
