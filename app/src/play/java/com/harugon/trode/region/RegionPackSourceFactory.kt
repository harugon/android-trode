package com.harugon.trode.region

import android.content.Context
import kotlinx.coroutines.CoroutineScope

/** 地域データの受け取り元を作る（Google Play に出す版。Play Asset Delivery のオンデマンドのパックで受け取る） */
object RegionPackSourceFactory {
    @Suppress("UNUSED_PARAMETER")
    fun create(context: Context, catalog: RegionCatalog, scope: CoroutineScope): RegionPackSource =
        AssetPackSource(context, catalog)
}
