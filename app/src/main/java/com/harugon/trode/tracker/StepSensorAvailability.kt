package com.harugon.trode.tracker

import androidx.annotation.StringRes
import com.harugon.trode.R
import com.harugon.trode.i18n.txt

/**
 * 歩数センサーを使えるか
 */
enum class StepSensorAvailability(@param:StringRes private val labelRes: Int) {
    AVAILABLE(R.string.available),
    NO_SENSOR(R.string.this_device_has_no_step_sensor),
    EXTERNAL_SENSOR(R.string.the_step_sensor_isnt_used_because_it),
    NO_PERMISSION(R.string.the_physical_activity_permission_isnt);

    val label: String get() = txt(labelRes)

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
