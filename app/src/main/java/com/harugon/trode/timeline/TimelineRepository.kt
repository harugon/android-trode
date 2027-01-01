package com.harugon.trode.timeline

import com.harugon.trode.diagnostics.Confirmations
import com.harugon.trode.diagnostics.PressureSampleStore
import com.harugon.trode.data.local.ActivityDao
import com.harugon.trode.data.local.DayRevision
import com.harugon.trode.data.local.ActivityEntity
import com.harugon.trode.data.local.DiagnosticsDao
import com.harugon.trode.data.local.EditHistoryDao
import com.harugon.trode.data.local.EditHistoryEntity
import com.harugon.trode.data.local.ExternalPlaceRef
import com.harugon.trode.data.local.ImportedSegmentDao
import com.harugon.trode.data.local.ImportedSegmentEntity
import com.harugon.trode.data.local.LocationDao
import com.harugon.trode.data.local.getDayLocations
import com.harugon.trode.data.local.withFlightEdges
import com.harugon.trode.data.local.LocationEntity
import com.harugon.trode.data.local.ModeCorrectionEntity
import com.harugon.trode.data.local.PlaceDao
import com.harugon.trode.data.local.PlaceEntity
import com.harugon.trode.data.local.PlaceVisitStats
import com.harugon.trode.data.local.TimelineDayEntity
import com.harugon.trode.data.local.TimelineItemEntity
import com.harugon.trode.data.local.TimelineSnapshotDao
import com.harugon.trode.data.local.VehicleKindCorrectionEntity
import com.harugon.trode.data.local.VisitCorrectionEntity
import com.harugon.trode.data.local.VisitEntity
import com.harugon.trode.diagnostics.SpeedAccuracyCheck
import com.harugon.trode.diagnostics.SpeedAccuracyReport
import com.harugon.trode.time.AppClock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton

/**
 * タイムラインの1エントリ（セグメント + 滞在先の場所）
 */
data class TimelineEntry(
    val segment: TimelineSegment,
    val place: PlaceEntity? = null
)

/**
 * 1日分の計算の入力
 */
private data class DayInput(
    val locations: List<LocationEntity>,
    val activities: List<ActivityEntity>,
    val places: List<PlaceEntity>,
    val params: TimelineParams,
    val coarse: List<LocationEntity>
)

/**
 * 判定に重ねるもの: ユーザーの修正（移動手段・滞在・乗り物）と、取り込んだ区間（移動の乗り物を引く）
 */
private data class Corrections(
    val modes: List<ModeCorrectionEntity>,
    val visits: List<VisitCorrectionEntity>,
    val kinds: List<VehicleKindCorrectionEntity> = emptyList(),
    val imported: List<ImportedSegmentEntity> = emptyList()
) {
    /** 何年分もの日に重ねるので、時刻の近いものだけを見られるように分けておく */
    val importedIndex by lazy { SpanIndex(imported, { it.startTime }, { it.endTime }) }
}

/**
 * 表示する日の読み方: 区切り（[day]）と、保存した判定を読む（[saved]）か、計算する（[fixedParams] があれば作ったときの設定で）
 */
private data class DaySource(val day: TimelineDay, val saved: TimelineDayEntity?, val fixedParams: TimelineParams?)

/**
 * 場所の訪問履歴（場所の詳細画面）
 *
 * @property visits 訪問（新しい順）
 * @property monthly 月ごとの訪問回数（古い順。直近 12 か月）
 * @property byWeekday 曜日ごとの訪問回数（月曜から日曜の7つ。訪問の始まりの日で数える）
 * @property byArrival 来た時間帯ごとの訪問回数（[ArrivalBand] の定義順。訪問の始まりの時刻で数える）
 */
data class PlaceHistory(
    val place: PlaceEntity,
    val visits: List<VisitEntity>,
    val visitCount: Int,
    val totalDurationMs: Long,
    val firstVisitAt: Long?,
    val lastVisitAt: Long?,
    val monthly: List<Pair<java.time.YearMonth, Int>>,
    val byWeekday: List<Int> = List(7) { 0 },
    val byArrival: List<Pair<ArrivalBand, Int>> = ArrivalBand.entries.map { it to 0 }
) {
    /** 1回あたりの平均の滞在時間（訪問がなければ 0） */
    val averageDurationMs: Long get() = if (visitCount > 0) totalDurationMs / visitCount else 0L
}

/**
 * 検索の結果（場所 + 全期間の訪問集計。訪問のない場所は stats が null）
 */
data class PlaceSearchResult(
    val place: PlaceEntity,
    val stats: PlaceVisitStats?
)

/**
 * よく行く場所（場所 + 訪問集計）
 */
data class FrequentPlace(
    val place: PlaceEntity,
    val stats: PlaceVisitStats
)

/**
 * 自宅・職場の現在の設定
 *
 * @property homeIsManual ユーザーが手動で設定したか（false なら自動推定）
 */
data class HomeWorkPlaces(
    val home: PlaceEntity? = null,
    val homeIsManual: Boolean = false,
    val work: PlaceEntity? = null,
    val workIsManual: Boolean = false
)

/**
 * タイムラインリポジトリ（画面・Webhook・エクスポートの読み取りと、編集・削除の依頼の窓口）
 *
 * 読み取りは、確定して保存した日は保存した判定を読み、まだの日は表示日の前後に余裕を持たせて
 * 位置・ARを読み込んで TimelineEngine で滞在/移動を構築し、滞在を既存の場所に当てはめる。
 * どちらもユーザーの移動手段の修正（ModeCorrections）を重ねる。
 * 場所の作成・訪問や確定した日の保存・住所や施設名の補完・自宅/職場の推定は
 * TimelineMaterializer（確定処理）が行う。画面は確定処理に頼むだけで、結果は DB の更新として届く。
 * ユーザーの編集（場所の名前・種別、滞在・移動手段の修正、写真）と記録の削除も、ここは窓口になるだけで、
 * 書き込みはすべて TimelineMaterializer が行う（書き込みの経路とロックを1か所にするため）。
 */
