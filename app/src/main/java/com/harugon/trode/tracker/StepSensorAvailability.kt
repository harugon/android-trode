package com.harugon.trode.tracker

/**
 * 歩数センサーを使えるか
 */
enum class StepSensorAvailability(val label: String) {
    AVAILABLE("使えます"),
    NO_SENSOR("この端末には歩数センサーがありません"),
    EXTERNAL_SENSOR("歩数センサーが接続した機器のもの（端末本体のものと確かめられない）なので使いません"),
    NO_PERMISSION("「身体活動」の権限がありません");

    companion object {
        /**
         * 使えるかを決める（android.* に依存しないため、JVMユニットテストで検証できる）
         *
         * 後から接続した機器のセンサー（dynamic sensor。Bluetooth の歩数計など）は端末本体のものではないので使わない。
         * ただし dynamic でないことは「本体由来」の証明にはならない（メーカーが接続したウォッチの歩数を
         * 本体のセンサーに混ぜる可能性は否定できない）ので、技術診断にセンサーの名前とメーカーを出している。
         */
        fun of(hasSensor: Boolean, isDynamicSensor: Boolean, hasPermission: Boolean): StepSensorAvailability = when {
            !hasSensor -> NO_SENSOR
            isDynamicSensor -> EXTERNAL_SENSOR
            !hasPermission -> NO_PERMISSION
            else -> AVAILABLE
        }
    }
}
