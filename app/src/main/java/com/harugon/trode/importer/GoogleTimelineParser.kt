package com.harugon.trode.importer

import android.util.JsonReader
import android.util.JsonToken
import android.util.MalformedJsonException
import androidx.annotation.StringRes
import com.harugon.trode.R
import com.harugon.trode.i18n.txt
import com.harugon.trode.timeline.ImportedTripTypes
import java.io.BufferedInputStream
import java.io.EOFException
import java.io.FilterInputStream
import java.io.InputStream
import java.io.InputStreamReader
import java.time.DateTimeException
import java.time.LocalDate
import java.time.OffsetDateTime

/** 取り込めないファイル（[reason] は画面に出す理由） */
class UnsupportedTimelineException(val reason: Reason) : Exception(reason.name) {
    enum class Reason(@param:StringRes private val messageRes: Int) {
        EMPTY(R.string.the_file_is_empty),
        ZIP(R.string.zip_files_cant_be_imported_choose_the),
        NOT_JSON(R.string.this_doesnt_look_like_a_timeline_export),
        TAKEOUT(
            R.string.the_old_google_takeout_format_isnt
        ),
        BROKEN(R.string.the_file_is_damaged_or_cut_off_export_it),
        NO_RECORDS(R.string.the_file_has_no_stays_or_trips);

    val message: String get() = txt(messageRes)
    }
}

/**
 * スマートフォンの Google マップが書き出すタイムラインの JSON を読む
 *
 * 形式は公開された仕様がなく、端末と版で少しずつ違うので、次の2つを同じ読み方で受け付ける:
 * - Android（Timeline.json）: `{"semanticSegments": [...], "rawSignals": [...], ...}`。
 *   位置は `{"latLng": "35.68°, 139.76°"}`、経路の点は `time` に時刻を持つ
 * - iPhone（location-history.json）: 区間の配列だけ。位置は `"geo:35.68,139.76"`、数値も文字列で、
 *   経路の点は区間の始まりからの分（durationMinutesOffsetFromStartTime）で時刻を表す
 *
 * 数百 MB になることがある（rawSignals が大半を占める）ので、読みながら必要なところだけを取り出し、
 * 全体をメモリに載せない。知らない項目は読み飛ばす。
 */
object GoogleTimelineParser {

    /**
     * @param onProgress 読んだバイト数（こまめに呼ぶ）
     * @throws UnsupportedTimelineException 取り込めないファイル
     */
    fun parse(input: InputStream, onProgress: (Long) -> Unit = {}): ImportedRecords {
        val stream = BufferedInputStream(CountingInputStream(input, onProgress), 64 * 1024)
        checkHead(stream)
        val collector = Collector()
        try {
            JsonReader(InputStreamReader(stream, Charsets.UTF_8)).use { readRoot(it, collector) }
        } catch (e: EOFException) {
            throw UnsupportedTimelineException(UnsupportedTimelineException.Reason.BROKEN)
        } catch (e: MalformedJsonException) {
            throw UnsupportedTimelineException(UnsupportedTimelineException.Reason.BROKEN)
        } catch (e: IllegalStateException) {
            // 並び方が思っていたものと違う（オブジェクトのはずが配列など）
            throw UnsupportedTimelineException(UnsupportedTimelineException.Reason.BROKEN)
        }
        if (collector.records.isEmpty()) throw UnsupportedTimelineException(UnsupportedTimelineException.Reason.NO_RECORDS)
        return ImportedRecords(collector.records, collector.points.build())
    }

    /** 先頭を見て、JSON でないものを断る（BOM は読み飛ばす） */
    private fun checkHead(stream: BufferedInputStream) {
        stream.mark(HEAD_BYTES)
        val head = ByteArray(HEAD_BYTES)
        var n = 0
        while (n < head.size) {
            val read = stream.read(head, n, head.size - n)
            if (read < 0) break
            n += read
        }
        stream.reset()
        val bom = n >= 3 && head[0] == 0xEF.toByte() && head[1] == 0xBB.toByte() && head[2] == 0xBF.toByte()
        if (bom) repeat(3) { stream.read() }
        val first = (if (bom) 3 else 0).let { from -> (from until n).firstOrNull { !head[it].toInt().toChar().isWhitespace() } }
        when {
            n >= 2 && head[0] == 'P'.code.toByte() && head[1] == 'K'.code.toByte() ->
                throw UnsupportedTimelineException(UnsupportedTimelineException.Reason.ZIP)
            first == null -> throw UnsupportedTimelineException(UnsupportedTimelineException.Reason.EMPTY)
            head[first] != '{'.code.toByte() && head[first] != '['.code.toByte() ->
                throw UnsupportedTimelineException(UnsupportedTimelineException.Reason.NOT_JSON)
        }
    }

    private class Collector {
        val records = ArrayList<ImportedRecord>()
        val points = ImportedPoints.Builder()
    }