@Singleton
class TimelineRepository @Inject constructor(
    private val locationDao: LocationDao,
    private val activityDao: ActivityDao,
    private val placeDao: PlaceDao,
    private val snapshotDao: TimelineSnapshotDao,
    private val importedSegmentDao: ImportedSegmentDao,
    private val editHistoryDao: EditHistoryDao,
    private val diagnosticsDao: DiagnosticsDao,
    private val pressureSampleStore: PressureSampleStore,
    private val placePoiNamer: PlacePoiNamer,
    private val settingsStore: TimelineSettingsStore,
    private val materializer: TimelineMaterializer,
    private val clock: AppClock,
    private val placeMatching: PlaceMatching,
    private val openPlacesClient: OpenPlacesClient = OpenPlacesClient(clock)
) {
    /**
     * 指定日のタイムラインを監視する（読み取り専用）
     *
     * 確定して保存した日は保存した判定を読み、まだの日は位置・AR・場所が更新されるたびに計算する。
     * どちらもユーザーの移動手段の修正を重ねる。
     * 計算した日に場所のない滞在がある・確定したのにまだ保存されていない場合は、確定処理を頼む
     * （場所や保存した日ができると、この Flow に届く）。
     * 日の区切りは保存した日に合わせる（DayBoundaries。タイムゾーンが変わっても、確定した日はそのまま出す）。
     *
     * @param zone 日の区切りを決めるタイムゾーン（保存した日があれば、その区切りが優先する）
     */
    fun observeDay(date: LocalDate, zone: ZoneId): Flow<List<TimelineEntry>> =
        observeDayWithRange(date, zone).map { it.second }

    /**
     * [observeDay] と同じタイムラインを、その日の区切り（保存した日に合わせたもの）と一緒に流す
     *
     * 画面で、表示中の日の範囲（直した時刻をはみ出させない・日の記録を消す）をタイムラインと同じ区切りにするために使う。
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun observeDayWithRange(date: LocalDate, zone: ZoneId): Flow<Pair<TimelineDay, List<TimelineEntry>>> =
        snapshotDao.observeResolvedDay(date, zone)
            .map { resolved ->
                if (resolved.usable) DaySource(resolved.day, resolved.saved, null)
                // 作り直し待ちの日・保存した日を伸ばす日は、作ったときの設定で計算する（「過去の日にも適用」なら今の設定）
                else DaySource(resolved.day, null, resolved.fixedParams)
            }
            .distinctUntilChanged { a, b -> a.day == b.day && a.saved?.builtAt == b.saved?.builtAt && a.fixedParams == b.fixedParams }
            .flatMapLatest { source ->
                val entries = if (source.saved != null) observeSavedDay(source.saved) else observeLiveDay(source.day, zone, source.fixedParams)
                entries.map { source.day to it }
            }
            .flowOn(Dispatchers.Default)

    /**
     * [date] の区切り（保存した日に合わせたもの。DayBoundaries）
     *
     * 日の記録の削除や Webhook の送信範囲など、タイムラインと同じ区切りで扱うときに使う。
     */
    suspend fun resolveDay(date: LocalDate, zone: ZoneId): TimelineDay =
        snapshotDao.resolveDay(date, zone).day

    /**
     * 時刻 [time] を含む日の日付（訪問の履歴などから、その時刻の日を開く）
     *
     * 別のタイムゾーンで保存した日の時刻は、今のタイムゾーンでの日付と違う日に入っていることがある。
     */
    suspend fun dateContaining(time: Long, zone: ZoneId): LocalDate = snapshotDao.dateContaining(time, zone)

    /** 多くの時刻をまとめて、タイムラインと同じ日付に直す（[dateContaining] と同じ決め方） */
    suspend fun dayIndex(zone: ZoneId): DayIndex = snapshotDao.dayIndex(zone)

    /**
     * 今日（今の時刻を含む日）の日付
     *
     * ふつうは今のタイムゾーンでの今日。西へ移った直後は、今のタイムゾーンの今日がもう保存済みで、
     * 今の時刻が次の日の区切りに入っていることがあり、そのときは次の日になる（DayBoundaries）。
     */
    suspend fun today(zone: ZoneId): LocalDate = dateContaining(clock.millis(), zone)

    /**
     * 記録のある最初の日（全期間のエクスポート・Webhook の全履歴の送り直しの始まり。記録がなければ null）
     *
     * いちばん古い位置の、今のタイムゾーンでの日付と、保存した日のいちばん古い日付の早い方。
     * 別のタイムゾーンで保存した最初の日は、位置の日付だけで決めると1日ずれて抜けることがある。
     */
    suspend fun firstRecordedDate(zone: ZoneId): LocalDate? {
        val fromLocations = locationDao.getEarliestAdoptedLocation()?.let { dateContaining(it.fixTime, zone) }
        val fromSaved = snapshotDao.getEarliestLocalDate()?.let(LocalDate::ofEpochDay)
        return listOfNotNull(fromLocations, fromSaved).minOrNull()
    }

    private companion object {
        /** 滞在先の候補に出す近くの施設の数（初めは数件だけ出し、残りは続きを開いたときに出す） */
        const val MAX_FACILITIES = FacilityChooser.MAX_KEPT

        /** 同じ施設の場所を探す広さ（メートル） */
        const val SAME_FACILITY_M = 200.0

        /** まだ保存していない日で、続けて届いた更新をまとめる間（記録の間隔の5秒より十分短く） */
        const val LIVE_COALESCE_MS = 300L

        /** 歩数の値が続けて届く間をまとめる時間（歩いている間の保存の間隔の10秒より長く） */
        const val STEP_COALESCE_MS = 15_000L

        /** 気圧の値が続けて届く間をまとめる時間（気圧が変わっている間の保存の間隔の10秒より長く） */
        const val PRESSURE_COALESCE_MS = 15_000L
    }

    /**
     * 歩数の値が変わったことの知らせ（中身は使わない。計算し直すきっかけにだけ使う）
     *
     * 歩数はまとめて届いたり、歩き終わりを待って保存したりするので、位置より後に保存されることがある。
     * 位置・行動認識の記録が止まっていても、遅れて届いた歩数で判定し直す（Webhook・エクスポートの
     * buildDay は呼ぶたびに最新の歩数を読むので、画面だけが古い歩数のままにならないようにする）。
     * 歩いている間は10秒ごとに値が増えるので、続けて届く間はまとめて、[STEP_COALESCE_MS] 静かになってから知らせる
     * （歩いている間は位置の記録でも計算し直す）。最初の値はすぐ流す（最初の表示を待たせない）。
     */
    private fun observeStepChanges(loadStart: Long, loadEnd: Long): Flow<Unit> =
        diagnosticsDao.observeStepSamplesBetween(loadStart, loadEnd)
            .distinctUntilChanged()
            .coalesceAfterFirst(STEP_COALESCE_MS)
            .map { }

    /**
     * 気圧の値が変わったことの知らせ（中身は使わない。計算し直すきっかけにだけ使う）
     *
     * 気圧はセンサーがまとめて届け、平均してから保存するので、地下鉄を降りて位置が戻ったあとに、
     * 地下にいた間の値が遅れて保存されることがある。歩数（[observeStepChanges]）と同じく、遅れて届いた気圧でも
     * 判定し直す（buildDay は呼ぶたびに最新の気圧を読むので、画面だけが古い気圧のままにならないようにする）。
     * 読む範囲（[PressureEvidence.load]）は前後に広げるので、監視する範囲も同じだけ広げる。
     */
    private fun observePressureChanges(loadStart: Long, loadEnd: Long): Flow<Unit> =
        pressureSampleStore.observeBetween(
            loadStart - PressureEvidence.BASELINE_MAX_AGE_MS,
            loadEnd + PressureEvidence.BASELINE_MAX_AGE_MS
        )
            .distinctUntilChanged()
            .coalesceAfterFirst(PRESSURE_COALESCE_MS)
            .map { }

    /**
     * 場所の割り当てに使う訪問の履歴（PlacePriors）が変わったことの知らせ（中身は使わない）
     *
     * ほかの日を確定・作り直して訪問だけが変わったときも、表示中の日の場所の割り当てを計算し直す。
     * 表示中の日に重なる訪問は除いてから比べる（PlacePriors.load と同じく割り当てに使わないうえ、
     * この日の訪問を保存するたびに計算し直しが繰り返されないようにする）。
     */
    private fun observeVisitHistory(dayStart: Long, dayEnd: Long): Flow<Unit> =
        placeDao.observeVisitsSince(clock.millis() - PlacePriors.HISTORY_MS)
            .map { PlacePriors.excluding(it, dayStart, dayEnd) }
            .distinctUntilChanged()
            .map { }

    /** 滞在の場所に付けた「正しい」「正しくない」が変わったことの知らせ（中身は使わない） */
    private fun observePlaceMarks(): Flow<Unit> =
        placeDao.observePlaceMarks(clock.millis() - PlacePriors.HISTORY_MS)
            .distinctUntilChanged()
            .map { }

    /** ユーザーの修正と、取り込んだ区間 */
    private fun observeCorrections(dayStart: Long, dayEnd: Long): Flow<Corrections> =
        combine(
            snapshotDao.observeCorrections(dayStart, dayEnd),
            snapshotDao.observeVisitCorrections(dayStart, dayEnd),
            snapshotDao.observeKindCorrections(dayStart, dayEnd),
            importedSegmentDao.observeBetween(dayStart, dayEnd)
        ) { modes, visits, kinds, imported -> Corrections(modes, visits, kinds, imported) }

    /** [observeCorrections] の今の値 */
    private suspend fun corrections(start: Long, end: Long) = Corrections(
        snapshotDao.getCorrections(start, end), snapshotDao.getVisitCorrections(start, end), snapshotDao.getKindCorrections(start, end),
        importedSegmentDao.getBetween(start, end)
    )

    /** 確定して保存した日（場所の名前・修正の変更だけを反映する） */
    @OptIn(ExperimentalCoroutinesApi::class)
    private fun observeSavedDay(day: TimelineDayEntity): Flow<List<TimelineEntry>> =
        combine(
            snapshotDao.observeItems(day.dayStart).distinctUntilChanged(),
            placeDao.observePlaces().distinctUntilChanged(),
            observeCorrections(day.dayStart, day.dayEnd).distinctUntilChanged()
        ) { items, places, corrections -> Triple(items, places, corrections) }
            .mapLatest { (items, places, corrections) -> renderSavedDay(day, items, places, corrections) }

    /**
     * まだ保存していない日（記録が増えるたびに計算し直す）
     *
     * Room の監視は、同じ表のほかの行が変わっても読み直して流すので、中身が変わらないものは流さない
     * （採用した位置と粗い位置は同じ表なので、1つの記録で両方が届く）。1回の書き込みで続けて届いたものは
     * まとめて1回だけ計算する（最初の表示は待たない）。
     *
     * @param fixedParams 作り直し待ちの日を作ったときの設定（null なら今の設定）
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    private fun observeLiveDay(day: TimelineDay, zone: ZoneId, fixedParams: TimelineParams?): Flow<List<TimelineEntry>> {
        val dayStart = day.start
        val dayEnd = day.end
        val loadStart = dayStart - TimelineConfig.DAY_LOOKBACK_MS
        val loadEnd = dayEnd + TimelineConfig.DAY_LOOKAHEAD_MS

        return combine(
            combine(
                // 1秒ごとに測っている間も、計算し直すのは判定に使う点が増えたとき（3秒ほどごと）と、測位が止まったときだけにする
                locationDao.observeAdoptedLocationsBetween(loadStart, loadEnd)
                    .settleUnlessKeyChanges(DenseFixes.JUDGED_INTERVAL_MS, DenseFixes::settled),
                activityDao.observeActivitiesBetween(loadStart, loadEnd).distinctUntilChanged(),
                placeDao.observePlaces().distinctUntilChanged(),
                settingsStore.params,
                locationDao.observeCoarseLocations(loadStart, loadEnd, TimelineConfig.COARSE_MAX_ACCURACY_M).distinctUntilChanged()
            ) { locations, activities, places, params, coarse -> DayInput(locations, activities, places, params, coarse) },
            observeCorrections(dayStart, dayEnd).distinctUntilChanged(),
            observeStepChanges(loadStart, loadEnd),
            observePressureChanges(loadStart, loadEnd),
            combine(observeVisitHistory(dayStart, dayEnd), observePlaceMarks()) { _, _ -> }
        ) { input, corrections, _, _, _ -> input to corrections }
            .coalesceAfterFirst(LIVE_COALESCE_MS)
            .mapLatest { (input, corrections) ->
                val imported = corrections.imported
                val now = clock.millis()
                val locations = locationDao.withFlightEdges(input.locations, loadStart, loadEnd)
                // 歩数・気圧は計算し直すたびに DB から読む（範囲の前後の値も要るので、監視した値は使わない）
                val steps = StepEvidence.load(diagnosticsDao, loadStart, loadEnd)
                val pressure = PressureEvidence.load(pressureSampleStore, loadStart, loadEnd)
                val wifi = placeMatching.wifi.held(TimeRange(dayStart, dayEnd))
                val segments = VisitCorrections.apply(
                    // 取り込んだ日は、取り込んだ区間から組み立てる（確定処理と同じ）
                    if (imported.isNotEmpty()) ImportedTimeline.build(imported, locations, dayStart, dayEnd) else TimelineEngine.build(
                        locations = locations.recorded(),
                        activities = input.activities,
                        rangeStart = dayStart,
                        rangeEnd = dayEnd,
                        now = now,
                        params = fixedParams ?: input.params,
                        coarseLocations = input.coarse,
                        steps = steps,
                        modeCorrections = corrections.modes,
                        pressure = pressure,
                        wifi = wifi
                    ),
                    corrections.visits, dayStart, dayEnd
                )
                val entries = matchPlaces(segments, input.places, PlacePriors.load(placeDao, now, zone, dayStart, dayEnd))
                val hasUnknownPlace = entries.any { it.segment is VisitSegment && it.place == null }
                // 確定した日がまだ保存されていない（作り直し待ちを含む）なら、すぐ保存してもらう
                val awaitingSnapshot = TimelineDay.isFinal(dayEnd + 1, now)
                materializer.request(day.date, zone, urgent = hasUnknownPlace || awaitingSnapshot)
                overlay(entries, corrections)
            }
    }

    /**
     * 1日分のタイムラインを構築する（読み取り専用。Webhook・エクスポート用）
     *
     * 確定して保存した日は保存した判定を、まだの日は画面と同じエンジン・同じ設定で計算した結果を返す
     * （滞在は既存の場所にだけ割り当てる）。どちらもユーザーの移動手段の修正を重ねる。
     * 先に TimelineMaterializer.ensureMaterialized で確定させておけば、全ての滞在に場所が付く。
     * 計算は重いので、呼び出し元のスレッド（画面からならメインスレッド）では行わない。
     */
    suspend fun buildDay(date: LocalDate, places: List<PlaceEntity>, zone: ZoneId): List<TimelineEntry> {
        val resolved = snapshotDao.resolveDay(date, zone)
        val dayStart = resolved.day.start
        val dayEnd = resolved.day.end
        val corrections = corrections(dayStart, dayEnd)
        val saved = resolved.saved?.takeIf { resolved.usable }
        if (saved != null) return renderSavedDay(saved, snapshotDao.getItems(dayStart), places, corrections)
        val priors = PlacePriors.load(placeDao, clock.millis(), zone, dayStart, dayEnd)
        val segments = computeSegments(resolved, corrections)
        return withContext(Dispatchers.Default) {
            overlay(matchPlaces(segments, places, priors), corrections)
        }
    }

    /** 今いる滞在と、その場所（移動中や、記録が途切れているときは null） */
    suspend fun ongoingStay(): TimelineEntry? = withContext(Dispatchers.Default) {
        val zone = clock.zone()
        buildDay(today(zone), placeDao.getPlaces(), zone).lastOrNull { (it.segment as? VisitSegment)?.isOngoing == true }
    }

    /** 判定した区間に、取り込み元の乗り物・保存しない修正（移動手段）と、滞在をやめた前後の移動のまとめを重ねる */
    private fun overlay(entries: List<TimelineEntry>, corrections: Corrections): List<TimelineEntry> =
        VisitCorrections.finishTrips(
            ModeCorrections.apply(
                if (corrections.imported.isEmpty()) entries else ImportedTimeline.withKinds(entries, corrections.importedIndex),
                corrections.modes, corrections.kinds
            ),
            corrections.visits
        )

    /**
     * [date] の滞在の編集を、保存せずに当ててみるもの（編集画面の見通し用。[VisitPreviewer]）
     *
     * 確定して保存した日も、記録から判定し直した区間に重ねる。編集を保存すると、その日は作ったときの設定で作り直すので、
     * 見通しと保存した結果が同じになる。記録を読むのは初めの1回だけで、時刻を動かしている間は計算だけをする。
     */
    suspend fun visitPreviewer(date: LocalDate, zone: ZoneId): VisitPreviewer {
        val resolved = snapshotDao.resolveDay(date, zone)
        val day = TimeRange(resolved.day.start, resolved.day.end)
        val current = corrections(day.start, day.end)
        val places = placeDao.getPlaces()
        val priors = PlacePriors.load(placeDao, clock.millis(), zone, day.start, day.end)
        val base = computeSegments(resolved, Corrections(current.modes, emptyList()))
        return VisitPreviewer(base, current.visits, day) { segments, visits -> overlay(matchPlaces(segments, places, priors), current.copy(visits = visits)) }
    }

    /**
     * その日の滞在をつないだ・分けた理由（1件1行。不具合の報告用。[StayDecisions]）
     *
     * 確定して保存した日も、残っている記録から今の決まりで判定し直した理由を返す（前の版で確定した日は、保存した判定と違うことがある）。
     * 取り込んだ日には判定がないので空。
     */
    suspend fun explainDay(date: LocalDate, zone: ZoneId): List<String> {
        val resolved = snapshotDao.resolveDay(date, zone)
        val day = resolved.day
        val decisions = StayDecisions()
        computeSegments(resolved, Corrections(snapshotDao.getCorrections(day.start, day.end), emptyList()), decisions)
        // 時刻は、その日を記録したときのタイムゾーンで書く
        val dayZone = resolved.saved?.let { runCatching { ZoneId.of(it.zoneId) }.getOrNull() } ?: zone
        return StayDecisions.describe(decisions.within(day.start..day.end), dayZone)
    }

    /** 1日分の滞在・移動を、記録から計算する（ユーザーの滞在の修正を重ねる） */
    private suspend fun computeSegments(resolved: ResolvedDay, corrections: Corrections, decisions: StayDecisions? = null): List<TimelineSegment> {
        val dayStart = resolved.day.start
        val dayEnd = resolved.day.end
        val params = resolved.fixedParams ?: settingsStore.params.value

        val loadStart = dayStart - TimelineConfig.DAY_LOOKBACK_MS
        val loadEnd = dayEnd + TimelineConfig.DAY_LOOKAHEAD_MS
        val locations = locationDao.getDayLocations(loadStart, loadEnd)
        val imported = importedSegmentDao.getBetween(dayStart, dayEnd)
        val activities = activityDao.getActivitiesBetween(loadStart, loadEnd)
        val coarse = locationDao.getCoarseLocations(loadStart, loadEnd, TimelineConfig.COARSE_MAX_ACCURACY_M)
        val steps = StepEvidence.load(diagnosticsDao, loadStart, loadEnd)
        val pressure = PressureEvidence.load(pressureSampleStore, loadStart, loadEnd)
        val wifi = placeMatching.wifi.held(TimeRange(dayStart, dayEnd))
        return withContext(Dispatchers.Default) {
            VisitCorrections.apply(
                if (imported.isNotEmpty()) ImportedTimeline.build(imported, locations, dayStart, dayEnd) else TimelineEngine.build(
                    locations = locations.recorded(),
                    activities = activities,
                    rangeStart = dayStart,
                    rangeEnd = dayEnd,
                    now = clock.millis(),
                    params = params,
                    coarseLocations = coarse,
                    steps = steps,
                    modeCorrections = corrections.modes,
                    pressure = pressure,
                    decisions = decisions,
                    wifi = wifi
                ),
                corrections.visits, dayStart, dayEnd
            )
        }
    }

    /** 保存した判定をタイムラインに戻す（経路は生の位置から描き直す） */
    private suspend fun renderSavedDay(
        day: TimelineDayEntity,
        items: List<TimelineItemEntity>,
        places: List<PlaceEntity>,
        corrections: Corrections
    ): List<TimelineEntry> {
        val loadStart = day.dayStart - TimelineConfig.DAY_LOOKBACK_MS
        val loadEnd = day.dayEnd + TimelineConfig.DAY_LOOKAHEAD_MS
        val loaded = locationDao.getAdoptedLocationsBetween(loadStart, loadEnd)
        // 何年分もの日を続けて読むことがあるので、外側の点は、飛行機・船に乗った日だけ探す
        val flew = items.any { it.inference == TripInference.FLIGHT.name || it.inference == TripInference.SHIP.name }
        val locations = if (flew) locationDao.withFlightEdges(loaded, loadStart, loadEnd) else loaded
        return withContext(Dispatchers.Default) {
            val entries = TimelineSnapshot.render(
                items, locations, TimelineSnapshot.paramsOf(day), places.associateBy { it.placeId }
            )
            overlay(VisitCorrections.flag(entries, corrections.visits), corrections)
        }
    }

    /**
     * 速度の精度の診断
     *
     * 今の判定の設定で、今のまま・条件ごとに精度の悪い速度を外して、の判定を並べ、差を数で出す。
     * あわせて、却下した点も含めたその日の全ての点を、保存時の判定ごとに分ける。
     * 判定は変えない。保存した日・ユーザーの修正とは関係なく、エンジンを動かし直して並べるだけ（診断情報の画面から使う）。
     */
    suspend fun speedAccuracyReport(dayStart: Long, dayEnd: Long): SpeedAccuracyReport {
        val loadStart = dayStart - TimelineConfig.DAY_LOOKBACK_MS
        val loadEnd = dayEnd + TimelineConfig.DAY_LOOKAHEAD_MS
        val locations = locationDao.getDayLocations(loadStart, loadEnd).recorded()
        val activities = activityDao.getActivitiesBetween(loadStart, loadEnd)
        val coarse = locationDao.getCoarseLocations(loadStart, loadEnd, TimelineConfig.COARSE_MAX_ACCURACY_M)
        val all = locationDao.getAllLocationsBetween(dayStart, dayEnd).recorded()
        return withContext(Dispatchers.Default) {
            SpeedAccuracyReport(
                comparison = SpeedAccuracyCheck.compare(
                    locations = locations,
                    activities = activities,
                    rangeStart = dayStart,
                    rangeEnd = dayEnd,
                    now = clock.millis(),
                    params = settingsStore.params.value,
                    coarseLocations = coarse
                ),
                raw = SpeedAccuracyCheck.rawAnalysis(all)
            )
        }
    }

    /**
     * 場所ごとの、全期間で初めて訪れた時刻（年間のまとめで「初めて訪れた場所」を見分ける）
     *
     * 日付には直さない。今のタイムゾーンで日付に直すと、タイムラインの日の区切り（DayBoundaries）とずれるため、
     * 年の始まりの時刻（[resolveDay] で求めた1月1日の始まり）と時刻で比べる。
     */
    suspend fun placeFirstVisitTimes(): Map<Long, Long> =
        placeDao.getFirstVisits().associate { it.placeId to it.firstVisitAt }

    /**
     * [first]〜[last] の日ごとのタイムライン（週・月・年の統計用。経路の形は読まない）
     *
     * 日の区切りはタイムラインと同じ（DayBoundaries）。確定して保存した日でそのまま使えるものは、保存した判定を
     * 経路なしで戻すだけなので速い。まだ保存していない日（今日など）・作り直し待ちの日は、タイムラインと同じく計算する。
     */
    suspend fun daysForStats(first: LocalDate, last: LocalDate): List<Pair<LocalDate, List<TimelineEntry>>> =
        resolvedStatsDays(first, last).map { (day, entries) -> day.date to entries }

    /** [start]〜[end] に重なる、取り込んだ区間（移動の細かい種類の表示に使う） */
    fun observeImportedSegments(start: Long, end: Long): Flow<List<ImportedSegmentEntity>> =
        importedSegmentDao.observeBetween(start, end).distinctUntilChanged()

    /** [day] が取り込んだ日か（1日の中身は、Trode の記録か取り込んだ区間のどちらかだけ） */
    suspend fun isImported(day: TimelineDay): Boolean =
        importedSegmentDao.getStartTimesBetween(day.start, day.end).isNotEmpty()

    /** [daysForStats] を、Trode の記録か取り込んだ記録のどちらかに絞ったもの（両方あれば [preferred]） */
    suspend fun sourcedDaysForStats(first: LocalDate, last: LocalDate, preferred: RecordSource): SourcedDays =
        sourced(resolvedStatsDays(first, last), preferred) { _, entries -> entries }

    /** @param preferred Trode の記録と取り込んだ記録の両方があるときに、集計する方（足し合わせない） */
    suspend fun periodSummary(
        period: StatsPeriod,
        first: LocalDate,
        last: LocalDate,
        preferred: RecordSource = RecordSource.TRODE
    ): PeriodSummary {
        val sourced = sourced(resolvedStatsDays(first, last), preferred) { day, entries ->
            DaySummaries.forStats(entries, day.nextDayStart)
        }
        return PeriodStats.summarize(period, sourced.days, clock.zone()).copy(source = sourced.source, otherDays = sourced.otherDays)
    }

    private suspend fun sourced(
        resolved: List<Pair<TimelineDay, List<TimelineEntry>>>,
        preferred: RecordSource,
        transform: (TimelineDay, List<TimelineEntry>) -> List<TimelineEntry>
    ): SourcedDays {
        val starts = importedSegmentDao.getStartTimesBetween(resolved.minOf { it.first.start }, resolved.maxOf { it.first.end }).sorted()
        val imported = resolved.map { it.first }.filter { day ->
            val next = starts.binarySearch(day.start).let { if (it >= 0) it else -it - 1 }
            next < starts.size && starts[next] <= day.end
        }.mapTo(mutableSetOf()) { it.date }
        return RecordSources.pick(resolved.map { (day, entries) -> day.date to transform(day, entries) }, imported, preferred)
    }

    private suspend fun resolvedStatsDays(first: LocalDate, last: LocalDate): List<Pair<TimelineDay, List<TimelineEntry>>> {
        val zone = clock.zone()
        val places = placeDao.getPlaces()
        val byId = places.associateBy { it.placeId }
        // 区切りを決めるため、前後の日も読む
        val savedAround = snapshotDao.getDaysByLocalDate(first.toEpochDay() - 1, last.toEpochDay() + 1)
        val dates = generateSequence(first) { it.plusDays(1) }.takeWhile { !it.isAfter(last) }.toList()
        val resolved = dates.associateWith { date ->
            val epochDay = date.toEpochDay()
            DayBoundaries.resolve(TimelineDay.of(date, zone), savedAround.filter { it.localDate in epochDay - 1..epochDay + 1 })
        }
        val rangeStart = resolved.values.minOf { it.day.start }
        val rangeEnd = resolved.values.maxOf { it.day.end }
        val items = snapshotDao.getItemsForDaysStartingBetween(rangeStart, rangeEnd).groupBy { it.dayStart }
        val corrections = corrections(rangeStart, rangeEnd)
        val now = clock.millis()
        val earliest = locationDao.getEarliestAdoptedLocation()?.fixTime ?: now
        return dates.map { date ->
            val r = resolved.getValue(date)
            val day = r.day
            val savedDay = r.saved?.takeIf { r.usable }
            val entries = when {
                savedDay != null -> withContext(Dispatchers.Default) {
                    val own = items[savedDay.dayStart].orEmpty()
                    val rendered = TimelineSnapshot.render(own, emptyList(), TimelineSnapshot.paramsOf(savedDay), byId)
                    // 「記録なし」を移動に直した日だけは、距離を求めるのに前後の位置が要る
                    if (ModeCorrections.fillsGap(rendered, corrections.modes)) renderSavedDay(savedDay, own, places, corrections)
                    else overlay(rendered, corrections)
                }
                // 記録のない日（記録を始める前・未来）は計算しない
                day.end < earliest || day.start > now -> emptyList()
                else -> buildDay(date, places, zone)
            }
            day to entries
        }
    }

    /**
     * [first]〜[last] の統計（[daysForStats]）が変わりうる更新を知らせる（最初に1回すぐ流す）
     *
     * 確定・作り直し待ち・移動手段や滞在の修正・場所の名前は、変わったらすぐ流す。
     * まだ確定していない日の記録（記録中は数秒ごとに増える）は、[liveIntervalMs] に1回までにまとめる
     * （まだの日は集計のたびに計算するので、記録のたびには集計し直さない）。
     *
     * @param liveIntervalMs null なら、まだ確定していない日の記録が増えたことは知らせない（位置の表を監視しない）
     */
    fun observeStatsChanges(first: LocalDate, last: LocalDate, liveIntervalMs: Long?): Flow<Unit> {
        val zone = clock.zone()
        // 日の区切りは保存した日に合わせて前後にずれうるので、前後の日まで見る
        val start = TimelineDay.of(first.minusDays(1), zone).start
        val end = TimelineDay.of(last.plusDays(1), zone).end
        val records = if (liveIntervalMs == null) flowOf(0)
        else locationDao.observeAdoptedCountBetween(start, end).distinctUntilChanged().throttleLatest(liveIntervalMs)
        return combine(
            snapshotDao.observeDaysByLocalDate(first.toEpochDay() - 1, last.toEpochDay() + 1).distinctUntilChanged(),
            observeCorrections(start, end).distinctUntilChanged(),
            placeDao.observePlaces().distinctUntilChanged(),
            records
        ) { _, _, _, _ -> }
    }

    /**
     * [since] より後に中身が変わった確定済みの日（変わった順。Webhook が確定版を送り直す）
     */
    suspend fun revisedDaysSince(since: Long): List<TimelineDayEntity> = snapshotDao.getRevisedSince(since)

    /** [since] より後に、中で使う場所（名前・種類・住所など）を変えた日 */
    suspend fun daysWithPlacesChangedSince(since: Long): List<DayRevision> = snapshotDao.getDaysWithPlacesChangedSince(since)

    /**
     * 移動手段を修正する（[mode] が null なら自動判定に戻す）
     *
     * @return 編集の記録の ID（取り消しに使う）
     */
    suspend fun correctMode(startTime: Long, endTime: Long, mode: MovementMode?): Long =
        materializer.correctMode(startTime, endTime, mode)

    /**
     * 移動手段と乗り物（電車・車）を1つの編集として直す
     *
     * @return 編集の記録の ID（取り消しに使う）
     */
    suspend fun correctTrip(
        startTime: Long, endTime: Long, correction: TripCorrection, beforeLabel: String? = null
    ): Long =
        materializer.correctTrip(startTime, endTime, correction, beforeLabel)

    /**
     * 滞在を直す（分ける・つなげる・時刻を直す・別の場所にする・移動の一部にする・自動判定に戻す）
     *
     * @return 編集の記録の ID（取り消しに使う）
     */
    suspend fun correctVisits(range: TimeRange, corrections: List<VisitCorrectionEntity>, summary: String): Long =
        materializer.correctVisits(range, corrections, summary)

    /** [VisitEdits] で作った編集を保存する */
    suspend fun correctVisits(edit: VisitEdit, summary: String): Long = correctVisits(edit.range, edit.corrections, summary)

    /** 離れた滞在をまとめて直す（1件の編集になる） */
    suspend fun correctVisits(edits: List<VisitEdit>, summary: String): Long = materializer.correctVisits(edits, summary)

    /** 場所の訪問（順不同。0時をまたぐ訪問は、日ごとに分かれている） */
    suspend fun visitsOf(placeId: Long): List<VisitEntity> = placeDao.getVisitsForPlace(placeId)

    /**
     * [range] の移動の一部にした滞在を、滞在に戻す（自動判定に戻す）
     *
     * 修正の範囲は移動より広いことがある（前後の区間までまとめて移動とした）ので、重なる修正の範囲の全体を消す。
     *
     * @return 編集の記録の ID（戻す滞在がなければ null）
     */
    suspend fun restoreStays(range: TimeRange, summary: String): Long? {
        val made = snapshotDao.getVisitCorrections(range.start, range.end).filter { it.asTrip }.ifEmpty { return null }
        return correctVisits(TimeRange(made.minOf { it.startTime }, made.maxOf { it.endTime }), emptyList(), summary)
    }

    /**
     * 写真の紐付けを直す（外す・戻す・追加する）
     *
     * @return 編集の記録の ID（取り消しに使う）
     */
    suspend fun editPhotos(uris: List<String>, add: List<com.harugon.trode.data.local.PhotoOverrideEntity>, summary: String): Long =
        materializer.editPhotos(uris, add, summary)

    /**
     * この路線に乗った・この路線ではない・鉄道ではない、を決める（残した決定の ID を返す）
     */
    suspend fun decideRail(startTime: Long, endTime: Long, verdicts: List<RailVerdict>): List<Long> =
        materializer.decideRail(startTime, endTime, verdicts)

    /**
     * 鉄道の乗りつぶしで決めたことを消して、自動の判定に戻す
     */
    suspend fun clearRailDecisions(ids: List<Long>) = materializer.clearRailDecisions(ids)

    /** 確認の候補を「正しい」と確かめる（場所が消されていれば null） */
    suspend fun confirm(date: LocalDate, target: Confirmations.Target): Long? = materializer.confirm(date, target)

    /** 滞在 [start]〜[end] の場所 [placeId] が、その滞在でユーザーが名前か種別を決めたものか（自動で当てはめたのではない） */
    suspend fun isNamedVisit(placeId: Long, start: Long, end: Long): Boolean =
        placeDao.getNamedSingleVisits(start).any { it.placeId == placeId && it.startTime < end && it.endTime > start }

    /** 滞在 [range] の場所は [placeId] ではない、と決めて当てはめ直す（場所が消されていれば null） */
    suspend fun rejectPlace(date: LocalDate, range: TimeRange, placeId: Long): PlaceRejection? = materializer.rejectPlace(date, range, placeId)

    /** 滞在の場所の「正しくない」を取り消す */
    suspend fun undoRejection(rejection: PlaceRejection) = materializer.undoRejection(rejection)

    /** 1日をまとめて「正しい」と確かめる */
    suspend fun confirmDay(day: TimelineDay, targets: List<Confirmations.Target>) = materializer.confirmDay(day, targets)

    /** 確認済みの印を外して、候補に戻す */
    suspend fun clearConfirmations(ids: List<Long>) = materializer.clearConfirmations(ids)

    /** 1日分の確認済みの印をすべて外す */
    suspend fun clearDayConfirmations(date: LocalDate) = materializer.clearDayConfirmations(date)

    /**
     * 編集を取り消す
     */
    suspend fun undo(editId: Long): UndoResult = materializer.undo(editId)

    /**
     * 編集の記録（新しい順）
     */
    fun observeEditHistory(limit: Int = EditHistory.KEEP): Flow<List<EditHistoryEntity>> =
        editHistoryDao.observeRecent(limit)

    /**
     * 編集を取り消せるか（履歴の画面で、取り消せない理由を先に見せる）
     */
    suspend fun checkUndo(edit: EditHistoryEntity): UndoCheck =
        EditHistory.check(edit, editHistoryDao.getActiveAfter(edit.editId))

    /**
     * 日付の変わり目で切った滞在の、前後の日への続きを監視する（滞在のこの日の始まり → 続き）
     *
     * 隣の日の訪問がまだ保存されていなければ、続きは分からない（保存されると流し直す）。
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun observeContinuedStays(day: TimelineDay, edges: List<ContinuedStays.Edge>): Flow<Map<Long, ContinuedStay>> {
        if (edges.isEmpty()) return flowOf(emptyMap())
        return combine(edges.map { it.placeId }.distinct().map(placeDao::observeVisitsForPlace)) { it.toList().flatten() }
            .mapLatest { visits ->
                edges.mapNotNull { edge -> ContinuedStays.of(edge, day, visits, ::isVisitEndKnown)?.let { edge.start to it } }.toMap()
            }
            .distinctUntilChanged()
            .flowOn(Dispatchers.Default)
    }

    /** 訪問の終わり [time] がもう変わらないか（確定した日の途中で終わっている。日の終わりに接していれば、次の日に続くかもしれない） */
    private suspend fun isVisitEndKnown(time: Long): Boolean {
        val zone = clock.zone()
        val day = resolveDay(dateContaining(time, zone), zone)
        return day.isFinal(clock.millis()) && day.end - time > PlaceHistories.CONTINUOUS_GAP_MS
    }

    /**
     * 場所の訪問履歴を監視する（場所の詳細画面）
     */
    fun observePlaceHistory(placeId: Long): Flow<PlaceHistory?> =
        combine(placeDao.observePlace(placeId), placeDao.observeVisitsForPlace(placeId)) { place, visits ->
            place?.let { PlaceHistories.of(it, visits, clock.millis(), clock.zone()) }
        }.flowOn(Dispatchers.Default)

    /**
     * 名前・施設名・住所で場所を探す（最後に行った日の新しい順）
     */
    suspend fun searchPlaces(query: String): List<PlaceSearchResult> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        val escaped = q.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")
        val places = placeDao.searchPlaces("%$escaped%")
            // 自宅・職場は名前がなくても「自宅」「職場」で引けるようにする
            .plus(placeDao.getPlaces().filter { p -> PlaceEntity.categoryLabel(p.effectiveCategory)?.contains(q) == true })
            .distinctBy { it.placeId }
        if (places.isEmpty()) return emptyList()
        val stats = withContext(Dispatchers.Default) {
            places.map { it.placeId }.chunked(500).flatMap {
                PlaceHistories.stats(placeDao.getVisitsForPlaces(it))
            }.associateBy { it.placeId }
        }
        return places.map { PlaceSearchResult(it, stats[it.placeId]) }
            .sortedWith(compareByDescending<PlaceSearchResult> { it.stats?.lastVisitAt ?: 0L }.thenBy { it.place.displayName })
    }

    /**
     * 場所の記録をすべて削除する（その場所にいた時間の位置・行動認識と、場所そのもの）
     */
    suspend fun deletePlaceRecords(placeId: Long) = materializer.deletePlaceRecords(placeId)

    /**
     * 確定した日を今の判定の設定で作り直す（「過去の日にも適用」）
     */
    suspend fun rebuildFinalizedDays() {
        materializer.rebuildFinalizedDays()
    }

    /**
     * 場所の一覧
     */
    suspend fun getPlaces(): List<PlaceEntity> = placeDao.getPlaces()

    /** 場所 */
    suspend fun getPlace(placeId: Long): PlaceEntity? = placeDao.getPlace(placeId)

    /** 名前の分からない場所の、施設名の調べ具合（[PlacePoiNamer.observeLookup]） */
    fun observePlaceLookup(placeId: Long, hasLeft: Boolean): Flow<PlaceLookup?> = placePoiNamer.observeLookup(placeId, hasLeft)

    /**
     * [radiusMeters] 以内の場所（近い順に、場所と距離）
     */
    suspend fun placesNear(latitude: Double, longitude: Double, radiusMeters: Double): List<Pair<PlaceEntity, Double>> =
        placeDao.getPlaces()
            .map { it to GeoMath.distance(latitude, longitude, it.latitude, it.longitude) }
            .filter { it.second <= radiusMeters }
            .sortedBy { it.second }

    /**
     * 指定した座標に新しい場所を作る
     */
    suspend fun createPlaceAt(latitude: Double, longitude: Double, stayStart: Long? = null): PlaceEntity =
        materializer.createPlaceAt(latitude, longitude, stayStart)

    /**
     * 直近 [windowMs] の「よく行く場所」を滞在時間順に監視する
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun observeFrequentPlaces(windowMs: Long): Flow<List<FrequentPlace>> =
        kotlinx.coroutines.flow.flow {
            while (true) {
                emit(clock.millis() - windowMs)
                kotlinx.coroutines.delay(60_000L)
            }
        }.flatMapLatest { since ->
            combine(placeDao.observeVisitsSince(since), placeDao.observePlaces()) { visits, places ->
                val byId = places.associateBy { it.placeId }
                PlaceHistories.stats(visits, since).mapNotNull { s -> byId[s.placeId]?.let { FrequentPlace(it, s) } }
            }
        }.flowOn(Dispatchers.Default)

    /**
     * 場所タブの一覧（[since] より後に訪れた場所と、その期間の回数・合計時間・最後に来た日）
     *
     * 場所の名前・種別が変わったとき・訪問が増えたときに流し直す。集計は訪問の数だけかかるので、メインスレッドでは数えない。
     * [since] をまたぐ訪問は、期間の中の分だけを合計に入れる（[PlaceDirectory.listings]）。
     */
    fun observePlaceListings(since: Long): Flow<List<PlaceListing>> =
        combine(
            placeDao.observeVisitsSince(since).distinctUntilChanged(),
            placeDao.observePlaces().distinctUntilChanged()
        ) { visits, places -> PlaceDirectory.listings(places, visits, since) }
            .flowOn(Dispatchers.Default)

    /**
     * 現在の自宅・職場（手動設定 > 自動推定）を監視する
     */
    fun observeHomeWork(): Flow<HomeWorkPlaces> = placeDao.observePlaces().map { places ->
        val manualHome = places.firstOrNull { it.category == PlaceEntity.CATEGORY_HOME }
        val manualWork = places.firstOrNull { it.category == PlaceEntity.CATEGORY_WORK }
        HomeWorkPlaces(
            home = manualHome ?: places.firstOrNull { it.isAutoOnly(PlaceEntity.CATEGORY_HOME) },
            homeIsManual = manualHome != null,
            work = manualWork ?: places.firstOrNull { it.isAutoOnly(PlaceEntity.CATEGORY_WORK) },
            workIsManual = manualWork != null
        )
    }

    /** ユーザー指定がなく、自動推定でのみ指定の種別になっている */
    private fun PlaceEntity.isAutoOnly(category: String) =
        this.category == PlaceEntity.CATEGORY_NONE && autoCategory == category

    /**
     * 場所の名前・種別をユーザーが設定する
     *
     * @param external 名前を候補から選んだ施設の出どころ（自由入力なら null）
     * @param autoPoiDismissed 自動取得の施設名を使わないか（null なら変えない）
     */
    suspend fun renamePlace(
        placeId: Long,
        name: String?,
        category: String,
        external: ExternalPlaceRef? = null,
        autoPoiDismissed: Boolean? = null
    ) = materializer.renamePlace(placeId, name, category, external, autoPoiDismissed)

    /**
     * 場所の近くの施設を一覧する（名前を候補から選び直すとき用。検索先と半径は編集画面で選んだもの）
     */
    suspend fun searchNearbyPoi(placeId: Long, source: PoiSource, radiusM: Int): PoiSearchResult {
        val place = placeDao.getPlace(placeId) ?: return PoiSearchResult.Failed
        return placePoiNamer.searchNearby(place.latitude, place.longitude, source, radiusM)
    }

    /** 自動取得で、その場所を調べる検索先（[PlacePoiNamer.sourceFor]。調べない場所なら null） */
    suspend fun poiSourceFor(placeId: Long): PoiSource? =
        placeDao.getPlace(placeId)?.let { placePoiNamer.sourceFor(it.latitude, it.longitude) }

    /**
     * 滞在先の候補にする近くの施設（[MAX_FACILITIES] 件まで）
     *
     * 今の場所 [placeId] が施設名を決められなかった場所なら、そのときの候補を先に出す。
     * 残りは端末内のデータ（FSQ OS Places）だけを近い順に調べ、位置を外へ送らない。
     */
    suspend fun nearbyFacilities(latitude: Double, longitude: Double, placeId: Long? = null): List<PoiCandidate> {
        val held = placeId?.let { placeDao.getPlace(it) }?.let(FacilityChooser::heldFacilities).orEmpty()
            .map { if (it.isArea) it else it.copy(distanceM = GeoMath.distance(latitude, longitude, it.latitude, it.longitude)) }
        val found = if (placePoiNamer.canNameOffline) {
            placePoiNamer.searchNearby(latitude, longitude, PoiSource.FSQ_OS_PLACES, PlacePoiNamer.NEARBY_RADII_M.first())
        } else null
        return (held + (found as? PoiSearchResult.Found)?.candidates.orEmpty()).distinctBy { it.name }.take(MAX_FACILITIES)
    }

    /**
     * 施設 [facility] を滞在先に選ぶための場所（同じ施設の場所が近くにあればそれを、なければ滞在の位置に名前を付けて作る）
     *
     * @return 場所と、名前を付けた編集の ID（もとからある場所なら null）
     */
    suspend fun placeForFacility(latitude: Double, longitude: Double, stayStart: Long, facility: PoiCandidate): Pair<PlaceEntity, Long?> {
        findFacilityPlace(latitude, longitude, facility)?.let { return it to null }
        val place = createPlaceAt(latitude, longitude, stayStart)
        val editId = renamePlace(place.placeId, facility.name, PlaceEntity.CATEGORY_NONE, facility.externalRef(PoiSource.ofType(facility.type)))
        return (getPlace(place.placeId) ?: place) to editId
    }

    /** 近くにある、同じ施設 [facility] の場所（なければ null） */
    suspend fun findFacilityPlace(latitude: Double, longitude: Double, facility: PoiCandidate): PlaceEntity? {
        val source = PoiSource.ofType(facility.type)
        val external = facility.externalRef(source)
        // OpenPOI の ID は座標で、同じ座標の別の施設と重なるので、名前だけで見分ける
        val id = external.id.takeIf { source != PoiSource.OPEN_POI }
        return placesNear(latitude, longitude, SAME_FACILITY_M).firstOrNull { (place, _) ->
            place.name == facility.name || id != null && place.externalPlace?.let { it.source == external.source && it.id == id } == true
        }?.first
    }

    /** Open Places API の手動検索が使えるか（APIキーが設定されているか） */
    val isOpenPlacesAvailable: Boolean get() = openPlacesClient.isConfigured

    /** Open Places API の大カテゴリ（日本語の表示名） */
    suspend fun openPlacesCategories(): List<OpenPlacesCategory> = openPlacesClient.topCategories()

    /**
     * 場所の中心から100m以内の、[category]（大カテゴリなら配下も）の施設を Open Places API で探す（手動検索用）
     */
    suspend fun searchOpenPlaces(placeId: Long, category: String): OpenPlacesResult {
        val place = placeDao.getPlace(placeId) ?: return OpenPlacesResult.Error(OpenPlacesError.NETWORK)
        return openPlacesClient.search(place.latitude, place.longitude, category)
    }

    /**
     * 場所の種別だけを設定する（名前は保持）
     */
    suspend fun setPlaceCategory(placeId: Long, category: String) =
        materializer.setPlaceCategory(placeId, category)

    /**
     * 手動設定を解除し、自動推定に戻す
     */
    suspend fun clearManualCategory(category: String) = materializer.clearManualCategory(category)

    /**
     * 指定した座標の場所に種別を設定する（該当する場所がなければ新規作成）
     */
    suspend fun setCategoryAtLocation(latitude: Double, longitude: Double, category: String): PlaceEntity =
        materializer.setCategoryAtLocation(latitude, longitude, category)

    /**
     * [startTime]〜[endTime] の記録を削除する（その範囲の訪問も消し、確定した日は作り直しにする）
     */
    suspend fun deleteRecords(startTime: Long, endTime: Long) = materializer.deleteRecords(startTime, endTime)

    /**
     * 全ての記録・場所・訪問・保存した日を削除する
     */
    suspend fun deleteAllRecords() = materializer.deleteAllRecords()

    /**
     * 滞在を既存の場所に当てはめる（ユーザーが決めた滞在先を優先する。場所は作らない）
     *
     * 確定処理（TimelineMaterializer.writeDay）と同じ選び方にするため、同じ訪問の履歴（[PlacePriors.load]）を使う。
     */
    private suspend fun matchPlaces(
        segments: List<TimelineSegment>,
        places: List<PlaceEntity>,
        priors: PlacePriors
    ): List<TimelineEntry> {
        val context = placeMatching.context(segments.filterIsInstance<VisitSegment>(), places, priors)
        return segments.map { segment ->
            val place = (segment as? VisitSegment)?.let { visit ->
                visit.placeId?.let { id -> places.firstOrNull { it.placeId == id } }
                    ?: PlaceMatcher.findPlace(
                        visit.latitude, visit.longitude, places,
                        visitRadius = visit.radiusMeters,
                        time = visit.startTime + (visit.endTime - visit.startTime) / 2,
                        priors = priors,
                        range = TimeRange(visit.startTime, visit.endTime),
                        context = context,
                        ongoing = visit.isOngoing
                    )
            }
            TimelineEntry(segment, place)
        }
    }
}
