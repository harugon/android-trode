package com.harugon.trode.analytics

/**
 * 利用状況として送る項目。知りたいことから決めた 4 種類だけ。
 *
 * - screen_view: どの画面が使われているか
 * - setup_step: 初期設定のどこで止まるか
 * - feature_use: どの機能が使われ、うまくいっているか
 * - health_check: 記録がどのくらい途切れ、判定がどのくらい直されているか（1 日 1 回、前の 24 時間のまとめ）
 *
 * 引数の値は、この enum の決まった語と、回数のおおよその範囲（[countRange]）だけ。文字列や数値を受け取る口を作らないので、
 * 位置・場所の名前・検索した言葉・日付などは入れられない。
 */
sealed interface AnalyticsEvent {
    val name: String
    val params: Map<String, String>

    data class ScreenView(val screen: Screen) : AnalyticsEvent {
        override val name get() = "screen_view"
        override val params get() = mapOf("screen_name" to screen.value)
    }

    data class SetupStep(val step: Step, val result: StepResult) : AnalyticsEvent {
        override val name get() = "setup_step"
        override val params get() = mapOf("step" to step.value, "result" to result.value)
    }

    data class FeatureUse(val feature: Feature, val result: UseResult, val method: Method? = null) : AnalyticsEvent {
        override val name get() = "feature_use"
        override val params get() = buildMap {
            put("feature", feature.value)
            put("result", result.value)
            method?.let { put("method", it.value) }
        }
    }

    /**
     * @property total 数えた数（記録は時間、移動の判定・場所の名前は件数）
     * @property failed そのうち、途切れた時間・直された移動・名前が付かなかった滞在の数
     */
    data class HealthCheck(
        val target: Target,
        val total: Int,
        val failed: Int,
        val reason: Reason? = null
    ) : AnalyticsEvent {
        override val name get() = "health_check"
        override val params get() = buildMap {
            put("target", target.value)
            put("result", healthResult(total, failed))
            put("count_range", countRange(total))
            put("failed_range", countRange(failed))
            reason?.let { put("reason", it.value) }
        }
    }

    enum class Screen(val value: String) {
        TIMELINE("timeline"), PLACES("places"), STATS("stats"), SETTINGS("settings"), SEARCH("search"), ASK("ask"),
        PLACE_DETAIL("place_detail"), HERE("here"), YEAR_RECAP("year_recap"), QUALITY("quality"), DIAGNOSTICS("diagnostics"),
        BACKUP("backup"), IMPORT("import"), EXPORT("export"), EDIT_HISTORY("edit_history"), PRIVACY("privacy"), MAP_STYLE("map_style")
    }

    enum class Step(val value: String) {
        WELCOME("welcome"), LOCATION("location"), NOTIFICATIONS("notifications"), BACKGROUND("background"),
        BATTERY("battery"), MAKER("maker"), REGION("region"), START("start"), FINISH("finish")
    }

    enum class StepResult(val value: String) { SHOWN("shown"), DONE("done"), SKIPPED("skipped"), DENIED("denied") }

    enum class Feature(val value: String) {
        SEARCH("search"), ASK("ask"), EXPORT("export"), BACKUP("backup"), CORRECT_TRIP("correct_trip"), CORRECT_PLACE("correct_place")
    }

    enum class UseResult(val value: String) { OK("ok"), FAILED("failed"), NOT_FOUND("not_found") }

    enum class Target(val value: String) { RECORDING("recording"), TRIP_DETECTION("trip_detection"), PLACE_NAME("place_name") }

    /** 方式。質問の読み方と、移動手段を直したときの直す前の種類 */
    enum class Method(val value: String) {
        ON_DEVICE("on_device"), RULES("rules"),
        WALKING("walking"), RUNNING("running"), BICYCLE("bicycle"), VEHICLE("vehicle")
    }

    /** 記録が途切れた理由（いちばん長く途切れたもの） */
    enum class Reason(val value: String) {
        DEVICE_OFF("device_off"), CRASH("crash"), PROCESS_KILLED("process_killed"), SETTING("setting"), UNKNOWN("unknown")
    }

    companion object {
        /** 回数はそのまま送らず、範囲にする */
        fun countRange(n: Int): String = when {
            n <= 0 -> "0"
            n < 10 -> "1_9"
            n < 50 -> "10_49"
            n < 200 -> "50_199"
            else -> "200_plus"
        }

        fun healthResult(total: Int, failed: Int): String = when {
            total <= 0 -> "not_used"
            failed <= 0 -> "ok"
            failed * 2 < total -> "some_failed"
            else -> "mostly_failed"
        }
    }
}
