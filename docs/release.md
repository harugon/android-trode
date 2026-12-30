# 配信

GitHub 版は `main` から、ストア版（Google Play）は `release` から配信する。どちらも GitHub Actions の `.github/workflows/release.yml` が行う。

`main` に入ると、テストと署名を行い、署名済み APK を GitHub Releases に置く。同じリリースに `update.json` と `SHA256SUMS.txt` も添える。配信先の URL（`TRODE_UPDATE_BASE_URL`）を渡して作った配布版では、起動時と設定 → アプリについて → アップデートから、新しい版を入れられる。URL を渡さないビルドには、この自動アップデートは処理も権限も入らない。

`release` に入ると、アプリ内更新を抜いた Google Play 用の AAB を作り、Artifacts（`play-aab`）に置く。準備をしてあれば、Google Play のクローズド テストに公開する。どちらも [store.md](store.md) にある。GitHub Releases には何も置かない。

パッケージ名は `com.harugon.trode`、Firebase のプロジェクトは `trode-ec9ef`。版の名前とタグは GitHub Actions の実行番号で、`0.1.<実行番号>` と `v0.1.<実行番号>`。実行番号は `main` と `release` で通しなので、あとから作った配信ほど大きく、GitHub 版とストア版で同じ名前にならない（片方だけを見ると、番号は飛ぶ）。版の番号（versionCode）は、手元のビルドではビルドした時刻（2025-01-01 00:00 UTC からの時間数）。同じ1時間の中なら同じ番号になり、Android は同じ番号でも上書きできる。あとの時間のビルドは番号が大きくなり、入っているものの上に入れられる。

配信の版の番号も時刻から決めるが、必ず前回のリリースより大きくする。アプリ内の自動アップデートは、番号が大きいときだけ更新を出すため。GitHub の最新のリリース（Latest）の `update.json` を読み、時刻から決めた番号がその番号以下なら（同じ1時間に2回入ったときなど）、前回の次の番号にする。公開の直前にも、APK の番号が前回より大きいことを確かめ、前回以下ならリリースを作らずに止まる。前回の `update.json` が取れないときも止まる。ストア版は、配信のたびに `store-v0.1.<実行番号>` のタグを付け、その説明に番号（`versionCode: N`）を残す。次の番号は、GitHub 版とストア版のどちらの前回よりも大きくする。このタグは消さない。同じ1時間に続けて配信すると、番号は時刻より少し先に進む。その間に手元で作ったビルドは配信したものより番号が小さくなることがあり、時刻が追いつけば元に戻る。

同じ実行をやり直すと、実行番号は変わらない。そのときは新しいリリースを作らず、同じタグの APK・`update.json`・`SHA256SUMS.txt` を差し替える（版の番号は、このときも前回より大きくする）。差し替えたあとも、3つの中身は互いに一致する。GitHub Releases に上げるのはこれらだけで、署名鍵、パスワード、`google-services.json` は上げない。

`update.json` には、パッケージ名・版の番号・APK の名前と大きさ・SHA-256・署名の証明書などが入る。`SHA256SUMS.txt` は `sha256sum` の形式で、APK と `update.json` の行を持つ。

## ブランチ

| ブランチ | 役割 | 入れたときに動くもの |
|---|---|---|
| `main` | 開発の本流。プルリクエストはここに入れる | テスト（`ci.yml`）と、GitHub 版の配信（GitHub Releases。`release.yml`） |
| `release` | ストア版として配信した内容 | ストア版の配信（Google Play。`release.yml`） |

`main` に入れたものは、そのまま GitHub 版の利用者に届く。確かめ終わっていない変更は入れない。

ストア版を配信するときは、[main から release へのプルリクエスト](https://github.com/harugon/android-trode/compare/release...main)を作って入れる。

- 「Create a merge commit」で入れる。Squash や Rebase で入れると、2つのブランチの履歴がずれ、次のときに食い違いが出る
- `release` に直接コミットしない。急ぎの修正も main に入れてから、release に入れる
- Google Play の審査中は入れない。Play へのアップロードだけが失敗する（[store.md](store.md)）
- 同じ内容でもう一度配信するときは、Actions の Release を、GitHub 版なら `main`、ストア版なら `release` を選んで手で動かす

### ストア版の最初の配信（1回だけ）

`release` ブランチは、まだなければ次の順で作る。**作った時点でストア版の最初の配信が動く**ので、1〜3が終わるまで作らない。

1. 下の「初期設定」の Secrets を入れる。
2. Google Play にも公開するなら、Google Cloud で `release` からのログインを許す。前に `main` で設定してあれば、`release` に替える（[store.md](store.md) の「ログインを許すブランチを替える」）。替えないと、Play へのアップロードだけが失敗する。
3. Play Console で、クローズド テストの審査が通っていることを確かめる。審査中だと、Play へのアップロードだけが失敗する。
4. main から `release` を作る。GitHub の [Branches](https://github.com/harugon/android-trode/branches) →「New branch」で、名前を `release`、元（Source）を `main` にする。次のコマンドでもよい。

```bash
git fetch origin main
git push origin origin/main:refs/heads/release
```

5. Actions の Release が最後まで通ったことを確かめる。Play のジョブ（`play-closed`）だけが失敗したら、原因を直してからそのジョブだけをやり直す。

ストア版の2回目からは、上の「main から release へのプルリクエスト」で配信する。

## 初期設定（最初の1回）

1. Firebase コンソールでプロジェクト `trode-ec9ef` を開き、Android アプリ（`com.harugon.trode`）を登録する。
2. 次の Secrets を入れる。足りなければ、配信は何が足りないかを表示して止まる。

| Secret | 中身 |
|---|---|
| `TRODE_KEYSTORE_BASE64` | 署名鍵（`.jks`）を base64 にしたもの |
| `TRODE_KEYSTORE_PASSWORD` / `TRODE_KEY_ALIAS` / `TRODE_KEY_PASSWORD` | 署名鍵のパスワードと別名 |
| `GOOGLE_SERVICES_JSON` | `google-services.json` の中身をそのまま |
| `OPEN_PLACES_API_KEY`（任意） | Open Places の検索 |

任意の Variables は `DROPBOX_APP_KEY`・`TRODE_SUPPORT_EMAIL`・`TRODE_UPDATE_BASE_URL`と、クローズド テストへの公開に使う `PLAY_WORKLOAD_IDENTITY_PROVIDER`・`PLAY_SERVICE_ACCOUNT`（[store.md](store.md)）。秘密の値は GitHub の Secrets にだけ置き、リポジトリには入れない。

クラッシュの送信（Firebase Crashlytics）と利用状況の計測は、同じ `google-services.json` で動く。どれも、アプリの中で同意した人の分だけを送る。クラッシュを見るには、Firebase コンソールの Crashlytics を開いておく。

署名鍵をなくすと、入れてあるアプリを上書きで更新できなくなる。複数の場所に保管する。

## アプリ内更新

配信先の URL を渡して作った配布版は、起動時に新しい版があるか確かめる。設定 → アプリについて → アップデートでも、状態の確認と入れ替えができる。デバッグ版では自動では確かめない。更新の確認では、アプリの版の番号や端末の情報、位置・場所・タイムラインは送らない。利用状況の計測・クラッシュの送信への同意とは別で、更新の確認だけでは、どちらも始めない。
