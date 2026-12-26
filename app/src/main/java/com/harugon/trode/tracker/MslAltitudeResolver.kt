package com.harugon.trode.tracker

import android.content.Context
import android.location.Location
import android.location.altitude.AltitudeConverter
import android.util.Log
import androidx.annotation.WorkerThread
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 海面からの高さと、その精度（メートル）
 *
 * @property accuracy 精度（高度の精度が付いていない測位では null）
 */
data class MslAltitude(val meters: Double, val accuracy: Float?)

/**
 * 測位の高さを、海面（ジオイド）からの高さにする
 *
 * Location.altitude は GPS の楕円体（WGS84）からの高さで、日本では海面からの高さ（標高）より 30〜40m ほど大きい。
 * - 測位に海面からの高さが付いていれば（端末・Play サービスが付けることがある）、その値を使う
 *   （楕円体からの高さとは別の値なので、楕円体からの高さが付いていない測位でも使う）
 * - なければ端末の換算表（AltitudeConverter。Android 14 から。端末の中の表を読むだけで通信しない）で求める
 * - どちらの高さもない測位・換算できなかった測位は null（楕円体からの高さはそのまま別に残す）
 *
 * スレッド: 換算表の読み込みはファイルを読むので、メインスレッドから呼ばない（TrackerController のキューから呼ぶ）。
 * 読み込んだ表は換算器が持っているので、2回目からは速い。
 */
@Singleton
class MslAltitudeResolver @Inject constructor(
    @ApplicationContext private val context: Context
) {
    companion object {
        private const val TAG = "MslAltitudeResolver"
    }

    private val converter by lazy { AltitudeConverter() }

    /** 換算に失敗したことをログに残したか（失敗が続いてもログを埋めない） */
    @Volatile
    private var loggedFailure = false

    @WorkerThread
    fun resolve(location: Location): MslAltitude? {
        // 海面からの高さは楕円体からの高さとは別の値なので、楕円体からの高さがなくても使う
        if (location.hasMslAltitude()) return location.toMslAltitude()
        // 換算には楕円体からの高さが要る
        if (!location.hasAltitude()) return null
        return try {
            // 受け取った測位は書き換えない（ほかの処理も同じものを読む）
            val copy = Location(location)
            synchronized(converter) { converter.addMslAltitudeToLocation(context, copy) }
            if (copy.hasMslAltitude()) copy.toMslAltitude() else null
        } catch (e: Exception) {
            // 換算表を読めない端末・緯度経度や高さが範囲の外の測位
            failed(e)
        } catch (e: LinkageError) {
            // 換算器のない環境（JVM のテストなど）。位置の保存は続ける
            failed(e)
        }
    }

    private fun failed(e: Throwable): MslAltitude? {
        if (!loggedFailure) {
            loggedFailure = true
            Log.w(TAG, "海面からの高さに換算できませんでした: ${e.message}")
        }
        return null
    }

    private fun Location.toMslAltitude() = MslAltitude(
        meters = mslAltitudeMeters,
        accuracy = if (hasMslAltitudeAccuracy()) mslAltitudeAccuracyMeters else null
    )
}
