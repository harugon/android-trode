package com.harugon.trode.photos

import com.harugon.trode.data.local.PhotoOverrideEntity

/**
 * 端末の写真（MediaStore から読んだもの）
 *
 * @property uri content URI（識別に使う）
 * @property takenAt 撮影時刻
 */
data class DevicePhoto(val uri: String, val takenAt: Long)

/**
 * タイムラインの区間に付ける写真
 *
 * @property attached ユーザーが写真選択から追加した写真（外すときは追加をやめる）
 */
data class LinkedPhoto(val uri: String, val takenAt: Long, val attached: Boolean = false)

/**
 * 写真をタイムラインの区間に結びつける
 *
 * - 撮影時刻がその区間に入る写真を自動で付ける（写真の位置情報は使わない）
 * - ユーザーが外した写真（EXCLUDE）は付けない
 * - ユーザーが追加した写真（ATTACH）は、その滞在の時間帯に最も重なる区間に付ける
 *
 * android.* に依存しないため、JVMユニットテストで検証できる。
 */
object PhotoLinks {

    /** 区間（滞在・移動）の時間帯。[key] で結果を引く */
    data class Slot(val key: Long, val start: Long, val end: Long)

    fun assign(
        slots: List<Slot>,
        photos: List<DevicePhoto>,
        overrides: List<PhotoOverrideEntity>
    ): Map<Long, List<LinkedPhoto>> {
        val excluded = overrides.filter { it.kind == PhotoOverrideEntity.KIND_EXCLUDE }.map { it.uri }.toSet()
        val result = mutableMapOf<Long, MutableList<LinkedPhoto>>()
        for (photo in photos) {
            if (photo.uri in excluded) continue
            val slot = slots.firstOrNull { photo.takenAt >= it.start && photo.takenAt < it.end }
                ?: slots.lastOrNull()?.takeIf { photo.takenAt == it.end }
                ?: continue
            result.getOrPut(slot.key) { mutableListOf() } += LinkedPhoto(photo.uri, photo.takenAt)
        }
        for (o in overrides) {
            if (o.kind != PhotoOverrideEntity.KIND_ATTACH || o.uri in excluded) continue
            val start = o.startTime ?: continue
            val end = o.endTime ?: continue
            val slot = slots
                .map { it to (minOf(it.end, end) - maxOf(it.start, start)) }
                .filter { it.second > 0 || (start == end && start in it.first.start..it.first.end) }
                .maxByOrNull { it.second }?.first ?: continue
            val list = result.getOrPut(slot.key) { mutableListOf() }
            if (list.none { it.uri == o.uri }) list += LinkedPhoto(o.uri, o.takenAt ?: start, attached = true)
        }
        return result.mapValues { (_, list) -> list.sortedBy { it.takenAt } }
    }

    /**
     * 場所で撮った写真（場所の訪問の時間帯に撮った写真と、その場所の滞在に追加した写真。新しい順）
     *
     * @param visits 場所の訪問の時間帯
     */
    fun forPlace(
        placeId: Long,
        visits: List<Pair<Long, Long>>,
        photos: List<DevicePhoto>,
        overrides: List<PhotoOverrideEntity>
    ): List<LinkedPhoto> {
        val excluded = overrides.filter { it.kind == PhotoOverrideEntity.KIND_EXCLUDE }.map { it.uri }.toSet()
        val sorted = visits.sortedBy { it.first }
        val auto = photos.filter { p ->
            p.uri !in excluded && sorted.any { (s, e) -> p.takenAt in s..e }
        }.map { LinkedPhoto(it.uri, it.takenAt) }
        val attached = overrides.filter { o ->
            o.kind == PhotoOverrideEntity.KIND_ATTACH && o.uri !in excluded &&
                    (o.placeId == placeId || sorted.any { (s, e) -> (o.startTime ?: Long.MIN_VALUE) < e && (o.endTime ?: Long.MIN_VALUE) > s })
        }.map { LinkedPhoto(it.uri, it.takenAt ?: it.startTime ?: 0L, attached = true) }
        return (auto + attached).distinctBy { it.uri }.sortedByDescending { it.takenAt }
    }
}
