// Maven Central（repo.maven.apache.org・repo1.maven.org）が 429 などで取れないときに、Google のミラーから取る。
// 使い方: ./gradlew -I gradle/mirror.init.gradle.kts <タスク>
val mirror = "https://maven-central.storage-download.googleapis.com/maven2"

fun RepositoryHandler.useMirror() = all {
    if (this is MavenArtifactRepository && url.toString().contains("repo.maven.apache.org")) setUrl(mirror)
}

beforeSettings {
    pluginManagement.repositories.useMirror()
    dependencyResolutionManagement.repositories.useMirror()
}

// Robolectric は Android の実行環境を、Gradle を通さずテスト中に自分で取りに行く
allprojects {
    tasks.withType<Test>().configureEach {
        systemProperty("robolectric.dependency.repo.url", mirror)
        systemProperty("robolectric.dependency.repo.id", "mirror")
    }
}
