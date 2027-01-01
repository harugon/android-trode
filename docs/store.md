# Google Play の掲載

掲載の文章と画像は `fastlane/metadata/android/` に、fastlane（supply）の形で置く。Play Console に手で入れるときも、同じファイルを使う。

| Play Console の項目 | ファイル（`ja-JP`。英語は `en-US`） |
|---|---|
| アプリ名（30文字まで） | `title.txt` |
| 簡単な説明（80文字まで） | `short_description.txt` |
| 詳しい説明（4000文字まで） | `full_description.txt` |
| 最新情報（500文字まで） | `changelogs/default.txt` |
| アプリのアイコン（512×512） | `images/icon.png` |
| フィーチャー グラフィック（1024×500） | `images/featureGraphic.png` |
| 携帯電話のスクリーンショット（すすめられている大きさは 1080×1920 以上の 9:16） | 置かない。下の「スクリーンショット」で撮る |

カテゴリは「旅行＆地域」、連絡先と、プライバシーポリシーの URL（`docs/privacy-policy.md` を公開したページ。英語は `docs/privacy-policy.en.md`）は Play Console で入れる。

スクリーンショットは2〜8枚。自宅・職場など、生活の場所が分かる記録は写さない。地図を写したものには、OpenStreetMap などの出典を入れる。

## スクリーンショット

GitHub Actions の「Store screenshots」（`screenshots.yml`）が、エミュレーターで日本語と英語の画面を撮り、見出しと端末の枠を付ける。手で動かしたときだけ撮り、リリースやプルリクエストでは動かない。Play Console に上げる大きさの画像は、リポジトリにコミットしない。

1. 変えたブランチを push する
2. Actions →「Store screenshots」→「Run workflow」でそのブランチを選ぶ
3. 実行のページの Artifacts から `store-screenshots-ja-JP` と `store-screenshots-en-US` をダウンロードし（30日で消える）、中の画像を Play Console に上げる
4. README の上に並べている画像も入れ替える。720×1280 の WebP に縮めて、`docs/images/store-<名前>.webp`（英語は `store-<名前>-en.webp`）に置く。枚数や見出しを変えたら、`README.md` と `README.ja.md` の並びと alt も直す

「Run workflow」は、このワークフローが `main` に入ってから使える。

毎回同じ画面になるように、次のものを決めてある。

| 変えたいもの | 場所 |
|---|---|
| 記録（日付・時刻・経路・滞在先と、その日本語・英語の名前） | `app/src/demo` の `DemoTrips`・`DemoRoutes` |
| アプリの中の「今」 | `DemoTrips.NOW`（「2日前」などの表示がこれで決まる） |
| 撮る画面・地図とタイムラインの分け方・リプレイの位置 | `app/src/androidTest` の `StoreScreenshots` |
| 端末の大きさ | `.github/ci/emulator.sh` |
| 見出し・色・並び | `tools/store-screenshots/shots.json` |
| 枠・ステータスバー（撮るときは消し、枠と一緒に描く） | `tools/store-screenshots/frame.js` |

記録は作ったもので、誰かの記録ではない。道の形だけを実際の道路に合わせている。地図はその時のものを取りに行くので、地図の側が変われば画像も変わる。画面の部品は名前（読み上げの説明）で探すので、使う文（`R.string` の名前）を変えたら `StoreScreenshots` も直す。

## 出す AAB

`release` ブランチに入ると、`release.yml` が Google Play 用の AAB を作る（GitHub Releases の APK は `main` から別に配信する）。Actions のその実行のページの Artifacts から `play-aab` をダウンロードし（30日で消える）、zip を開いて、中の `Trode-<版>-play.aab` を Play Console に上げる。

| | GitHub Releases の APK | Google Play の AAB |
|---|---|---|
| アプリ内更新（`:updater`） | `TRODE_UPDATE_BASE_URL` があれば入る | 入れない（`-Ptrode.updater=false`） |
| `REQUEST_INSTALL_PACKAGES`・`UPDATE_PACKAGES_WITHOUT_USER_ACTION` | 入る | 入らない |
| 地域データ | アプリの中から GitHub Releases に取りに行く | Asset Pack で入れる |
| 版の名前と番号 | `main` の配信ごと | `release` の配信ごと（GitHub 版とは別の番号） |
| ほかの機能 | 同じ | 自分で作った施設データの取り込みだけがない |

