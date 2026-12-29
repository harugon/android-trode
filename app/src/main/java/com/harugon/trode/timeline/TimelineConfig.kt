package com.harugon.trode.timeline

/**
 * タイムラインエンジンの閾値
 *
 * ================================================================================
 * 設計思想
 * ================================================================================
 *
 * 「滞在（Visit）」を先に確定させ、その間を「移動（Trip）」とする。
 *
 * 各値はGPS/Wi-Fi測位の実測的な誤差特性に合わせている:
 * - 屋内Wi-Fi測位: 精度 15〜40m、ドリフト幅 〜80m
 * - 屋外GPS: 精度 3〜15m
 * - 屋内GPS: 時折 100〜300m の跳び（数分以内に戻る）
 */
object TimelineConfig {

    // ============================================================
    // 入力点の前処理
    // ============================================================

    /** これより精度が悪い点はタイムライン計算に使わない（メートル） */
    const val MAX_ACCURACY_M = 100f

    /** 現在時刻より未来として許容する範囲（端末の時計のずれ対策） */
    const val FUTURE_TOLERANCE_MS = 2 * 60 * 1000L

    /** accuracy が null の点に仮定する精度（メートル） */
    const val ASSUMED_ACCURACY_M = 50f

    /** スパイク（行って即戻る外れ点）とみなす最小の跳び距離（メートル） */
    const val SPIKE_MIN_DISTANCE_M = 120.0

    /** スパイク判定: 往復の見かけ速度がこれを超えたら物理的にありえない（m/s） */
    const val SPIKE_MIN_SPEED_MPS = 8.0

    /** スパイク判定: 前後の点同士がこの比率以内に収まっていれば「戻った」とみなす */
    const val SPIKE_RETURN_RATIO = 0.35

    /**
     * 連続した跳び（バースト）として一度に除去する最大点数
     *
     * マルチパス（ビル反射）では2〜3点続けて同じ方向に跳ぶことがある。
     */
    const val BURST_MAX_POINTS = 3

    /** 跳んでいる時間の上限。これより長い寄り道は実際の移動とみなす */
    const val BURST_MAX_DURATION_MS = 60 * 1000L

    /**
     * 跳びに入る/戻る見かけの速度が、前後の点同士の速度の何倍を超えたら跳びとみなすか
     *
     * 本物の直角の曲がり角では、前後の点同士の速度（進み具合）が実際の速度の約0.7倍以上あるため、
     * 2倍なら曲がり角を誤って消さない。
     */
    const val BURST_SPEED_RATIO = 2.0

    /** GPS速度（ドップラー）が見かけの速度と一致するとみなす許容比率 */
    const val BURST_DOPPLER_TOLERANCE = 0.4

    // ── 歩数では届かない跳び（歩いているとき。[TimelineEngine.removeStepJumps]） ──

    /** 跳びとみなす、行き・帰りそれぞれの最小の距離（メートル） */
    const val STEP_JUMP_MIN_DISTANCE_M = 60.0

    /** 跳んでから戻るまでの時間の上限 */
    const val STEP_JUMP_MAX_DURATION_MS = 3 * 60 * 1000L

    /** 歩いていたとみなす、1分あたりの歩数（立ち止まりを含む街歩き） */
    const val STEP_JUMP_MIN_CADENCE = 20.0

    /** 1歩で進む距離の上限（メートル。速歩でも0.9mほど） */
    const val MAX_STRIDE_M = 1.0

    /** 2点の精度を合わせた値に掛けて、測位の誤差として見込む倍率 */
    const val STEP_JUMP_ERROR_RATIO = 1.5

    /** 歩ける距離と誤差を引いて、なお残っていなければならない距離（メートル） */
    const val STEP_JUMP_MIN_EXCESS_M = 30.0

    /** 歩数がまとめて届くことを見込んで広げる時間 */
    const val STEP_JUMP_MARGIN_MS = 10 * 1000L

    /** 乗り物での往復とみなすGPS速度（m/s。跳んだ点の半分以上にあれば残す） */
    const val STEP_JUMP_RIDE_SPEED_MPS = 4f

    /** 歩数が分からないとき、つながったままの跳びとみなす、誤差を引いた距離（メートル。[TimelineEngine.removeHeldJumps]） */
    const val HELD_JUMP_MIN_EXCESS_M = 100.0

    // ============================================================
    // 滞在検出（Stay-point detection）
    // ============================================================

    /**
     * 滞在と認める最小時間（設定の「滞在とみなす時間」の標準）
     *
     * コンビニや給油のような短い立ち寄りも拾えるよう、短めにする（拾えなかった滞在は一覧に出ず気づきにくいが、
     * 余計な滞在は見れば分かり、「移動の一部にする」で直せる）。信号の1周は長くても3分ほどで、赤だけならこれより短い。
     */
    const val STAY_MIN_DURATION_MS = 3 * 60 * 1000L

