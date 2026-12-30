package com.harugon.trode.region

import android.content.Context
import kotlinx.coroutines.CoroutineScope

/** 地域データの受け取り元を作る（APK を直接配る版。GitHub Releases からダウンロードする） */
object RegionPackSourceFactory {
    fun create(context: Context, catalog: RegionCatalog, scope: CoroutineScope): RegionPackSource =
        ReleasePackSource(context, catalog, scope)
}
