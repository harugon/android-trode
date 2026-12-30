package com.harugon.trode.backup

import androidx.annotation.StringRes
import com.harugon.trode.R
import com.harugon.trode.i18n.txt

/** 自動バックアップの行き先 */
enum class BackupTarget(@param:StringRes private val labelRes: Int) {
    FOLDER(R.string.automatic_backup_to_a_folder),
    DROPBOX(R.string.automatic_backup_to_dropbox);

    val label: String get() = txt(labelRes)
}

/**
 * 行き先ごとの、今の状態
 *
 * @property setup 設定の印（保存先を選び直した・つなぎ直したときに変わる）
 * @property lastSuccess 最後にバックアップできた時刻（まだなければ 0）
 * @property failing 直近の結果が失敗か
 */
data class BackupTargetState(
    val target: BackupTarget,
    val setup: String,
    val lastSuccess: Long,
    val failing: Boolean
)

/**
 * できていない日数を数え始める時刻（まだ一度もバックアップできていないときに使う）
 *
 * @property setup この時刻を決めたときの設定の印
 */
data class BackupBaseline(val setup: String, val since: Long)

/** 長くできていないバックアップ */
data class BackupProblem(val target: BackupTarget, val lastSuccess: Long, val days: Int)

/**
 * 自動バックアップが長くできていないことを、通知で知らせるかの判定（android.* に依存しない）
 *
 * - 失敗が続いているときは3日で知らせる。1〜2回の失敗は、次の日に直ることが多い
 * - 失敗した記録がなくても、7日できていなければ知らせる（Wi-Fi につながらない、作業が動いていないなど）
 * - 電源を切っていた間は数えない（電源を入れた直後に、まだ試していないのに知らせない）
 * - 同じ行き先の知らせは7日に1回まで
 */
object BackupHealthPolicy {

    private const val DAY_MS = 24 * 60 * 60 * 1000L
    const val FAILING_MS = 3 * DAY_MS
    const val SILENT_MS = 7 * DAY_MS
    const val REMIND_INTERVAL_MS = 7 * DAY_MS

    /** 見回りがこれより長く空いていたら、端末かアプリが止まっていたとみなす */
    const val CHECK_GAP_MS = 2 * DAY_MS

    /**
     * 数え始める時刻を決め直す（変えなくてよければ [saved] のまま）
     *
     * @param lastCheckedAt 前回の見回りの時刻（初めてなら 0）
     */
    fun baseline(state: BackupTargetState, saved: BackupBaseline?, lastCheckedAt: Long, now: Long): BackupBaseline {
        val keep = saved != null && saved.setup == state.setup && saved.since <= now &&
                now - lastCheckedAt in 0..CHECK_GAP_MS
        return if (keep) saved else BackupBaseline(state.setup, now)
    }

    /** 長くできていなければ、その内容（できていれば null） */
    fun problem(state: BackupTargetState, baseline: BackupBaseline, now: Long): BackupProblem? {
        // 端末の時計が戻されて未来になった成功の時刻は使わない
        val success = state.lastSuccess.takeIf { it in 1..now } ?: 0L
        val elapsed = now - maxOf(success, baseline.since)
        if (elapsed < if (state.failing) FAILING_MS else SILENT_MS) return null
        // 表示する日数は、実際に最後にできたときから数える
        val days = ((now - if (success > 0) success else baseline.since) / DAY_MS).toInt()
        return BackupProblem(state.target, success, days)
    }

    /** 今、通知するか（[notifiedAt] は行き先ごとの、前に知らせた時刻） */
    fun shouldNotify(problems: List<BackupProblem>, notifiedAt: Map<BackupTarget, Long>, now: Long): Boolean =
        problems.any { problem ->
            val at = notifiedAt[problem.target] ?: return@any true
            now - at >= REMIND_INTERVAL_MS || at > now
        }
}
