package com.harugon.trode.tracker

import com.google.android.gms.location.Priority

/**
 * 追跡システムの設定値
 *
 * 全ての定数をここに集約し、散らばりを防ぐ
 */
object TrackingConfig {

    // ═══════════════════════════════════════════════════════════
    // アクティビティタイプごとの位置取得間隔（ミリ秒）
    //
    // 歩行・走行は5秒、自転車・車/電車は3秒にする。
    // 歩行30秒・走行15秒・自転車10秒（点の間隔40〜50m）まで空けると、駐車場を歩いて往復しただけの動きが
    // 3〜4点の三角形になり、道路に沿った形が残らない。
    // 速い手段は点の間隔が広く、5秒では自転車で約25m・車で約60m空いて、点を直線で結ぶだけで角が削れる。
    // 直角の角を曲がるシミュレーションでは、5秒→3秒で角の削れが
    // 自転車・車とも1〜2m減り、それより短くしても0.3〜0.4mずつしか減らなかったので3秒にした。
    // 歩行は5秒でも点の間隔が約7mで、短くしてもほとんど変わらない。
    // 保存する点は自転車・車で約1.7倍になる。電池への影響は実機で確かめていない。
    // 3秒未満にするのは、Android Auto につなぎ、有線で給電しているときだけ（INTERVAL_VEHICLE_FAST）。
    // 3秒ちょうどでも届く間隔は前後するので、跳び判定は3秒未満の間隔でも3秒として速度を測る（StorageFilter）。
    // ═══════════════════════════════════════════════════════════

    const val INTERVAL_STILL = 60 * 1000L       // 静止: 1分
    const val INTERVAL_WALKING = 5 * 1000L      // 歩行: 5秒
    const val INTERVAL_RUNNING = 5 * 1000L      // 走行: 5秒
    const val INTERVAL_BICYCLE = 3 * 1000L      // 自転車: 3秒
    const val INTERVAL_VEHICLE = 3 * 1000L      // 車/電車: 3秒

    /**
     * Android Auto につなぎ、有線で給電している車の移動: 1秒（FastFixMonitor）
     *
     * 急カーブの続く道の形が残る。電池の心配がなく、車に乗っていると確かに分かるときだけにする。
     * 滞在・移動手段の判定は3秒ほどに間引いた点で行う（DenseFixes）。
     */
    const val INTERVAL_VEHICLE_FAST = 1 * 1000L

    /** 1秒ごとの測位を始めるまでに、条件がそろい続けている時間（接触不良・充電の切り替わりで何度も切り替えない） */
    const val FAST_FIX_HOLD_MS = 30_000L

    /** 端末が熱くなって3秒に戻したあと、熱が下がり続けていれば1秒に戻すまでの時間 */
    const val FAST_FIX_COOL_MS = 5 * 60_000L

    const val INTERVAL_UNKNOWN = 45 * 1000L     // 不明: 45秒

    // ═══════════════════════════════════════════════════════════
    // 位置取得優先度
    // ═══════════════════════════════════════════════════════════

    const val PRIORITY_HIGH = Priority.PRIORITY_HIGH_ACCURACY
    const val PRIORITY_BALANCED = Priority.PRIORITY_BALANCED_POWER_ACCURACY
    const val PRIORITY_LOW = Priority.PRIORITY_LOW_POWER

    /**
     * 静止中の優先度
     *
     * LOW_POWER は「都市レベル（〜10km）」の精度しか保証されず、
     * 滞在地点（自宅・職場など）の特定精度が大きく落ちる。
     * 静止中は取得間隔が長い（1分）ため、BALANCED（Wi-Fi測位で数十m）でも
     * 電池への影響は小さく、タイムラインの滞在判定の精度向上の方が大きい。
     */
    const val PRIORITY_STILL = Priority.PRIORITY_BALANCED_POWER_ACCURACY

    // ═══════════════════════════════════════════════════════════
    // AR（ActivityRecognition）関連
    // ═══════════════════════════════════════════════════════════

    /** AR更新間隔 */
    const val ACTIVITY_UPDATES_INTERVAL_MS = 10_000L

