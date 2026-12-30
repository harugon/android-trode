pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "Trode"
include(":app")
// 自動アップデート（配信サーバーの URL を渡したビルドだけで動く）
include(":updater")

// 地域データ（施設データ）のパック。Google Play に出すとき（-Ptrode.play=true）だけ、regions/region_<名前>/ に置いた分を Asset Pack にする。
// 置くのは tools/fsq/fetch_regions.py（一覧は app/src/main/assets/regions.json）。データは Git には入れない
if (providers.gradleProperty("trode.play").orNull.toBoolean()) {
    rootDir.resolve("regions").listFiles().orEmpty()
        .filter { it.name.startsWith("region_") && it.resolve("src/main/assets/regions").list().orEmpty().any { name -> name.endsWith(".fsqp") } }
        .sorted()
        .forEach { dir ->
            // AGP は、モジュールの名前と同じ名前のフォルダからデータを集める（違うと、空のパックになる）
            val name = ":" + dir.name
            include(name)
            project(name).projectDir = dir
            project(name).buildFileName = "../pack.gradle.kts"
        }
}
