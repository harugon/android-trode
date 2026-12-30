package com.harugon.trode.service

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import com.harugon.trode.R
import com.harugon.trode.i18n.txt

/**
 * 記録（フォアグラウンドサービス）を動かすのに欠かせない権限
 *
 * サービスの起動前（ServiceStateManager）、サービス内、端末設定の警告（RecordingHealthMonitor）で
 * 同じ判定を使う。通知の権限は含めない: フォアグラウンドサービスは通知の権限がなくても動き、
 * 常駐通知が通知欄に出ないだけ。
 */
object RecordingPermissions {

    /**
     * 位置情報の許可を求める前に、同じ画面に必ず出す説明
     *
     * Google Play は、「位置情報」という言葉・バックグラウンドで使うこと（「閉じているときや使っていないときも」）・使う機能の3つを、
     * 許可の画面の直前に書くことを求めている。言い換えるときも、この3つを残す
     */
    val LOCATION_DISCLOSURE: String get() = txt(R.string.trode_collects_location_data_even_when)

    /** 足りない権限（空なら記録を始められる） */
    fun missing(context: Context): List<String> = buildList {
        val fine = isGranted(context, Manifest.permission.ACCESS_FINE_LOCATION)
        val coarse = isGranted(context, Manifest.permission.ACCESS_COARSE_LOCATION)
        if (!fine && !coarse) add(Manifest.permission.ACCESS_FINE_LOCATION)
        if (!isGranted(context, Manifest.permission.ACTIVITY_RECOGNITION)) add(Manifest.permission.ACTIVITY_RECOGNITION)
    }

    /** 正確な位置を求めるときは、おおよその位置も同時に要求する。通知は任意。 */
    fun requestForMissing(context: Context): Array<String> = buildList {
        if (!hasLocation(context)) {
            add(Manifest.permission.ACCESS_FINE_LOCATION)
            add(Manifest.permission.ACCESS_COARSE_LOCATION)
        }
        if (!hasActivityRecognition(context)) add(Manifest.permission.ACTIVITY_RECOGNITION)
    }.toTypedArray()

    fun allGranted(context: Context): Boolean = missing(context).isEmpty()

    /** 位置を記録できるか（正確な位置か、おおよその位置のどちらかがあれば記録できる） */
    fun hasLocation(context: Context): Boolean =
        isGranted(context, Manifest.permission.ACCESS_FINE_LOCATION) || isGranted(context, Manifest.permission.ACCESS_COARSE_LOCATION)

    fun hasActivityRecognition(context: Context): Boolean = isGranted(context, Manifest.permission.ACTIVITY_RECOGNITION)

    /**
     * おおよその位置だけを許可されているか（記録はできるが、滞在や経路の精度が落ちるので、正確な位置を勧める）
     */
    fun isApproximateOnly(context: Context): Boolean =
        !isGranted(context, Manifest.permission.ACCESS_FINE_LOCATION) && isGranted(context, Manifest.permission.ACCESS_COARSE_LOCATION)

    private fun isGranted(context: Context, permission: String): Boolean =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
}