    /** AR更新が途絶えたと判断する閾値 */
    const val ACTIVITY_STALE_MS = 2 * 60 * 1000L

    // ═══════════════════════════════════════════════════════════
    // GPS昇格（連続証拠）関連
    // ═══════════════════════════════════════════════════════════

    /** モーション補正の最小間隔 */
    const val MOTION_REEVAL_INTERVAL_MS = 30 * 1000L

    /** 連続証拠とみなす時間窓 */
    const val MOTION_EVIDENCE_WINDOW_MS = 60_000L

    /** 昇格に必要な連続証拠数 */
    const val MOTION_EVIDENCE_REQUIRED = 2

    /**
     * 昇格に必要な、証拠を集め始めた位置からの最小の直線距離（メートル。精度の2倍の方が大きければそちら）
     *
     * 静止中の測位のぶれ（数m〜十数m）や単発の跳びで、移動モードへ昇格しないようにする。
     */
    const val PROMOTION_MIN_NET_DISTANCE_M = 25.0

    /** 昇格に必要な「直線距離 ÷ たどった距離」（行って戻る跳びはほぼ0になる） */
    const val PROMOTION_MIN_STRAIGHTNESS = 0.6

    // ═══════════════════════════════════════════════════════════
    // 動き出しの取りこぼし対策（プローブモード）
    // ═══════════════════════════════════════════════════════════

    /**
     * プローブ中の取得間隔
     *
     * 静止中に「動き出したかもしれない」兆候（モーションセンサー・位置のズレ・AR）を
     * 検知したら、確定を待たずに一時的に高頻度・高精度で測位する。
     * 動き出しの最初の数分を取りこぼさないための仕組み。
     */
    const val PROBE_INTERVAL_MS = 5_000L

    /** プローブを続ける時間（移動が確定すれば通常の移動モードへ引き継ぐ） */
    const val PROBE_DURATION_MS = 2 * 60 * 1000L

    /**
     * 他アプリが取得した位置を受け取る最短間隔
     *
     * 地図アプリのナビ中などは、追加の電池消費なしに高頻度の位置が得られる。
     * 取得間隔がこれより短い手段（自転車・車の3秒）では、取得間隔の方を使う（SensorCollector）。
     */
    const val FASTEST_INTERVAL_MS = 5_000L

    /** 静止中、滞在中心からこの距離以上離れた位置が来たら出発の兆候（メートル） */
    const val DEPARTURE_DISTANCE_M = 80.0

    /** 静止中、精度の良いGPS速度がこれを超えたら出発の兆候（m/s、約5km/h） */
    const val DEPARTURE_SPEED_MPS = 1.4f

    /** 出発判定に使う位置の精度上限（メートル） */
    const val DEPARTURE_MAX_ACCURACY_M = 50f

    /**
     * プローブの空振り判定までの時間
     *
     * 家の中を歩き回っただけでもモーションセンサーは反応する。
     * この時間内に移動の兆候（滞在中心から離れる・歩く速さ以上）がなければ早めに終了する。
     */
    const val PROBE_EARLY_EXIT_MS = 60_000L

    /** プローブ中に「動きあり」とみなす最小の移動距離（メートル）。出発判定より小さく取る */
    const val PROBE_MOVEMENT_DISTANCE_M = 40.0

    /** プローブ中に「動きあり」とみなすGPS速度（m/s） */
    const val PROBE_MOVEMENT_SPEED_MPS = 0.8f

    /** プローブが空振りした後、モーションセンサーの反応を無視する時間 */
    const val PROBE_FALSE_ALARM_COOLDOWN_MS = 3 * 60 * 1000L

    /**
     * 「静止を確認できた」とみなすのに必要な、プローブ中の精度の良い採用点の数
     *
     * 精度は DEPARTURE_MAX_ACCURACY_M 以内。5秒間隔なら空振り判定までの1分で十数点届くはずなので、
     * これに届かないときは未測位・精度不足で判断できなかったとみなす。
     */
    const val PROBE_MIN_GOOD_FIXES = 3

