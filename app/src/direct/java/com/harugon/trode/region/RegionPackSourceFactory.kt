package com.harugon.trode.region

import android.content.Context
import kotlinx.coroutines.CoroutineScope

/** 地域データの受け取り元を作る（APK を直接配る版。GitHub Releases からダウンロードする） */
object RegionPackSourceFactory {
    /** 自分で作ったデータ（SQLite）を取り込めるようにするか */
    const val MANUAL_IMPORT = true

    fun create(context: Context, catalog: RegionCatalog, scope: CoroutineScope): RegionPackSource =
        ReleasePackSource(context, catalog, scope)
}
