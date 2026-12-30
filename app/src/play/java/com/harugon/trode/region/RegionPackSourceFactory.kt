package com.harugon.trode.region

import android.content.Context
import kotlinx.coroutines.CoroutineScope

/** 地域データの受け取り元を作る（Google Play に出す版。Play Asset Delivery のオンデマンドのパックで受け取る） */
object RegionPackSourceFactory {
    /** 自分で作ったデータ（SQLite）を取り込めるようにするか。Google Play の版では、Play から受け取るデータだけにする */
    const val MANUAL_IMPORT = false

    @Suppress("UNUSED_PARAMETER")
    fun create(context: Context, catalog: RegionCatalog, scope: CoroutineScope): RegionPackSource =
        AssetPackSource(context, catalog)
}