    /** 判断不能で終わったプローブの後、再試行を許すまでの待ち（1回目だけ。続いたら空振りと同じ待ち） */
    const val PROBE_INCONCLUSIVE_COOLDOWN_MS = 60 * 1000L

    /** 判断不能で終わったプローブを短い待ちで再試行する回数 */
    const val PROBE_INCONCLUSIVE_RETRIES = 1

    /**
     * 位置のズレをきっかけにしたプローブの再実行間隔
     *
     * 屋内のWi-Fi測位のぶれで何度もプローブが走り、電池を消費するのを防ぐ。
     * モーションセンサー・ARがきっかけの場合はこの制限を受けない。
     */
    const val LOCATION_PROBE_COOLDOWN_MS = 5 * 60 * 1000L

    /** 参照点の再設定に使う点の精度上限（GPS品質の点同士でのみ行う） */
    const val REANCHOR_MAX_ACCURACY_M = 30f

    /** モーションセンサー（Significant Motion）の再登録までの待ち時間 */
    const val MOTION_TRIGGER_REARM_DELAY_MS = 30_000L

    // ═══════════════════════════════════════════════════════════
    // 降格ゲート関連
    // ═══════════════════════════════════════════════════════════

    /** 降格を適用するまでの安定時間 */
    const val DOWNGRADE_HOLD_MS = 60_000L

    /** 降格を適用するまでの安定回数 */
    const val DOWNGRADE_STABLE_COUNT = 3

    /**
     * 静止への降格に必要な安定時間
     *
     * 信号待ち（30秒〜1分半）で静止モードに落ちると、発進直後を取りこぼす。
     * 静止への降格だけは「時間」と「回数」の両方を満たすまで待つ。
     */
    const val DOWNGRADE_TO_STILL_HOLD_MS = 2 * 60 * 1000L

    /**
     * 行動認識が届かないまま、位置も動いていなければ静止に切り替えるまでの時間
     *
     * 端末が長く静止すると、Play 開発者サービスは電池の節約のために行動認識を止めることがある。静止への降格に要る回数を
     * 受け取る前に止まると、車・歩行のまま何時間も高頻度で測り続けてしまう。
     */
    const val AR_SILENT_TO_STILL_MS = 30 * 60 * 1000L

    /** 精度の良い位置がこれより長く届かなければ、その間も動いていなかったとはみなさない */
    const val SETTLED_MAX_GAP_MS = 5 * 60 * 1000L

    // ═══════════════════════════════════════════════════════════
    // 速度閾値（m/s）
    // ═══════════════════════════════════════════════════════════

    const val SPEED_STILL_MAX_MPS = 0.3f
    const val SPEED_WALKING_MAX_MPS = 1.8f
    const val SPEED_RUNNING_MAX_MPS = 3.5f
    const val SPEED_BICYCLE_MAX_MPS = 7.0f

    // ═══════════════════════════════════════════════════════════
    // ジオコード関連
    // ═══════════════════════════════════════════════════════════

    /** ジオコードのタイムアウト */
    const val GEOCODER_TIMEOUT_MS = 3000L

    /** ジオコードの精度閾値（メートル） */
    const val GEOCODE_ACCURACY_THRESHOLD = 50f

    /** ジオコードの最小間隔（ミリ秒） */
    const val GEOCODE_MIN_INTERVAL_MS = 30 * 60 * 1000L

    /** ジオコードの最小距離（メートル） */
    const val GEOCODE_MIN_DISTANCE_M = 100.0

    /** ジオコードに必要な静止時間（ミリ秒） */
    const val GEOCODE_MIN_STILL_DURATION_MS = 3 * 60 * 1000L

    // ═══════════════════════════════════════════════════════════
    // STILL位置リスト関連
    // ═══════════════════════════════════════════════════════════

    /** 静止中に保持する位置の最大数 */
    const val STILL_LOCATIONS_MAX = 50

    // ═══════════════════════════════════════════════════════════
    // 死活監視関連
    // ═══════════════════════════════════════════════════════════

    /** 位置更新が止まったと判断する閾値（再リクエスト発動） */
    const val LOCATION_STALE_THRESHOLD_MS = 3 * 60 * 1000L
}
