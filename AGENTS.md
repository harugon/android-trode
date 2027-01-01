# エージェント向けの手引き

ビルドの基本は [README.ja.md](README.ja.md) の「ビルド」にある。

README は英語（`README.md`）と日本語（`README.ja.md`）がある。片方の内容を変えたら、もう片方も合わせる。

## Maven が失敗するときは、ミラーを使う

Maven Central は、CI やクラウドの環境から `429 Too Many Requests` を返すことがある。依存の取得が失敗したら、同じ所へ何度もやり直さず、`-I gradle/mirror.init.gradle.kts` を付けて Google のミラーから取る。

```bash
LANG=C.UTF-8 LC_ALL=C.UTF-8 ./gradlew -I gradle/mirror.init.gradle.kts :app:testDebugUnitTest
```

- `Failed to fetch maven artifact org.robolectric:android-all-instrumented` も同じ原因。Robolectric は Gradle を通さず自分で取りに行くが、この設定で一緒にミラーへ向く。テストが `classMethod FAILED` で大量に落ちたら、コードを疑う前にログの `429` を探す
- GitHub Actions の `./gradlew` には、どれもこの設定を付けてある。手順を足すときも付ける
- ミラーを使うために `settings.gradle.kts` のリポジトリを書き換えない

## ブランチと配信

- 変更は `main` へのプルリクエストにする。main に入ると、GitHub 版（GitHub Releases の APK）が利用者に配信される
- `release` に入れると、ストア版（Google Play）が配信される。持ち主に頼まれたときだけ、main から `release` へのプルリクエストで入れる。詳しくは [docs/release.md](docs/release.md)