Google Play は、Play 以外の方法で自分を更新するアプリを認めていない。更新の処理か権限が AAB に残っていると、`.github/ci/check_play.py` が見つけてビルドを止める。

### クローズド テストへの自動の公開

下の準備をすると、`release` ブランチに入るたびに、`release.yml` の `play-closed` が同じ AAB をクローズド テスト（`alpha` のトラック）に公開する（`.github/ci/play_upload.py`）。リリースノートは、前回のストア版からのコミットの見出しの、先頭500文字まで。準備していなければ、このジョブは動かない。

- AAB を作ったあとの別のジョブなので、失敗したら、直してからそのジョブだけをやり直せる。GitHub 版の配信とは関わらない
- アプリをまだ一度も公開していない（Play Console で「下書き」の）間は、下書きのリリースになる。公開のボタンは Play Console で押す
- クローズド テストのリリースは、テスターに届く前に Google が審査する
- Play Console で審査中の変更があるときは、審査を取り消さずに失敗にする。審査が終わってから、失敗したジョブだけをやり直す
- Play Console で保存しただけで、まだ審査に送っていない変更があると、一緒に審査に送られることがある

準備は1回だけ。鍵のファイルは作らず、このリポジトリの `release` ブランチの実行だけがログインできるようにする。

1. Play Console で、最初の AAB を手で上げる（API は、1つも上がっていないアプリには使えない）。
2. [Cloud Shell](https://shell.cloud.google.com/) で次を実行する。最後に出る2つの値を使う。

```bash
PROJECT=trode-ec9ef
NUMBER=$(gcloud projects describe "$PROJECT" --format='value(projectNumber)')
ACCOUNT="play-upload@$PROJECT.iam.gserviceaccount.com"
gcloud services enable androidpublisher.googleapis.com iam.googleapis.com iamcredentials.googleapis.com sts.googleapis.com --project="$PROJECT"
gcloud iam service-accounts create play-upload --project="$PROJECT" --display-name="Play upload"
gcloud iam workload-identity-pools create github --project="$PROJECT" --location=global
gcloud iam workload-identity-pools providers create-oidc trode --project="$PROJECT" --location=global \
  --workload-identity-pool=github --issuer-uri=https://token.actions.githubusercontent.com \
  --attribute-mapping="google.subject=assertion.sub,attribute.repository_id=assertion.repository_id" \
  --attribute-condition="assertion.repository_id == '1512376546' && assertion.ref == 'refs/heads/release'"
gcloud iam service-accounts add-iam-policy-binding "$ACCOUNT" --project="$PROJECT" --role=roles/iam.workloadIdentityUser \
  --member="principalSet://iam.googleapis.com/projects/$NUMBER/locations/global/workloadIdentityPools/github/attribute.repository_id/1512376546"
echo "PLAY_SERVICE_ACCOUNT=$ACCOUNT"
echo "PLAY_WORKLOAD_IDENTITY_PROVIDER=projects/$NUMBER/locations/global/workloadIdentityPools/github/providers/trode"
```

3. Play Console の「ユーザーと権限」で、`PLAY_SERVICE_ACCOUNT` のアドレスを招待する。アプリの権限で Trode だけを選び、テスト版のトラックに公開する権限を付ける（製品版の権限は付けない）。
4. GitHub の Settings → Secrets and variables → Actions → **Variables** に、2つの値を同じ名前で入れる。

#### ログインを許すブランチを替える

前に `main` で設定してあるときは、作り直さずに、許すブランチだけを `release` に替える。`release` ブランチを作る前に済ませる（[release.md](release.md) の「ストア版の最初の配信」）。

```bash
gcloud iam workload-identity-pools providers update-oidc trode --project=trode-ec9ef --location=global \
  --workload-identity-pool=github \
  --attribute-condition="assertion.repository_id == '1512376546' && assertion.ref == 'refs/heads/release'"
```

替わったかは、次で確かめる。`refs/heads/release` と出ればよい。

```bash
gcloud iam workload-identity-pools providers describe trode --project=trode-ec9ef --location=global \
  --workload-identity-pool=github --format='value(attributeCondition)'
```

### 手元で作るとき

地域データのパックを取ってから、`trode.play` を付けて作る（付けないと、パックが入らない）。

```bash
python3 tools/fsq/fetch_regions.py
./gradlew :app:bundleRelease -Ptrode.updater=false -Ptrode.play=true
```

ビルドの中で署名すると、全部のパックを一度にメモリへ読むので、メモリ不足（`signReleaseBundle` の失敗）になる。`release.storeFile` を渡さずに作り、`release.yml` と同じように `jarsigner` で署名する。

Play App Signing の鍵が GitHub Releases の APK と違うと、互いに上書きで更新できない。同じ鍵にするなら、最初に Play Console で「自分の鍵を使う」を選ぶ。

## 権限の申告に使う文

**バックグラウンドの位置情報**

> Trode の中心の機能は、移動した経路と滞在した場所の自動記録です。利用者は、出かけている間にアプリを開いて操作することがほとんどありません。端末の再起動のあとも、アプリを開かずに記録を再開するために、「常に許可」が必要です。取得した位置は端末の中に保存し、広告には使いません。

位置情報の事前の説明は、許可を求める画面（初回の案内の2か所と、タイムラインの「権限を確認」のカード）に出している。文は `RecordingPermissions.LOCATION_DISCLOSURE`。

動画（30秒以内がすすめられている）には、位置情報の事前の説明 → 権限の許可 → アプリを閉じて移動 → 記録された経路、の順に映す。

**フォアグラウンド サービス（location）**

> 利用者が記録をオンにしている間、移動した経路と滞在した場所を記録し続けます。記録中は通知を表示し、利用者はアプリの中でいつでも止められます。途中で止まると、その間の経路が失われます。

**写真（READ_MEDIA_IMAGES）**

> 利用者が「写真を表示」をオンにしたとき、撮影時刻が合う写真を、その日の移動と滞在に並べて表示します。1日に撮った写真を時刻で自動的に選ぶため、1枚ずつ選ぶ写真ピッカーでは実現できません。写真は端末の中で表示するだけで、外へ送りません。

認められないときは、`READ_MEDIA_IMAGES` を外し、写真ピッカーに替える。

**電池の最適化の除外（REQUEST_IGNORE_BATTERY_OPTIMIZATIONS）**

> 位置の記録を続けることが中心の機能で、電池の最適化の対象のままだと、システムが記録を止めることがあります。

## データ セーフティ

[プライバシーポリシー](privacy-policy.md) をもとにした下書き。出すビルドに入れる機能（Firebase・Dropbox・Open Places）に合わせて確かめてから答える。端末の中だけで処理するデータは「収集」に当たらない。

| データ | 答え | 理由 |
|---|---|---|
| 正確な位置情報 | 収集・共有する。必須。アプリの機能 | 住所を調べるため、滞在した場所の座標を自動で Google へ送る（オフにできない）。オンにしたときの経路の判定と施設の検索でも、外部へ送る |
| おおよその位置情報 | 収集する（Firebase を入れるとき）。任意。分析 | Google が IP アドレスから推定する |
| アプリの操作・クラッシュログ・診断・その他のパフォーマンス | 収集する（Firebase を入れるとき）。任意。分析 | 同意したときだけ送る |
| デバイスまたはその他の ID | 収集する（Firebase を入れるとき）。任意。分析 | このアプリだけで使うランダムな ID |
| フィットネス情報（歩数など）・その他のユーザー作成コンテンツ（メモ） | 収集する（Dropbox を入れるとき）。任意。アプリの機能 | つないだときだけ、利用者の Dropbox に送るバックアップに入る |
| 写真、連絡先、メッセージ、支払い情報 | 収集しない | 写真は端末の中で表示するだけ |

- 送信中の暗号化: はい。Webhook だけは、利用者が決めた家庭内・VPN 内の送信先に http でも送れる
- データの削除のリクエスト: いいえ。端末の中の記録はアプリの中で消せるが、Firebase に送った分は消せない
- アカウント: 作れない
- 広告: なし

## コンテンツのレーティング

暴力・性的な内容・ギャンブルなどはすべて「いいえ」。利用者どうしのやり取りはなく、位置をほかの利用者に共有する機能もない。対象の年齢は 18歳以上にすると、子ども向けの要件がかからない。
