# 配信

main に入ると、GitHub Actions（`.github/workflows/release.yml`）がテスト、署名、[Firebase App Distribution](https://firebase.google.com/docs/app-distribution) への配信を行う。同じ署名済み APK は GitHub Releases にも置く。`google-services.json` を入れて作った配布版では、起動時と設定 → アプリについて →「更新を確認」から、App Distribution の新しい版を入れられる。`google-services.json` なしのビルドには、このアプリ内更新は入らない。GitHub Releases の APK は、App Distribution を使わないときの入手先になる。

パッケージ名は `com.harugon.trode`、Firebase のプロジェクトは `trode-ec9ef`。版の名前とタグは GitHub Actions の実行番号で、`0.1.<実行番号>` と `v0.1.<実行番号>`。実行番号はワークフローごとに増えるので、あとから作った配信ほど大きい。版の番号（versionCode）はビルドした時刻（2025-01-01 00:00 UTC からの時間数）で、手元のビルドと同じ決め方。同じ1時間の中なら同じ番号になり、Android は同じ番号でも上書きできる。あとの時間のビルドは番号が大きくなり、入っているものの上に入れられる。

同じ実行をやり直すと、実行番号は変わらない。そのときは新しいリリースを作らず、同じタグの APK を差し替える。GitHub Releases に上げるのは署名済み APK だけで、署名鍵、パスワード、`google-services.json`、サービスアカウントの鍵は上げない。

## 初期設定（最初の1回）

1. Firebase コンソールでプロジェクト `trode-ec9ef` を開き、Android アプリ（`com.harugon.trode`）を登録する。
2. App Distribution を開き、「始める」を押す。テスターのグループ別名を `testers` にする。
3. App Distribution に送れるサービスアカウントを作り、JSON 鍵を GitHub の Secret `FIREBASE_SERVICE_ACCOUNT` に入れる。
4. 次の Secrets も入れる。足りなければ、配信は何が足りないかを表示して止まる。

| Secret | 中身 |
|---|---|
| `TRODE_KEYSTORE_BASE64` | 署名鍵（`.jks`）を base64 にしたもの |
| `TRODE_KEYSTORE_PASSWORD` / `TRODE_KEY_ALIAS` / `TRODE_KEY_PASSWORD` | 署名鍵のパスワードと別名 |
| `GOOGLE_SERVICES_JSON` | `google-services.json` の中身をそのまま |
| `FIREBASE_SERVICE_ACCOUNT` | サービスアカウントの JSON |
| `OPEN_PLACES_API_KEY`（任意） | Open Places の検索 |

任意の Variables は `DROPBOX_APP_KEY`・`TRODE_SUPPORT_EMAIL`・`FSQ_JP_SHA256`。秘密の値は GitHub の Secrets にだけ置き、リポジトリには入れない。

クラッシュの送信（Firebase Crashlytics）と利用状況の計測は、同じ `google-services.json` で動く。どれも、アプリの中で同意した人の分だけを送る。クラッシュを見るには、Firebase コンソールの Crashlytics を開いておく。

署名鍵をなくすと、入れてあるアプリを上書きで更新できなくなる。複数の場所に保管する。

## アプリ内更新

配布した APK は、テスターが Google アカウントで App Distribution にサインインすると、アプリの起動時に新しい版を知らせる。設定の「更新を確認」でも同じ確認ができる。利用状況の計測・クラッシュの送信への同意とは別で、更新の確認だけでは、どちらも始めない。位置・場所・タイムラインは送らない。
