import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)

    id("com.google.devtools.ksp")
    id("com.google.dagger.hilt.android")

}

// 送信先やキーは、どれもソースに書かない。local.properties か環境変数で渡したときだけ、その機能がアプリに入る。
// 何も渡さずにビルドしたアプリは、クラッシュも利用状況も送らず、送るためのライブラリも含まない
val localProperties = Properties().apply {
    rootProject.file("local.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
}

val googleServicesPresent = layout.projectDirectory.file("google-services.json").asFile.exists()

// Firebase（利用状況の計測・クラッシュの送信など）をアプリに入れるか。app/google-services.json を置いたときだけ入れる
// （-Ptrode.firebase=true / false でも選べる）。入れなくても端末内のクラッシュログ（設定 → 記録の品質と診断）は残る。
// 入れても、送るのはユーザーが同意したときだけ
val firebaseEnabled = (findProperty("trode.firebase") as String?)?.toBoolean()
    ?: googleServicesPresent

// 自動アップデートの配信サーバーの URL（例: https://updates.example.com。末尾に / は付けない）。
// local.properties の update.baseUrl か環境変数 TRODE_UPDATE_BASE_URL から読む。空なら自動アップデートは入らない
val givenUpdateBaseUrl: String = (localProperties.getProperty("update.baseUrl") ?: System.getenv("TRODE_UPDATE_BASE_URL") ?: "").trim()

// 自動アップデート（:updater）をアプリに入れるか。配信サーバーの URL を渡したときだけ入れる（-Ptrode.updater=true / false でも選べる）。
// 入れなければ、処理も権限（REQUEST_INSTALL_PACKAGES など）もアプリに残らない。Google Play に出す AAB は、必ず false で作る
val updaterEnabled = (findProperty("trode.updater") as String?)?.toBoolean() ?: givenUpdateBaseUrl.isNotEmpty()
val updateBaseUrl = if (updaterEnabled) givenUpdateBaseUrl else ""
require(updateBaseUrl.isEmpty() || updateBaseUrl.startsWith("https://")) { "update base URL must use https" }

// 地域データ（施設データ）の受け取り元。Google Play に出す AAB は -Ptrode.play=true で作り、Play Asset Delivery のパックで配る。
// 既定（APK を直接配る版）は、アプリの中から GitHub Releases へ取りに行く
val playEnabled = (findProperty("trode.play") as String?)?.toBoolean() ?: false

// Open Places API のキー（場所の編集画面での施設名の手動検索に使う）。ソースには書かず、
// local.properties の openplaces.api.key か環境変数 OPEN_PLACES_API_KEY から読む。空なら検索の項目は出ない
val openPlacesApiKey: String = localProperties.getProperty("openplaces.api.key") ?: System.getenv("OPEN_PLACES_API_KEY") ?: ""

// Dropbox のアプリのキー（App key。Dropbox への自動バックアップに使う。アプリフォルダの権限で作ったアプリのもの）。
// local.properties の dropbox.appKey か環境変数 DROPBOX_APP_KEY から読む。空なら Dropbox の項目は出ない。
// 認可は PKCE なので App secret は使わない（どこにも書かない）
val dropboxAppKey: String = (
    localProperties.getProperty("dropbox.appKey")
        ?: System.getenv("DROPBOX_APP_KEY")
        ?: ""
    ).trim()
require(dropboxAppKey.all { it.isLetterOrDigit() }) { "dropbox.appKey must be letters and digits" }

// 不具合の報告の送り先（メールアドレス）。ソースには書かず、local.properties の support.email か環境変数 TRODE_SUPPORT_EMAIL から読む。
// 空なら、送り先はメールのアプリで入れる
val supportEmail: String = (localProperties.getProperty("support.email") ?: System.getenv("TRODE_SUPPORT_EMAIL") ?: "").trim()

/**
 * 版の番号（versionCode）: ビルドした時刻（2025-01-01 00:00 UTC からの時間数）
 *
 * 手元のビルドも GitHub Actions のビルドも同じ決め方なので、後からビルドしたものほど大きい（同じ1時間の中なら同じ番号）。
 * 入っているものより小さいと上書きで更新できず、Android Studio は「アンインストールして入れ直す」を勧めてくる
 * （記録が消える）ため、どちらで作っても、入っているものの上に入れられるようにする。
 * 同じ番号なら上書きできるので、1時間ごとで足りる（ビルドのたびに変えると、毎回 BuildConfig を作り直す）。
 * 配信（release.yml）では、この番号が前回のリリース以下なら前回の次の番号を -Ptrode.versionCode で渡す
 * （アプリ内の自動アップデートは、番号が大きいときだけ更新を出すため）。
 * 毎回のビルドで読み直すため ValueSource にする（設定のキャッシュを使っても古い時刻のままにならない）
 */
abstract class BuildHourVersionCode : ValueSource<Int, ValueSourceParameters.None> {
    override fun obtain(): Int = ((System.currentTimeMillis() / 1000 - 1_735_689_600L) / 3600).toInt()
}

/**
 * Firebase（利用状況の計測・クラッシュの送信など）の送り先。Firebase の画面で取った google-services.json を app/ に置くと有効になる
 * （送り先につながる値なので Git には入れない。.gitignore 済み）。
 *
 * 公式の Gradle プラグインはファイルがないとビルドを止めるので、使わずに同じ値だけを読む。
 * ファイルがなければ Firebase を使わないアプリになる（同意の画面も、クラッシュの送信の設定も出ない）。中の API キーは送り先を示すもので、APK にも入る
 */
fun firebaseValues(applicationId: String): Map<String, String>? {
    val text = providers.fileContents(layout.projectDirectory.file("google-services.json")).asText.orNull ?: return null
    val json = groovy.json.JsonSlurper().parseText(text) as Map<*, *>
    val project = json["project_info"] as Map<*, *>
    val client = (json["client"] as List<*>).map { it as Map<*, *> }.firstOrNull { c ->
        val info = (c["client_info"] as Map<*, *>)["android_client_info"] as? Map<*, *>
        info?.get("package_name") == applicationId
    }
    requireNotNull(client) { "app/google-services.json に $applicationId のアプリがありません（Firebase で追加してから取り直してください）" }
    val apiKey = (client["api_key"] as List<*>).firstNotNullOf { (it as Map<*, *>)["current_key"] as? String }
    return buildMap {
        put("google_app_id", (client["client_info"] as Map<*, *>)["mobilesdk_app_id"] as String)
        put("google_api_key", apiKey)
        put("project_id", project["project_id"] as String)
        put("gcm_defaultSenderId", project["project_number"] as String)
    }
}

android {
    namespace = "com.harugon.trode"
    compileSdk {
        // Compose 1.13 は 37.1 以上を要る（AGP 9.5 からマイナー版まで確かめる）
        version = release(37) {
            minorApiLevel = 2
        }
    }

    defaultConfig {
        applicationId = "com.harugon.trode"
        minSdk = 35
        targetSdk = 36
        // 版の番号（versionCode）は、下の androidComponents でビルドした時刻から決める。
        // 版の名前は -Ptrode.versionName で指定できる
        versionName = (findProperty("trode.versionName") as String?) ?: "0.1.0"

        testInstrumentationRunner = "com.harugon.trode.screenshots.ScreenshotRunner"

        buildConfigField("String", "OPEN_PLACES_API_KEY", "\"${openPlacesApiKey.replace("\"", "")}\"")
        buildConfigField("String", "UPDATE_BASE_URL", "\"${updateBaseUrl.replace("\"", "")}\"")
        buildConfigField("String", "DROPBOX_APP_KEY", "\"$dropboxAppKey\"")
        buildConfigField("String", "SUPPORT_EMAIL", "\"${supportEmail.replace("\"", "")}\"")
        // Dropbox の認可から戻ってくる URL（db-<App key>://）を受ける画面（AndroidManifest の AuthActivity）
        manifestPlaceholders["dropboxScheme"] = "db-" + dropboxAppKey.ifEmpty { "disabled" }
        // 配信サーバーに登録したアプリの名前（/trode.json・/trode.apk になる）
        buildConfigField("String", "UPDATE_APP_ID", "\"trode\"")
        // Firebase を使えるか。配布版（Release）で、送り先の設定があるときだけ true にする
        buildConfigField("boolean", "FIREBASE_AVAILABLE", "false")
    }

    androidResources {
        // 端末の設定の「アプリの言語」に、文を用意した言語（英語・日本語）を出す（values の言語は res/resources.properties）
        generateLocaleConfig = true
        // ライブラリーの文も同じ言語だけにする（フランス語の端末で、部品の文だけフランス語になるのを防ぐ）
        localeFilters += listOf("en", "ja")
    }
    // アプリの言語をその場で変えられるように、App Bundle を言語で分けない
    bundle { language { enableSplit = false } }

    // 地域データのパック（settings.gradle.kts が、置いてあるデータの分だけ足す）
    if (playEnabled) assetPacks += rootProject.subprojects.map { it.path }.filter { it.startsWith(":region_") }

    sourceSets {
        // Firebase（利用状況の計測・クラッシュの送信など）の実装を選ぶ（analytics/RemoteServicesFactory）。
        // 中身は Kotlin なので、Kotlin のソースとして足す（AGP 9 の内蔵 Kotlin は java に足したフォルダの .kt を読まない）
        getByName("main").kotlin.directories.add(if (firebaseEnabled) "src/firebase/java" else "src/nofirebase/java")
        if (firebaseEnabled) {
            getByName("main").res.directories.add("src/firebase/res")
            getByName("test").kotlin.directories.add("src/testFirebase/java")
        }
        // 自動アップデートの実装を選ぶ（update/AppUpdates）
        getByName("main").kotlin.directories.add(if (updaterEnabled) "src/updater/java" else "src/noupdater/java")
        if (updaterEnabled) getByName("main").res.directories.add("src/updater/res")
        // 地域データの受け取り元を選ぶ（region/RegionPackSource）
        getByName("main").kotlin.directories.add(if (playEnabled) "src/play/java" else "src/direct/java")
        if (!playEnabled) getByName("test").kotlin.directories.add("src/testDirect/java")
        // ストアのスクリーンショットに写す見本の記録（アプリには入れない）
        getByName("test").kotlin.directories.add("src/demo/java")
        getByName("androidTest").kotlin.directories.add("src/demo/java")
    }

    // 配布版（Release）の署名鍵。鍵もパスワードもリポジトリには置かず、local.properties か環境変数で渡す。
    // 渡さなければ、Release は署名なしの APK になる（そのままでは端末に入らない）
    val releaseKeystore = (localProperties.getProperty("release.storeFile") ?: System.getenv("TRODE_KEYSTORE_FILE") ?: "").trim()
    if (releaseKeystore.isNotEmpty()) {
        fun secret(property: String, env: String) = localProperties.getProperty(property) ?: System.getenv(env)
        signingConfigs {
            create("release") {
                storeFile = rootProject.file(releaseKeystore)
                storePassword = secret("release.storePassword", "TRODE_KEYSTORE_PASSWORD")
                keyAlias = secret("release.keyAlias", "TRODE_KEY_ALIAS")
                keyPassword = secret("release.keyPassword", "TRODE_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        debug {
            // 計測は配布版だけ
            if (firebaseEnabled) firebaseValues("com.harugon.trode")?.forEach { (name, value) ->
                resValue("string", name, value)
            }
        }
        release {
            // 手元のデバッグ版の操作が数字に混ざらないよう、配布版だけで使う
            if (firebaseEnabled) firebaseValues("com.harugon.trode")?.let { values ->
                buildConfigField("boolean", "FIREBASE_AVAILABLE", "true")
                values.forEach { (name, value) -> resValue("string", name, value) }
            }
            signingConfig = signingConfigs.findByName("release")
            isMinifyEnabled = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures {
        compose = true
        // 設定画面にバージョン（versionName）を表示する
        buildConfig = true
        // Firebase が名前で読む値（firebaseValues）を入れる
        resValues = true
    }
    testOptions {
        // Robolectric でアプリのリソース・マニフェストを使う
        unitTests.isIncludeAndroidResources = true
        // 失敗したテストのわけを、ログにもそのまま出す
        unitTests.all {
            // 既定の 512MB では、画面のテスト（Robolectric）がたまるとメモリ不足で落ちることがある
            it.maxHeapSize = "2g"
            it.testLogging {
                events("failed")
                exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
            }
        }
    }
}

androidComponents {
    onVariants { variant ->
        // -Ptrode.versionCode=<番号>（gradle.properties でも可）で決めた番号にもできる
        val versionCode = providers.gradleProperty("trode.versionCode").map(String::toInt)
            .orElse(providers.of(BuildHourVersionCode::class.java) {})
        variant.outputs.forEach { it.versionCode.set(versionCode) }
    }
}

kotlin {
    compilerOptions {
        jvmTarget = JvmTarget.JVM_11
        // コンストラクタ引数の注釈（@ApplicationContext など）を、将来の既定どおり引数とフィールドの両方に付ける
        freeCompilerArgs.add("-Xannotation-default-target=param-property")
    }
}

ksp {
    // Room のスキーマをバージョンごとに app/schemas/<DB>/<version>.json へ書き出す。
    // コミットしておき、マイグレーションのテストで旧スキーマから DB を作るのに使う
    // （Room の Gradle プラグインは今の KSP の版と合わないため、引数で指定する）
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {

// --- Room (SQLite) ---
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    // --- Hilt (Dependency Injection) ---
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    implementation(libs.hilt.navigation.compose)
    implementation(libs.kotlinx.coroutines.play.services)

    // --- Google Play Services (Location only) ---
    implementation(libs.play.services.location)
    implementation(libs.androidx.car.app)

    // --- MapLibre (Vector Map) ---
    implementation(libs.maplibre)

    implementation(libs.androidx.material.icons.extended)

    // --- Navigation ---
    implementation(libs.androidx.navigation.compose)

    // --- Material Components for Android (XML Theme support) ---
    implementation(libs.material)

    // --- Firebase（任意。google-services.json を置いたときだけ入れる。どれも同意したときだけ動く。analytics/FirebaseStarter） ---
    // Performance の Gradle プラグイン（すべての通信の URL を自動で集める）と、
    // firebase-crashlytics-ndk（落ちたときのメモリの一部を送ることがある）は、位置を送らないために入れない
    if (firebaseEnabled) {
        implementation(platform(libs.firebase.bom))
        implementation(libs.firebase.analytics)
        implementation(libs.firebase.crashlytics)
        implementation(libs.firebase.config)
        implementation(libs.firebase.perf)
        implementation(libs.firebase.inappmessaging.display)
        implementation(libs.firebase.installations)
    }

    // --- 自動アップデート（:updater。配信サーバーの URL を渡したときだけ入れる） ---
    if (updaterEnabled) implementation(project(":updater"))

    // --- 地域データを Google Play から受け取る（-Ptrode.play=true のときだけ） ---
    if (playEnabled) implementation(libs.play.asset.delivery)

    // --- ホーム画面のウィジェット ---
    implementation(libs.androidx.glance.appwidget)
    implementation(libs.androidx.glance.material3)

    // --- Dropbox への自動バックアップ（dropbox.appKey を渡したときだけ項目が出る） ---
    implementation(libs.dropbox.android.sdk)
    implementation(libs.dropbox.core.sdk)

    // 「履歴に聞く」の質問を読む Gemini Nano（端末の中で動く。説明に同意するまで初期化もしない）
    implementation(libs.mlkit.genai.prompt)

    // --- kotlinx.serialization（Webhook の JSON） ---
    implementation(libs.kotlinx.serialization.json)

    // --- WorkManager + Hilt統合（定期ヘルスチェック用） ---
    implementation(libs.androidx.work.runtime)
    implementation(libs.androidx.hilt.work)
    // @HiltWorker のファクトリコード生成（androidx.hilt:hilt-compiler は
    // com.google.dagger:hilt-android-compiler とは別の KSP プロセッサ）
    ksp(libs.androidx.hilt.compiler)

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    // 折り目・半開きの検出と、左右のパネルの配置（版は Compose BOM に合わせる）
    implementation(libs.androidx.compose.material3.adaptive)
    implementation(libs.androidx.compose.material3.adaptive.layout)
    testImplementation(libs.junit)
    testImplementation(libs.org.json)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    // Compose の UI テストを Robolectric で JVM 上で動かす（設定の部品・タイムラインのカードの操作と読み上げ）
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    debugImplementation(libs.androidx.compose.ui.tooling)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}