    private fun readRoot(reader: JsonReader, out: Collector) {
        if (reader.peek() == JsonToken.BEGIN_ARRAY) {
            readSegments(reader, out)
            return
        }
        var found = false
        reader.readObject { name ->
            when (name) {
                "semanticSegments" -> { found = true; readSegments(reader, out) }
                "timelineObjects", "locations", "timelineEdits" ->
                    throw UnsupportedTimelineException(UnsupportedTimelineException.Reason.TAKEOUT)
                else -> reader.skipValue()
            }
        }
        if (!found) throw UnsupportedTimelineException(UnsupportedTimelineException.Reason.NO_RECORDS)
    }

    private fun readSegments(reader: JsonReader, out: Collector) {
        if (reader.peek() != JsonToken.BEGIN_ARRAY) return reader.skipValue()
        reader.beginArray()
        while (reader.hasNext()) {
            if (reader.peek() == JsonToken.BEGIN_OBJECT) readSegment(reader, out) else reader.skipValue()
        }
        reader.endArray()
    }

    private class Visit(
        var position: Position? = null, var placeId: String? = null, var type: String? = null,
        var level: Int = 0, var timeless: Boolean = false
    )

    private class Activity(var start: Position? = null, var end: Position? = null, var distance: Double? = null, var type: String? = null)

    /** 経路の点（時刻か、区間の始まりからの分のどちらかを持つ） */
    private class PathPoint(val position: Position, val time: Long?, val offsetMinutes: Double?)

    private class Position(val latitude: Double, val longitude: Double)

    private fun readSegment(reader: JsonReader, out: Collector) {
        var start: Long? = null
        var end: Long? = null
        var visit: Visit? = null
        var activity: Activity? = null
        val path = ArrayList<PathPoint>()
        // 項目の順は決まっていないので、時刻が分かってからまとめて組み立てる
        reader.readObject { name ->
            when (name) {
                "startTime" -> start = parseTime(reader.text())
                "endTime" -> end = parseTime(reader.text())
                "visit" -> visit = readVisit(reader)
                "activity" -> activity = readActivity(reader)
                "timelinePath" -> readPath(reader, path)
                else -> reader.skipValue()
            }
        }
        for (p in path) {
            val time = p.time ?: start?.let { s -> p.offsetMinutes?.let { s + (it * 60_000).toLong() } } ?: continue
            out.points.add(time, p.position.latitude, p.position.longitude)
        }
        val from = start ?: return
        val to = end ?: return
        if (to <= from) return
        visit?.let { v ->
            // 階層のある滞在（駅ビルの中の店など）は、いちばん外側だけを使う。時刻の決まっていない滞在は使わない
            val position = v.position
            if (position != null && v.level == 0 && !v.timeless) {
                out.records += ImportedRecord.Visit(from, to, position.latitude, position.longitude, v.placeId, v.type)
            }
        }
        activity?.let { a ->
            a.start?.let { out.points.add(from, it.latitude, it.longitude) }
            a.end?.let { out.points.add(to, it.latitude, it.longitude) }
            if (a.type != "STILL") out.records += ImportedRecord.Trip(from, to, a.distance?.takeIf { it >= 0 && it.isFinite() }, a.type)
        }
    }

    private fun readVisit(reader: JsonReader): Visit {
        val visit = Visit()
        reader.readObject { name ->
            when (name) {
                "hierarchyLevel" -> visit.level = reader.text()?.toDoubleOrNull()?.toInt() ?: 0
                "isTimelessVisit" -> visit.timeless = reader.text().equals("true", ignoreCase = true)
                "topCandidate" -> reader.readObject { key ->
                    when (key) {
                        "placeId", "placeID" -> visit.placeId = reader.text()?.takeIf { it.isNotBlank() }
                        "semanticType" -> visit.type = reader.text()?.let(ImportedTripTypes::normalize)?.takeIf { it != "UNKNOWN" }
                        "placeLocation" -> visit.position = readPosition(reader)
                        else -> reader.skipValue()
                    }
                }
                else -> reader.skipValue()
            }
        }
        return visit
    }

    private fun readActivity(reader: JsonReader): Activity {
        val activity = Activity()
        reader.readObject { name ->
            when (name) {
                "start" -> activity.start = readPosition(reader)
                "end" -> activity.end = readPosition(reader)
                "distanceMeters" -> activity.distance = reader.text()?.toDoubleOrNull()
                "topCandidate" -> reader.readObject { key ->
                    if (key == "type") activity.type = reader.text()?.let(ImportedTripTypes::normalize) else reader.skipValue()
                }
                else -> reader.skipValue()
            }
        }
        return activity
    }

    private fun readPath(reader: JsonReader, out: MutableList<PathPoint>) {
        if (reader.peek() != JsonToken.BEGIN_ARRAY) return reader.skipValue()
        reader.beginArray()
        while (reader.hasNext()) {
            var position: Position? = null
            var time: Long? = null
            var offset: Double? = null
            reader.readObject { name ->
                when (name) {
                    "point" -> position = readPosition(reader)
                    "time" -> time = parseTime(reader.text())
                    "durationMinutesOffsetFromStartTime" -> offset = reader.text()?.toDoubleOrNull()
                    else -> reader.skipValue()
                }
            }
            position?.let { out += PathPoint(it, time, offset) }
        }
        reader.endArray()
    }

