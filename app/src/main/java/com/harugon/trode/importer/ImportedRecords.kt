package com.harugon.trode.importer

/**
 * 取り込むファイルから読んだ、滞在・移動の区間
 *
 * @property type 取り込み元での種類をそのまま（大文字。移動なら IN_TRAIN、滞在なら INFERRED_HOME など。なければ null）
 */
sealed interface ImportedRecord {
    val start: Long
    val end: Long
    val type: String?

    data class Visit(
        override val start: Long,
        override val end: Long,
        val latitude: Double,
        val longitude: Double,
        val placeId: String?,
        override val type: String?
    ) : ImportedRecord

    /** @property distanceMeters 取り込み元が測った距離（なければ null） */
    data class Trip(
        override val start: Long,
        override val end: Long,
        val distanceMeters: Double?,
        override val type: String?
    ) : ImportedRecord
}

/**
 * 経路の点（時刻順。10年分で100万点になりうるので、オブジェクトを並べずに配列で持つ）
 */
class ImportedPoints private constructor(
    private val times: LongArray,
    private val latitudes: IntArray,
    private val longitudes: IntArray
) {
    val size: Int get() = times.size

    fun time(i: Int): Long = times[i]
    fun latitude(i: Int): Double = latitudes[i] / SCALE
    fun longitude(i: Int): Double = longitudes[i] / SCALE

    /** [start]〜[end]（両端を含む）の点の番号の範囲 */
    fun range(start: Long, end: Long): IntRange = lowerBound(start) until lowerBound(end + 1)

    private fun lowerBound(time: Long): Int {
        var low = 0
        var high = times.size
        while (low < high) {
            val mid = (low + high) ushr 1
            if (times[mid] < time) low = mid + 1 else high = mid
        }
        return low
    }

    /** 点を集めて、時刻順に並べる（同じ時刻の点は、先に足したものを残す） */
    class Builder {
        private var times = LongArray(1024)
        private var positions = LongArray(1024)
        private var count = 0

        fun add(time: Long, latitude: Double, longitude: Double) {
            if (latitude !in -90.0..90.0 || longitude !in -180.0..180.0) return
            if (count == times.size) {
                times = times.copyOf(count * 2)
                positions = positions.copyOf(count * 2)
            }
            times[count] = time
            positions[count] = (Math.round(latitude * SCALE) shl 32) or (Math.round(longitude * SCALE) and 0xffffffffL)
            count++
        }

        fun build(): ImportedPoints {
            // 書き出しはほぼ時刻順なので、番号を並べ替える（時刻と位置を別々の配列のまま扱う）
            val sorted = (1 until count).all { times[it - 1] <= times[it] }
            val order = if (sorted) null else (0 until count).sortedBy { times[it] }
            val outTimes = LongArray(count)
            val outLatitudes = IntArray(count)
            val outLongitudes = IntArray(count)
            var n = 0
            for (i in 0 until count) {
                val from = order?.get(i) ?: i
                if (n > 0 && outTimes[n - 1] == times[from]) continue
                outTimes[n] = times[from]
                outLatitudes[n] = (positions[from] shr 32).toInt()
                outLongitudes[n] = positions[from].toInt()
                n++
            }
            return ImportedPoints(outTimes.copyOf(n), outLatitudes.copyOf(n), outLongitudes.copyOf(n))
        }
    }

    private companion object {
        /** 度を整数で持つ倍率（約1cm） */
        const val SCALE = 1e7
    }
}

/**
 * 取り込むファイルから読んだ記録
 *
 * @property records 滞在・移動（時刻順。互いに重ならない）
 */
class ImportedRecords(records: List<ImportedRecord>, val points: ImportedPoints) {

    val records: List<ImportedRecord> = withoutOverlaps(records)

    /** 滞在した場所の数（取り込み元の場所の ID、なければ約100m四方で数える。確認画面の目安） */
    val placeCount: Int by lazy {
        this.records.filterIsInstance<ImportedRecord.Visit>()
            .map { it.placeId ?: "%.3f,%.3f".format(java.util.Locale.ROOT, it.latitude, it.longitude) }
            .distinct().size
    }

    /** [start]〜[end] にかかる記録（はみ出す部分は切り詰める。移動の距離は時間で割り振る） */
    fun between(start: Long, end: Long): List<ImportedRecord> {
        var i = firstEndingAfter(start)
        val result = mutableListOf<ImportedRecord>()
        while (i < records.size && records[i].start < end) {
            clip(records[i], start, end)?.let(result::add)
            i++
        }
        return result
    }

    /** 終わりが [time] より後の、最初の記録の番号（重ならないように並べてあるので、終わりも時刻順） */
    private fun firstEndingAfter(time: Long): Int {
        var low = 0
        var high = records.size
        while (low < high) {
            val mid = (low + high) ushr 1
            if (records[mid].end <= time) low = mid + 1 else high = mid
        }
        return low
    }

    companion object {
        /** これより短い記録は取り込まない（切り詰めた残りを含む） */
        const val MIN_DURATION_MS = 60 * 1000L

        private fun clip(record: ImportedRecord, start: Long, end: Long): ImportedRecord? {
            val from = maxOf(record.start, start)
            val to = minOf(record.end, end)
            if (to - from < MIN_DURATION_MS) return null
            if (from == record.start && to == record.end) return record
            return when (record) {
                is ImportedRecord.Visit -> record.copy(start = from, end = to)
                is ImportedRecord.Trip -> record.copy(
                    start = from,
                    end = to,
                    distanceMeters = record.distanceMeters?.let { it * (to - from) / (record.end - record.start) }
                )
            }
        }

        /** 時刻順に並べ、前の記録と重なる部分を後の記録から切り詰める（1つの時刻には1つの記録だけにする） */
        private fun withoutOverlaps(records: List<ImportedRecord>): List<ImportedRecord> {
            val result = ArrayList<ImportedRecord>(records.size)
            var lastEnd = Long.MIN_VALUE
            for (record in records.sortedWith(compareBy({ it.start }, { it.end }))) {
                val clipped = clip(record, maxOf(record.start, lastEnd), record.end) ?: continue
                result += clipped
                lastEnd = clipped.end
            }
            return result
        }
    }
}