    /** 滞在半径の下限（メートル） */
    const val STAY_RADIUS_MIN_M = 50.0

    /** 滞在半径の上限（メートル）。精度の悪い点でも無制限に広げない */
    const val STAY_RADIUS_MAX_M = 150.0

    /** 滞在半径 = 精度 + このマージン（下限・上限でクランプ） */
    const val STAY_RADIUS_ACCURACY_MARGIN_M = 20.0

    /**
     * 滞在中の一時的な「はみ出し」を許容する最大時間
     *
     * 屋内でGPSが一瞬だけ100m以上跳ぶことがあるため、
     * この時間内に半径内へ戻ってくれば滞在を継続する。
     * 点の数では打ち切らない（記録の間隔は移動手段・単発の測位・他アプリからの位置で変わり、
     * 5秒ごとなら4点＝20秒の跳びでも滞在が途切れていた）。
     */
    const val EXCURSION_MAX_DURATION_MS = 3 * 60 * 1000L

    /** 出発とみなすGPS速度（m/s）。末尾のはみ出しでも、これを超えていれば滞在に含めない */
    const val DEPARTURE_SPEED_MPS = 1.4

    /** 出発判定に使う点の精度上限（メートル） */
    const val DEPARTURE_MAX_ACCURACY_M = 50f

    /** はみ出しとして許容する最大距離（メートル）。これを超えたら即座に出発扱い */
    const val EXCURSION_MAX_DISTANCE_M = 300.0

    /**
     * 滞在の中心が動ける範囲（滞在半径に対する倍率、最初の点から測る）
     *
     * 精度で重み付けした重心は新しい点に少しずつ引っ張られるため、ゆっくり歩き続けると
     * 滞在が数百mに伸びてしまう。最初の点から半径×この倍率を超える点は、その滞在に含めない。
     */
    const val STAY_DRIFT_CAP_FACTOR = 1.5

    /**
     * 滞在の両端で、到着・出発の途中とみなすGPS速度（m/s）
     *
     * 止まっているときのGPS速度はおおむね0.5m/s未満。ゆっくり歩く速さ（約1m/s）より少し下に取る。
     */
    const val STAY_EDGE_MOVING_SPEED_MPS = 0.8f

    /**
     * 末尾のはみ出しを出発とみなす、続けて動いている点（[STAY_EDGE_MOVING_SPEED_MPS] 以上）の数
     *
     * 滞在の端から外した動いている点を、[DEPARTURE_SPEED_MPS] 未満だからと滞在に戻すと、
     * ゆっくり歩く出発（0.8〜1.4m/s）が半径の2倍を出るまで（1m/sで約100秒）表示されない。
     * 1点だけなら、止まっているときのGPS速度の揺れとして滞在に戻す。
     */
    const val DEPARTURE_MIN_MOVING_FIXES = 2

    // ============================================================
    // 滞在の結合
    // ============================================================

    /** 中心がこの距離以内の連続した滞在は同じ場所とみなす（メートル） */
    const val VISIT_MERGE_DISTANCE_M = 100.0

    /** 間の移動がこの距離以内しか離れていなければドリフトとみなして結合（メートル） */
    const val VISIT_MERGE_MAX_EXCURSION_M = 250.0

    /** 間の移動がこの時間以内なら距離に関係なく結合 */
    const val VISIT_MERGE_MAX_GAP_MS = 3 * 60 * 1000L

    /** 前後の滞在と同じ場所での位置のずれとみなす、短い滞在の長さの上限（[TimelineEngine.dropDriftStays]） */
    const val DRIFT_STAY_MAX_MS = 5 * 60 * 1000L

    // ── 階の移動で滞在を分ける（[TimelineEngine.separateByHeight]） ──

    /** 別の階にいた間、横にもこれ以上離れていれば別の場所とみなす（メートル。同じ建物の中の測位のずれより大きく取る） */
    const val HEIGHT_MIN_DISTANCE_M = 60.0

    /** 横の離れ方を測る点の精度上限（メートル）と、要る数 */
    const val HEIGHT_MAX_ACCURACY_M = 50f
    const val HEIGHT_MIN_POINTS = 3

    /** 別の階へ移る前後に歩いた歩数の下限（歩数を数えていなければ分けない） */
    const val HEIGHT_MIN_STEPS = 40.0

    /** 階を移ったあとの滞在の候補を、歩き回っていただけとみなす1分あたりの歩数 */
    const val STROLL_MIN_CADENCE = 40.0

