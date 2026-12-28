package com.harugon.trode.ui.replay

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.harugon.trode.ui.DayReplay
import com.harugon.trode.ui.ReplayFrame
import com.harugon.trode.ui.ReplaySpeed
import java.time.LocalDate

/**
 * 1日のリプレイの状態
 *
 * 画面を回しても続けられるよう、画面ではなく MainViewModel が持つ（再生専用画面は Activity を作り直しても戻る）。
 * 再生している実際の時刻（[time]）は毎フレーム変わるので、読むのは操作カードと地図の中だけにする
 * （画面の上の方で読むと、毎フレーム画面全体を組み立て直してしまう。TripCursor と同じ考え方）。
 *
 * @param initialMode 初めの見せ方（設定に保存したもの）
 * @param initialAutoZoom 縮尺を自動で変えるか（設定に保存したもの）
 * @param initialSpeed ナビ以外の再生の速さ（設定に保存したもの）
 * @param initialNavigationSpeed ナビの再生の速さ（設定に保存したもの）
 * @param initialRouteStyle 経路の描き方（設定に保存したもの）
 */
@Stable
class DayReplayState(
    initialMode: ReplayViewMode = ReplayViewMode.DEFAULT,
    initialAutoZoom: Boolean = true,
    initialSpeed: ReplaySpeed = ReplaySpeed.DEFAULT,
    initialRouteStyle: ReplayRouteStyle = ReplayRouteStyle.DEFAULT,
    initialNavigationSpeed: ReplaySpeed = initialSpeed
) {
    /** 再生している実際の時刻（null ならリプレイしていない） */
    var time: Long? by mutableStateOf(null)

    /** リプレイしているか（[time] とは別に持つ。画面の上の方で読んでも、毎フレームは組み立て直さない） */
    var active: Boolean by mutableStateOf(false)
        private set
    var playing: Boolean by mutableStateOf(false)

    /** シークのつまみを動かしている途中か（その間は再生中でも時刻を進めない。指の位置と取り合わない） */
    var seeking: Boolean by mutableStateOf(false)

    /** 経路の描き方（これから進む先を明るく / 通った経路を描いていく） */
    var routeStyle: ReplayRouteStyle by mutableStateOf(initialRouteStyle)

    /** 地図の見せ方 */
    var viewMode: ReplayViewMode by mutableStateOf(initialMode)
        private set

    private var otherSpeed: ReplaySpeed by mutableStateOf(initialSpeed)
    private var navigationSpeed: ReplaySpeed by mutableStateOf(initialNavigationSpeed)

    /** 今の見せ方の再生の速さ（道を進むナビと、1日を振り返るほかの見せ方とで、別々に覚える） */
    var speed: ReplaySpeed
        get() = if (viewMode == ReplayViewMode.NAVIGATION) navigationSpeed else otherSpeed
        set(value) {
            if (viewMode == ReplayViewMode.NAVIGATION) navigationSpeed = value else otherSpeed = value
        }

    /** 今の見せ方で選べる速さ */
    val speedChoices: List<ReplaySpeed>
        get() = if (viewMode == ReplayViewMode.NAVIGATION) ReplaySpeed.NAVIGATION_CHOICES else ReplaySpeed.CHOICES

    /** カメラが印を追っているか（指で地図を動かす・回すと false。「追尾に戻る」・見せ方の切り替えで true） */
    var following: Boolean by mutableStateOf(true)
        private set

    /** 縮尺を自動で変える設定 */
    var autoZoom: Boolean by mutableStateOf(initialAutoZoom)
        private set

    /** この再生の間、指で縮尺を変えたか（自動の縮尺を止める。設定は変えない） */
    var manualZoom: Boolean by mutableStateOf(false)
        private set

    /** カメラを向け直す操作のたびに増える（見せ方の切り替え・追尾に戻る・自動ズームの切り替え・最初から再生） */
    var cameraRequest: Int by mutableIntStateOf(0)
        private set

    /** 再生を始めるたびに増える（カメラが前の再生の続きの値を使わない） */
    var sessionId: Int by mutableIntStateOf(0)
        private set

    /** 再生している日（日を変えたらやめる。画面を回しただけではやめない） */
    var sessionDate: LocalDate? by mutableStateOf(null)
        private set

    /** 端末でアニメーションを止めているか（画面から伝える。シネマの演出を控える。リプレイそのものは使える） */
    var reduceMotion: Boolean by mutableStateOf(false)

    /** 縮尺を今、自動で変えるか */
    val zoomsAutomatically: Boolean get() = autoZoom && !manualZoom

    /** 最初から再生する */
    fun start(replay: DayReplay, date: LocalDate? = null) {
        time = replay.startTime
        active = true
        playing = true
        seeking = false
        following = true
        manualZoom = false
        sessionDate = date
        sessionId++
        cameraRequest++
    }

    /** リプレイをやめる */
    fun stop() {
        playing = false
        active = false
        seeking = false
        time = null
        following = true
        manualZoom = false
        sessionDate = null
    }

    /**
     * 再生・一時停止（最後まで再生していたら、最初から。そのときは追尾と自動の縮尺にも戻す）
     *
     * 最後の全体表示や、その前に指で変えた縮尺を、最初からの再生に引き継がない。
     * 一時停止からの再開では、指で変えた縮尺のまま続ける。設定の自動ズーム（[autoZoom]）はどちらでも変えない。
     */
    fun toggle(replay: DayReplay) {
        if (playing) {
            playing = false
            return
        }
        if ((time ?: replay.endTime) >= replay.endTime) {
            time = replay.startTime
            following = true
            manualZoom = false
            cameraRequest++
        }
        playing = true
    }

    /** 見せ方を変える（指で動かした・縮尺を変えたあとでも、新しい見せ方で追い直す） */
    fun selectMode(mode: ReplayViewMode) {
        viewMode = mode
        following = true
        manualZoom = false
        cameraRequest++
    }

    /** 「追尾に戻る」（指で変えた縮尺もやめ、見せ方の画角に戻す） */
    fun returnToFollow() {
        following = true
        manualZoom = false
        cameraRequest++
    }

    /** 自動ズームを切り替える（オンにしたら、指で変えた縮尺もやめて自動に戻す） */
    fun updateAutoZoom(enabled: Boolean) {
        autoZoom = enabled
        manualZoom = false
        cameraRequest++
    }

    /** 指で地図を動かした・回した（追うのをやめ、見ている範囲を保つ） */
    fun onUserPan() {
        if (active) following = false
    }

    /** 指で縮尺を変えた（この再生の間は自動の縮尺を止める） */
    fun onUserZoom() {
        if (active) manualZoom = true
    }

    /** 最後まで再生して止まっているか */
    fun isEnded(replay: DayReplay?): Boolean {
        val r = replay ?: return false
        val t = time ?: return false
        return !playing && !seeking && t >= r.endTime
    }

    /** 今の瞬間（リプレイしていなければ null） */
    fun frame(replay: DayReplay?): ReplayFrame? {
        val t = time ?: return null
        return replay?.frameAt(t)
    }

    /** カメラを決める入力（リプレイしていなければ null。毎フレーム地図の中で読む） */
    fun cameraInput(replay: DayReplay?): ReplayCameraInput? {
        val r = replay ?: return null
        val t = time ?: return null
        if (!active) return null
        return ReplayCameraInput(
            replay = r,
            time = t,
            playing = playing,
            seeking = seeking,
            speed = speed,
            viewMode = viewMode,
            following = following,
            autoZoom = zoomsAutomatically,
            requestId = cameraRequest,
            sessionId = sessionId,
            reduceMotion = reduceMotion
        )
    }
}
