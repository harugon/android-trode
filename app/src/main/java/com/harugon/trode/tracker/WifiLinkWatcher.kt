package com.harugon.trode.tracker

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiInfo
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.harugon.trode.data.local.WifiLinkEntity

/**
 * つないでいる Wi-Fi の移り変わりから、残すものだけを選ぶ純粋なロジック
 *
 * つないでいる間は電波の強さが変わるたびに知らせが来るので、つなぐ先が変わったときだけ残す。
 */
class WifiLinkChanges<N : Any> {
    private var network: N? = null
    private var last: WifiLinkEntity? = null

    /**
     * つないでいる Wi-Fi の状態が届いた（残すものがなければ null）
     *
     * @param bssid アクセスポイントの番号（位置の権限がないときなどは、決まった偽の番号か null）
     * @param name 名前（残すかどうかを決めるのに使うだけで、残さない）
     */
    fun connected(on: N, time: Long, bssid: String?, name: String, mhz: Int): WifiLinkEntity? {
        network = on
        val link = when {
            bssid.isNullOrEmpty() || bssid == NO_BSSID -> WifiLinkEntity(time = time, event = WifiLinkEntity.UNREADABLE)
            WifiStayRecorder.isExcluded(name) -> WifiLinkEntity(time = time, event = WifiLinkEntity.EXCLUDED)
            else -> WifiLinkEntity(time = time, event = WifiLinkEntity.CONNECTED, bssid = bssid.lowercase(), mhz = mhz)
        }
        val before = last
        if (before != null && before.event == link.event && before.bssid == link.bssid) return null
        last = link
        return link
    }

    /** Wi-Fi が切れた（別の Wi-Fi に移ったあとに届いた、前の Wi-Fi の知らせなら null） */
    fun lost(on: N, time: Long): WifiLinkEntity? {
        if (on != network) return null
        network = null
        last = null
        return WifiLinkEntity(time = time, event = WifiLinkEntity.LOST)
    }

    private companion object {
        /** 番号を読む権限がないときに、Android が代わりに返す番号 */
        const val NO_BSSID = "02:00:00:00:00:00"
    }
}

/**
 * Wi-Fi が切れたとき、出かけたかもしれないとみて細かく測位するかを決める純粋なロジック
 *
 * 家や職場を出ると、位置が動くより先に、つないでいた Wi-Fi が切れることが多い。ただし、とどまっていても切れるので、
 * - しばらく（[MIN_CONNECTED_MS]）つながっていたものが切れたときだけ
 * - すぐ（[SETTLE_MS]）つなぎ直したなら、何もしない
 * - 切れたりつながったりを繰り返しても、[MIN_INTERVAL_MS] に1回まで（電池を使いすぎない）
 *
 * テザリングなど人と一緒に動く機器は、切れても出かけた手がかりにならないので数えない。
 */
class WifiDeparture {
    private var connectedAt: Long? = null
    private var firedAt: Long? = null

    /** つないでいる Wi-Fi が変わった。切れたことを確かめ始めるなら true（[SETTLE_MS] 後に [confirm] を呼ぶ） */
    fun onLink(event: String, elapsedMs: Long): Boolean {
        val since = connectedAt
        return when (event) {
            WifiLinkEntity.CONNECTED, WifiLinkEntity.UNREADABLE -> {
                connectedAt = since ?: elapsedMs
                false
            }
            WifiLinkEntity.LOST -> {
                connectedAt = null
                since != null && elapsedMs - since >= MIN_CONNECTED_MS
            }
            else -> {
                connectedAt = null
                false
            }
        }
    }

    /** 切れたままで、前に頼んでから間が空いているか（true なら、頼んだものとして覚える） */
    fun confirm(elapsedMs: Long): Boolean {
        val last = firedAt
        if (connectedAt != null || last != null && elapsedMs - last < MIN_INTERVAL_MS) return false
        firedAt = elapsedMs
        return true
    }

    companion object {
        const val MIN_CONNECTED_MS = 3 * 60_000L
        const val SETTLE_MS = 15_000L
        const val MIN_INTERVAL_MS = 10 * 60_000L
    }
}

/**
 * つないでいる Wi-Fi が変わったら知らせる（スキャンはしないので、電池をほとんど使わない）
 *
 * [start] から [stop] まで。知らせはメインスレッドに届く。
 */
class WifiLinkWatcher(context: Context, private val now: () -> Long, private val onChange: (WifiLinkEntity) -> Unit) {
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)
    private val changes = WifiLinkChanges<Network>()

    // 番号は、位置の情報を含めるように頼まないと届かない
    private val callback = object : ConnectivityManager.NetworkCallback(FLAG_INCLUDE_LOCATION_INFO) {
        override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
            val wifi = capabilities.transportInfo as? WifiInfo
            changes.connected(network, now(), wifi?.bssid, wifi?.ssid.orEmpty().trim('"'), wifi?.frequency ?: 0)?.let(onChange)
        }

        override fun onLost(network: Network) {
            changes.lost(network, now())?.let(onChange)
        }
    }

    /** 見はじめる（登録できたか） */
    fun start(): Boolean = try {
        val request = NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build()
        connectivity.registerNetworkCallback(request, callback, Handler(Looper.getMainLooper()))
        true
    } catch (e: RuntimeException) {
        // 権限がない・登録の数の上限（ほかの記録は続ける）
        Log.w("WifiLinkWatcher", "つないでいる Wi-Fi を見られませんでした: ${e.message}")
        false
    }

    fun stop() = connectivity.unregisterNetworkCallback(callback)
}