    /** 階を移る前から歩数を数え始める時間（エレベーターまで歩く分）。あとで歩数が途切れたときは、移ったあともこの時間だけを見る */
    const val HEIGHT_APPROACH_MS = 2 * 60 * 1000L

    // ── 近所の散歩を滞在から分ける（[TimelineEngine.separateWalks]） ──

    /** 滞在の中心からこれ以上離れた点を「離れていた」とみなす（メートル。屋内の測位のずれより大きく取る） */
    const val WALK_AWAY_M = 60.0

    /** 離れていた時間の下限。これより短い用事（ごみ出しなど）は滞在のままにする */
    const val WALK_MIN_DURATION_MS = 5 * 60 * 1000L

    /** 散歩とみなすのに要る、精度の良い点（[GPS_SPEED_MAX_ACCURACY_M] 以下）の数 */
    const val WALK_MIN_POINTS = 5

    /** 散歩で実際に届いた距離の下限（メートル）と、そこまで離れた点の数 */
    const val WALK_MIN_REACH_M = 80.0
    const val WALK_MIN_FAR_POINTS = 3

    /**
     * 精度の良い点のうち、動いている速さの点の割合の下限
     *
     * 歩いている間は半分ほどの点に歩く速さが付き、止まったままの位置のずれではほとんど付かない。
     * 歩数でも歩いていたと分かるときは少なくてよいが、歩数がなければ多く求める。
     */
    const val WALK_MIN_MOVING_WITH_STEPS = 0.15
    const val WALK_MIN_MOVING_WITHOUT_STEPS = 0.4

    // ============================================================
    // 移動（Trip）
    // ============================================================

    /**
     * 移動として残す最小距離（メートル）
     *
     * これ未満の移動は、滞在と滞在の境目にできた切れ端として隣の滞在に吸収する。
     */
    const val MIN_TRIP_DISTANCE_M = 20.0

    /** 移動として残す最小時間 */
    const val MIN_TRIP_DURATION_MS = 30 * 1000L

    /** 移動中にこれ以上記録が途切れたら「記録なし」区間を挿入 */
    const val DATA_GAP_MS = 20 * 60 * 1000L

    // ============================================================
    // 地下鉄・トンネルの推定
    // ============================================================

    /**
     * 推定の根拠にする粗い測位の精度上限（メートル）
     *
     * 地下では GPS が使えず、基地局・駅Wi-Fiによる精度100m超の測位だけが届く。
     * 保存時には精度不足として却下されるが、生データとして残っているので
     * 「地下にいた証拠」として使う。数km超は位置の手がかりにならないので除く。
     */
    const val COARSE_MAX_ACCURACY_M = 5000f

    /** この時間以上記録が空き、粗い測位が続いていれば推定の対象にする */
    const val INFER_MIN_GAP_MS = 4 * 60 * 1000L

    /** 推定する空白の上限（これより長い空白は推定しない） */
    const val INFER_MAX_GAP_MS = 3 * 60 * 60 * 1000L

    /** 空白の前後がこれ以上離れていれば移動していたとみなす（メートル） */
    const val INFER_MIN_DISTANCE_M = 1000.0

    /** 推定する平均速度の範囲（m/s）。乗り換えの徒歩込みの地下鉄〜トンネル内の新幹線 */
    const val INFER_MIN_SPEED_MPS = 2.5
    const val INFER_MAX_SPEED_MPS = 90.0

    /** 推定に必要な粗い測位の点数（前後を結ぶ線の近くにあるもの） */
    const val INFER_MIN_COARSE_POINTS = 2

    /** 粗い測位が前後を結ぶ線の近くにあるとみなす余裕（精度に加える、メートル） */
    const val INFER_CORRIDOR_MARGIN_M = 1000.0

    /** 移動手段の区間として認める最小時間 */
    const val MODE_MIN_DURATION_MS = 2 * 60 * 1000L

    /** 歩数がほぼ 0 なら隣の乗り物・自転車の一部にする、短い徒歩の最長時間 */
    const val STEPLESS_WALK_MAX_DURATION_MS = 5 * 60 * 1000L

    /**
     * これより少ない1分あたりの歩数なら、歩いていないとみなす
     *
     * 実際の徒歩は1分あたり中央値 83歩・下位10% でも 59歩。乗り物 2歩・滞在 1歩（1台の端末で45日分）。
     * 自転車はペダルの動きも歩数に数えるので中央値 48歩あり、自転車の判定には使わない。
     */
    const val STEPLESS_WALK_MAX_STEPS_PER_MIN = 10.0

    /** 乗り物と徒歩の境目を歩き始め・歩き終わりに合わせるとき、まだ歩いていないとみなす歩数（降りる動作・数えまちがいの分） */
    const val STEP_EDGE_MAX_STEPS = 5.0