    /** 位置（`"35.68°, 139.76°"`・`"geo:35.68,139.76"` の文字列か、それを `latLng` に持つオブジェクト） */
    private fun readPosition(reader: JsonReader): Position? {
        if (reader.peek() != JsonToken.BEGIN_OBJECT) return parsePosition(reader.text())
        var position: Position? = null
        reader.readObject { name -> if (name == "latLng") position = parsePosition(reader.text()) else reader.skipValue() }
        return position
    }

    private fun parsePosition(text: String?): Position? {
        val parts = text?.removePrefix("geo:")?.substringBefore(';')?.split(',') ?: return null
        if (parts.size < 2) return null
        val latitude = parts[0].replace("°", "").trim().toDoubleOrNull() ?: return null
        val longitude = parts[1].replace("°", "").trim().toDoubleOrNull() ?: return null
        if (latitude !in -90.0..90.0 || longitude !in -180.0..180.0) return null
        // 位置の分からない点は 0,0 で書き出されることがある
        if (latitude == 0.0 && longitude == 0.0) return null
        return Position(latitude, longitude)
    }

    /** オブジェクトの項目を1つずつ [block] に渡す（オブジェクトでなければ読み飛ばす） */
    private inline fun JsonReader.readObject(block: (String) -> Unit) {
        if (peek() != JsonToken.BEGIN_OBJECT) return skipValue()
        beginObject()
        while (hasNext()) block(nextName())
        endObject()
    }

    /** 文字列・数値・真偽値を文字列で読む（それ以外は読み飛ばして null） */
    private fun JsonReader.text(): String? = when (peek()) {
        JsonToken.STRING, JsonToken.NUMBER -> nextString()
        JsonToken.BOOLEAN -> nextBoolean().toString()
        JsonToken.NULL -> { nextNull(); null }
        else -> { skipValue(); null }
    }

    /**
     * 時刻（例: 2024-04-03T08:00:00.000+02:00・2024-04-03T06:00:00.123456Z）を epoch ミリ秒にする
     *
     * 経路の点は何十万もあり、書式を解釈する java.time では遅いので、決まった桁の形は数字を直接読む。
     */
    internal fun parseTime(text: String?): Long? {
        if (text == null) return null
        return fastTime(text) ?: try {
            OffsetDateTime.parse(text).toInstant().toEpochMilli()
        } catch (_: DateTimeException) {
            null
        }
    }

    private fun fastTime(s: String): Long? {
        if (s.length < 20 || s[4] != '-' || s[7] != '-' || s[10] != 'T' || s[13] != ':' || s[16] != ':') return null
        val year = s.digits(0, 4); val month = s.digits(5, 7); val day = s.digits(8, 10)
        val hour = s.digits(11, 13); val minute = s.digits(14, 16); val second = s.digits(17, 19)
        if (year < 0 || month !in 1..12 || day !in 1..31 || hour !in 0..23 || minute !in 0..59 || second !in 0..59) return null
        var i = 19
        var millis = 0
        if (s[i] == '.') {
            var scale = 100
            i++
            while (i < s.length && s[i].isAsciiDigit()) {
                millis += (s[i] - '0') * scale
                scale /= 10
                i++
            }
        }
        val offsetMinutes = when {
            i == s.length - 1 && (s[i] == 'Z' || s[i] == 'z') -> 0
            i == s.length - 6 && (s[i] == '+' || s[i] == '-') && s[i + 3] == ':' -> {
                val h = s.digits(i + 1, i + 3)
                val m = s.digits(i + 4, i + 6)
                if (h < 0 || m < 0) return null
                (h * 60 + m) * if (s[i] == '-') -1 else 1
            }
            else -> return null
        }
        val epochDay = try { LocalDate.of(year, month, day).toEpochDay() } catch (_: DateTimeException) { return null }
        return ((epochDay * 24 + hour) * 60 + minute - offsetMinutes) * 60_000 + second * 1000 + millis
    }

    private fun Char.isAsciiDigit() = this in '0'..'9'

    /** [from] から [to] の手前までの数字（数字でなければ -1） */
    private fun String.digits(from: Int, to: Int): Int {
        var value = 0
        for (i in from until to) {
            if (!this[i].isAsciiDigit()) return -1
            value = value * 10 + (this[i] - '0')
        }
        return value
    }

    private const val HEAD_BYTES = 64

    /** 読んだバイト数を知らせる */
    private class CountingInputStream(input: InputStream, private val onProgress: (Long) -> Unit) : FilterInputStream(input) {
        private var count = 0L

        override fun read(): Int = super.read().also { if (it >= 0) onProgress(++count) }

        override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also {
            if (it > 0) {
                count += it
                onProgress(count)
            }
        }
    }
}
