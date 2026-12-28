package com.harugon.trode.analytics

import javax.inject.Inject
import javax.inject.Singleton

/**
 * Firebase の画面から変えられる値（Remote Config）
 *
 * 利用状況の送信に同意した人だけが、起動のたびに受け取る。同意していない・届いていないときは初期値のまま動く。
 * 同意していない人には届かないので、全員に効かせたいことには使わない。外へ送るものを増やす値・送り先を変える値も作らない。
 */
@Singleton
class RemoteFlags @Inject constructor() {

    /** OpenStreetMap（Overpass API）への問い合わせをしてよいか。公開サーバーに迷惑をかけているときに、更新を待たずに止める */
    @Volatile
    var overpassEnabled: Boolean = DEFAULTS.getValue(OVERPASS_ENABLED)
        private set

    fun update(read: (String) -> Boolean) {
        overpassEnabled = read(OVERPASS_ENABLED)
    }

    fun reset() = update(DEFAULTS::getValue)

    companion object {
        const val OVERPASS_ENABLED = "overpass_enabled"
        val DEFAULTS: Map<String, Boolean> = mapOf(OVERPASS_ENABLED to true)
    }
}
