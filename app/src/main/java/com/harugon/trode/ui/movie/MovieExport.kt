package com.harugon.trode.ui.movie

import android.content.ContentResolver
import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.Canvas
import android.media.*
import android.provider.MediaStore.Video.Media
import kotlinx.coroutines.*
import java.io.FileDescriptor

private const val FPS = 30

internal suspend fun saveMovie(
    resolver: ContentResolver, frame: MovieFrame, name: String, progress: (Float) -> Unit
) = withContext(Dispatchers.IO) {
    val values = ContentValues().apply {
        put(Media.DISPLAY_NAME, "$name.mp4")
        put(Media.RELATIVE_PATH, "Movies/Trode")
        put(Media.MIME_TYPE, "video/mp4")
        put(Media.IS_PENDING, 1)
    }
    val uri = checkNotNull(resolver.insert(Media.EXTERNAL_CONTENT_URI, values))
    try {
        checkNotNull(resolver.openFileDescriptor(uri, "rw")).use {
            encode(it.fileDescriptor, frame, (frame.track.total * FPS).toInt(), progress)
        }
        ensureActive()
        check(resolver.update(uri, ContentValues().apply { put(Media.IS_PENDING, 0) }, null, null) == 1)
    } catch (failure: Throwable) {
        resolver.delete(uri, null, null)
        throw failure
    }
    uri
}

private suspend fun encode(fd: FileDescriptor, frame: MovieFrame, count: Int, progress: (Float) -> Unit) {
    val width = frame.format.videoWidth
    val height = frame.format.videoHeight
    val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
        setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
        setInteger(MediaFormat.KEY_BIT_RATE, 10_000_000)
        setInteger(MediaFormat.KEY_FRAME_RATE, FPS)
        setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        setInteger(MediaFormat.KEY_COLOR_STANDARD, MediaFormat.COLOR_STANDARD_BT601_NTSC)
        setInteger(MediaFormat.KEY_COLOR_RANGE, MediaFormat.COLOR_RANGE_LIMITED)
    }
    val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
    try {
        codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        codec.start()
        val muxer = MediaMuxer(fd, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        try {
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap).apply { scale(1.5f, 1.5f) }
            val pixels = IntArray(width * height)
            val info = MediaCodec.BufferInfo()
            var track = -1
            var next = 0
            var idle = 0
            while (true) {
                // 地図を待っている間はエンコーダーを使わない
                if (next < count) frame.prepare(next.toDouble() / FPS)
                currentCoroutineContext().ensureActive()
                check(++idle < 1500) { "Encoder stalled" }
                val input = if (next <= count) codec.dequeueInputBuffer(5_000) else -1
                if (input >= 0) {
                    idle = 0
                    val time = next * 1_000_000L / FPS
                    if (next == count) {
                        codec.queueInputBuffer(input, 0, 0, time, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                    } else {
                        frame.draw(canvas, next.toDouble() / FPS)
                        bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
                        writeYuv(pixels, checkNotNull(codec.getInputImage(input)))
                        codec.queueInputBuffer(input, 0, width * height * 3 / 2, time, 0)
                        progress((next + 1f) / count)
                    }
                    next++
                }
                val output = codec.dequeueOutputBuffer(info, if (input >= 0) 0L else 10_000L)
                if (output == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    track = muxer.addTrack(codec.outputFormat)
                    muxer.start()
                } else if (output >= 0) {
                    idle = 0
                    if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                        muxer.writeSampleData(track, checkNotNull(codec.getOutputBuffer(output)), info)
                    }
                    codec.releaseOutputBuffer(output, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                }
            }
            muxer.stop()
        } finally {
            muxer.release()
        }
    } finally {
        codec.release()
    }
}

// Limited-range BT.601. Flexible YUV may use interleaved chroma or padded rows.
private fun writeYuv(pixels: IntArray, image: Image) {
    val (y, u, v) = image.planes
    val luma = y.buffer
    val cb = u.buffer
    val cr = v.buffer
    val yStride = y.rowStride
    val uStride = u.rowStride
    val vStride = v.rowStride
    val du = u.pixelStride
    val dv = v.pixelStride
    for (row in 0 until image.height) {
        for (col in 0 until image.width) {
            val pixel = pixels[row * image.width + col]
            val r = pixel shr 16 and 255
            val g = pixel shr 8 and 255
            val b = pixel and 255
            luma.put(row * yStride + col, (((66*r + 129*g + 25*b + 128) shr 8) + 16).toByte())
            if ((row or col) and 1 == 0) {
                cb.put(row/2 * uStride + col/2 * du, (((-38*r - 74*g + 112*b + 128) shr 8) + 128).toByte())
                cr.put(row/2 * vStride + col/2 * dv, (((112*r - 94*g - 18*b + 128) shr 8) + 128).toByte())
            }
        }
    }
}
