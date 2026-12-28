package com.harugon.trode.timeline

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 同梱した線路のデータの、駅の位置だけ
 *
 * 裏の確定処理でも使うので、線路の形まで持つ RailNetwork は残さず、初めて要るときに駅の位置だけを取り出して持つ。
 */
@Singleton
class StationIndex @Inject constructor() {
    /** 緯度の順に並べた駅の位置（1駅に2つの配列の同じ番号） */
    private class Stations(val latitudes: DoubleArray, val longitudes: DoubleArray)

    private val lock = Mutex()
    private var loaded: Stations? = null

    /** 点から [radius] メートル以内に駅があるか */
    suspend fun isNear(latitude: Double, longitude: Double, radius: Double): Boolean {
        val stations = lock.withLock {
            loaded ?: withContext(Dispatchers.Default) {
                val network = RailNetwork.load()
                val nodes = (0 until network.nodeCount).filter(network::isStation).sortedBy(network::latitude)
                Stations(DoubleArray(nodes.size) { network.latitude(nodes[it]) }, DoubleArray(nodes.size) { network.longitude(nodes[it]) })
            }.also { loaded = it }
        }
        val reach = radius / METERS_PER_DEGREE
        var i = stations.latitudes.binarySearch(latitude - reach).let { if (it < 0) -it - 1 else it }
        while (i < stations.latitudes.size && stations.latitudes[i] <= latitude + reach) {
            if (GeoMath.distance(latitude, longitude, stations.latitudes[i], stations.longitudes[i]) <= radius) return true
            i++
        }
        return false
    }

    private companion object {
        /** 緯度1度の長さより少し短く取り、端の駅を落とさない（メートル） */
        const val METERS_PER_DEGREE = 110_000.0
    }
}