    /** 境目を動かす最小の時間（これより短いずれは直さない） */
    const val STEP_EDGE_MIN_DURATION_MS = 20 * 1000L

    /** 移動手段を推定する際の速度ウィンドウ（前後） */
    const val MODE_WINDOW_MS = 60 * 1000L

    /**
     * 移動手段を推定する速度の分布で、1ステップに与える重みの下限（時間）
     *
     * 通常の記録間隔（移動中・プローブは3〜5秒）のステップはどれも1点として数え、
     * これより長く空いたステップ（地下鉄の駅の間など）だけを、空いた時間に応じて重くする。
     * すべてを時間で重み付けすると、記録間隔の違いで徒歩と電車の境目がずれるため。
     */
    const val MODE_STEP_MIN_WEIGHT_MS = 30 * 1000L

    /** 移動手段推定でARサンプルを参照する範囲（前後） */
    const val MODE_AR_WINDOW_MS = 90 * 1000L

    /** 速度計算に使う最小時間差（短いと誤差が増幅される） */
    const val MIN_SPEED_DT_MS = 3000L

    /**
     * GPS速度がない点の速度を、距離/時間で測るときの基準の長さ（これ以上前の点から測る）
     *
     * 移動中は5秒ごとに測位するため、点の間で測ると誤差10mが2m/sになる。30秒なら約0.3m/s。
     */
    const val SPEED_BASELINE_MS = 30 * 1000L

    /** GPS速度（ドップラー）を信頼する精度上限（メートル） */
    const val GPS_SPEED_MAX_ACCURACY_M = 40f

    /**
     * GPS速度（ドップラー）をステップの速度に使う、点の間隔の上限
     *
     * 通常の記録間隔（静止中の60秒まで）を超えて空いたステップでは、終点の瞬間の速度ではなく距離/時間を使う。
     */
    const val GPS_SPEED_MAX_STEP_MS = 60 * 1000L

    /** 距離積算時、この距離未満の揺れは移動としてカウントしない（メートル） */
    const val DISTANCE_JITTER_MIN_M = 15.0

    // ============================================================
    // 速度による移動手段の境界（m/s）
    // ============================================================

    /** 歩行の中央値速度の上限（約8km/h） */
    const val WALK_MEDIAN_MAX_MPS = 2.2

    /** 歩行の上位速度（p85）の上限（約14km/h） */
    const val WALK_P85_MAX_MPS = 4.0

    /** 走行の中央値速度の範囲 */
    const val RUN_MEDIAN_MIN_MPS = 1.8
    const val RUN_MEDIAN_MAX_MPS = 6.0

    /** 自転車の中央値速度の上限（約27km/h） */
    const val BIKE_MEDIAN_MAX_MPS = 7.5

    /** 自転車の上位速度（p85）の上限（約36km/h） */
    const val BIKE_P85_MAX_MPS = 10.0

    /** これを超える上位速度は自転車ではありえない（約43km/h） */
    const val VEHICLE_P85_MIN_MPS = 12.0

    /** ARの判定を採用するのに必要な得票率 */
    const val AR_DOMINANCE_RATIO = 0.4

    // ============================================================
    // 表示
    // ============================================================

    /** 最後の点がこの時間以内なら「現在進行中」とみなす */
    const val ONGOING_THRESHOLD_MS = 15 * 60 * 1000L

    /** 日付の境界をまたぐ滞在を正しく検出するため、前日分をこの時間だけ読み込む */
    const val DAY_LOOKBACK_MS = 12 * 60 * 60 * 1000L

    /** 翌日分をこの時間だけ読み込む（日付末尾の滞在終了を確定させる） */
    const val DAY_LOOKAHEAD_MS = 3 * 60 * 60 * 1000L
}

/**
 * ユーザーが設定画面で調整できるタイムライン判定のパラメータ
 *
 * 既定値は TimelineConfig と同じ。設定を変えると、まだ確定していない日（今日など）はすぐ再計算される。
 * 確定した日は保存した判定のまま変わらず、「過去の日にも適用」（TimelineMaterializer.rebuildFinalizedDays）で作り直す。
 *
 * @property stayMinDurationMs 滞在とみなす最短時間
 * @property maxAccuracyM タイムライン計算に使う位置の精度上限（メートル）
 * @property smoothing 移動経路を平滑化するか
 */
data class TimelineParams(
    val stayMinDurationMs: Long = TimelineConfig.STAY_MIN_DURATION_MS,
    val maxAccuracyM: Float = TimelineConfig.MAX_ACCURACY_M,
    val smoothing: Boolean = true
)
