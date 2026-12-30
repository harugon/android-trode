// 地域データ1つ分の Asset Pack（settings.gradle.kts が、置いてあるデータごとに使う）
plugins {
    id("com.android.asset-pack")
}

assetPack {
    packName = project.name
    dynamicDelivery {
        // 選んだ人だけが受け取る（勝手にダウンロードしない）
        deliveryType = "on-demand"
    }
}
