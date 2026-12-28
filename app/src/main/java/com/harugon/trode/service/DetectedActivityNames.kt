package com.harugon.trode.service

import com.google.android.gms.location.DetectedActivity
import com.harugon.trode.data.local.ActivityEntity
import org.json.JSONArray
import org.json.JSONObject

/** 行動認識の種類（数値）と、保存する名前の対応 */
internal object DetectedActivityNames {
    /**
     * 公式の説明にない、「乗り物」の細かい種類（Play サービスのライブラリの中では名前が付いている）
     *
     * ほかのアプリにも届くかは分からないので、届いたら「乗り物」として扱い、候補の JSON に細かい名前を残す
     * （技術診断で数を見る。電車か車かの判定にはまだ使わない）。
     */
    private val VEHICLE_SUBTYPES = mapOf(16 to ActivityEntity.DETAIL_ROAD_VEHICLE, 17 to ActivityEntity.DETAIL_RAIL_VEHICLE)

    /** 行動タイプの数値を英語文字列定数に変換 */
    fun typeOf(type: Int): String = when (type) {
        DetectedActivity.STILL -> ActivityEntity.TYPE_STILL
        // ON_FOOT（徒歩か走行か未確定）は歩行として扱う。
        // UNKNOWN にすると、歩き出しを検知しても取得頻度が上がらない
        DetectedActivity.WALKING, DetectedActivity.ON_FOOT -> ActivityEntity.TYPE_WALKING
        DetectedActivity.RUNNING -> ActivityEntity.TYPE_RUNNING
        DetectedActivity.ON_BICYCLE -> ActivityEntity.TYPE_ON_BICYCLE
        DetectedActivity.IN_VEHICLE, in VEHICLE_SUBTYPES -> ActivityEntity.TYPE_IN_VEHICLE
        else -> ActivityEntity.TYPE_UNKNOWN
    }

    /**
     * 上位3件の確率分布をJSON形式で生成（confidence < 10 のものは除外）
     *
     * 乗り物の細かい種類は、上位3件に入らなくても・信頼度が低くても残す（届くかどうかを確かめるため）。
     */
    fun candidatesJson(activities: List<DetectedActivity>): String? {
        val (detailed, basic) = activities.partition { it.type in VEHICLE_SUBTYPES }
        val shown = basic.filter { it.confidence >= 10 }.sortedByDescending { it.confidence }.take(3) + detailed
        if (shown.isEmpty()) return null
        val array = JSONArray()
        for (activity in shown) {
            array.put(
                JSONObject()
                    .put("type", VEHICLE_SUBTYPES[activity.type] ?: typeOf(activity.type))
                    .put("confidence", activity.confidence)
            )
        }
        return array.toString()
    }
}
