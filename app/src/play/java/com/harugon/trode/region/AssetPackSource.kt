package com.harugon.trode.region

import android.app.Activity
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.util.Log
import com.google.android.play.core.assetpacks.AssetPackManagerFactory
import com.google.android.play.core.assetpacks.AssetPackState
import com.google.android.play.core.assetpacks.model.AssetPackErrorCode
import com.google.android.play.core.assetpacks.model.AssetPackStatus
import com.harugon.trode.region.RegionDownload.Step
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Google Play の Asset Pack（オンデマンド）で地域データを受け取る
 *
 * - パックの中身は、ビルドのときに regions/（リポジトリの直下）へ置いた .fsqp（docs/release.md）
 * - 置き場所は起動のたびに Play に聞く（アプリの更新で変わる）
 * - アプリの更新で中身が変わったパックは、Play が差分だけを受け取り直す。始まっていなければ、前に入れてあったものに限り頼み直す
 */
internal class AssetPackSource(context: Context, private val catalog: RegionCatalog) : RegionPackSource {
    companion object {
        private const val TAG = "AssetPackSource"
        private const val PREFS_NAME = "region_packs"
    }

    private val manager = AssetPackManagerFactory.getInstance(context)

    /** ユーザーが入れたパック（アプリの更新で消えたときに、入れ直してよいもの） */
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private fun wantedKey(pack: RegionPack) = "${pack.id}_wanted"

    private val _states = MutableStateFlow(catalog.packs.associate { it.id to RegionStatus(file(it)) })
    override val states: StateFlow<Map<String, RegionStatus>> = _states.asStateFlow()

    /** Wi-Fi につながるのを待っているパック。Play は 200MB 未満を確認なしにモバイル回線で受け取るので、こちらで待つ */
    private val held = ConcurrentHashMap.newKeySet<String>()
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)
    private val isMetered: Boolean get() = connectivity?.isActiveNetworkMetered != false

    init {
        manager.registerListener(::apply)
        val unmetered = NetworkRequest.Builder().addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED).build()
        connectivity?.registerNetworkCallback(unmetered, object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = refresh()
        })
    }

    private fun file(pack: RegionPack): File? = manager.getPackLocation(pack.assetPackName)?.assetsPath()
        ?.let { File(it, "regions/${pack.fileName}") }?.takeIf { it.exists() }

    private fun set(pack: RegionPack, status: RegionStatus) = _states.update { it + (pack.id to status) }

    override fun refresh() {
        if (catalog.packs.isEmpty()) return
        manager.getPackStates(catalog.packs.map { it.assetPackName })
            .addOnSuccessListener { result ->
                result.packStates().values.forEach(::apply)
                if (isMetered) return@addOnSuccessListener
                catalog.packs.filter { pack ->
                    val status = _states.value[pack.id] ?: RegionStatus()
                    prefs.getBoolean(wantedKey(pack), false) && status.file == null && (status.download == null || pack.id in held)
                }.forEach { download(it, allowMetered = false) }
            }
            .addOnFailureListener { Log.w(TAG, "パックの状態を読めません", it) }
    }

    override fun download(pack: RegionPack, allowMetered: Boolean) {
        prefs.edit().putBoolean(wantedKey(pack), true).apply()
        set(pack, RegionStatus(file(pack), download = RegionDownload(0, pack.size, Step.WAITING)))
        if (!allowMetered && isMetered) {
            held += pack.id
            return
        }
        held -= pack.id
        manager.fetch(listOf(pack.assetPackName))
            .addOnSuccessListener { result -> result.packStates().values.forEach(::apply) }
            .addOnFailureListener {
                Log.w(TAG, "パックを受け取れません: ${pack.id}", it)
                set(pack, RegionStatus(file(pack), failure = RegionFailure.UNAVAILABLE))
            }
    }

    override fun cancel(pack: RegionPack) {
        prefs.edit().remove(wantedKey(pack)).apply()
        held -= pack.id
        manager.cancel(listOf(pack.assetPackName))
        set(pack, RegionStatus(file(pack)))
    }

    override fun remove(pack: RegionPack) {
        prefs.edit().remove(wantedKey(pack)).apply()
        held -= pack.id
        manager.removePack(pack.assetPackName)
            .addOnSuccessListener { set(pack, RegionStatus()) }
            .addOnFailureListener { Log.w(TAG, "パックを消せません: ${pack.id}", it) }
    }

    override fun confirm(activity: Activity) {
        manager.showConfirmationDialog(activity)
    }

    private fun apply(state: AssetPackState) {
        val pack = catalog.packs.firstOrNull { it.assetPackName == state.name() } ?: return
        val file = file(pack)
        fun progress(step: Step) = RegionStatus(file, download = RegionDownload(state.bytesDownloaded(), state.totalBytesToDownload(), step))
        set(pack, when (state.status()) {
            AssetPackStatus.PENDING -> progress(Step.WAITING)
            AssetPackStatus.WAITING_FOR_WIFI, AssetPackStatus.REQUIRES_USER_CONFIRMATION -> progress(Step.NEEDS_CONFIRMATION)
            AssetPackStatus.DOWNLOADING -> progress(Step.RECEIVING)
            AssetPackStatus.TRANSFERRING -> progress(Step.INSTALLING)
            AssetPackStatus.FAILED -> RegionStatus(file, failure = failureOf(state.errorCode()))
            else -> if (pack.id in held) RegionStatus(file, download = RegionDownload(0, pack.size, Step.WAITING)) else RegionStatus(file)
        })
    }

    private fun failureOf(code: Int): RegionFailure = when (code) {
        AssetPackErrorCode.NETWORK_ERROR -> RegionFailure.NETWORK
        AssetPackErrorCode.INSUFFICIENT_STORAGE -> RegionFailure.STORAGE
        else -> RegionFailure.UNAVAILABLE
    }
}
