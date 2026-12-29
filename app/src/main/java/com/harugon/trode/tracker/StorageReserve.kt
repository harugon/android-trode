package com.harugon.trode.tracker

import android.content.Context
import android.util.Log
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 端末の空き容量と、空きがなくなったときのための予備
 *
 * 空き容量がなくなると、DB には1行も書けなくなる。メモリに溜めるだけでは端末の再起動で失われる
 * （空き容量がないときは、再起動を試す人が多い）。そのため、空きがあるうちに [SIZE_BYTES] のファイルを作っておき、
 * 書けなくなったら消して、空いた分で DB に書き続ける（1〜3週間分ほど）。その間に空き容量の警告に気づいてもらう。
 *
 * 予備はバックアップ・端末の引っ越しに入らない場所（noBackupFilesDir）に置く。
 */
@Singleton
class StorageReserve(
    private val file: File,
    private val usableSpace: () -> Long
) {
    companion object {
        private const val TAG = "StorageReserve"
        private const val FILE_NAME = "storage_reserve"

        /** 予備の大きさ */
        const val SIZE_BYTES = 32L * 1024 * 1024

        /** 予備を作るのに要る空き（これより少ないときに作ると、予備が空きを減らしてしまう） */
        const val PREPARE_FREE_BYTES = 500L * 1024 * 1024

        /** 空きがこれより少なければ、書けない原因は空き容量とみなす */
        private const val EXHAUSTED_BYTES = 4L * 1024 * 1024
    }

    @Inject
    constructor(@ApplicationContext context: Context) : this(
        File(context.noBackupFilesDir, FILE_NAME),
        { context.noBackupFilesDir.usableSpace }
    )

    /** 端末の空き容量（バイト） */
    fun freeBytes(): Long = usableSpace()

    /** 空きがほとんどないか */
    fun isExhausted(): Boolean = freeBytes() < EXHAUSTED_BYTES

    /** 空きが十分あり、まだ予備がなければ作る（空きが戻った後の作り直しも兼ねて、見回りのたびに呼ぶ） */
    @Synchronized
    fun prepare() {
        if (file.length() == SIZE_BYTES || freeBytes() < PREPARE_FREE_BYTES) return
        try {
            // 穴あきのファイルでは場所を取れないので、実際に書く
            val block = ByteArray(64 * 1024)
            file.outputStream().use { out ->
                repeat((SIZE_BYTES / block.size).toInt()) { out.write(block) }
                out.fd.sync()
            }
        } catch (e: IOException) {
            Log.w(TAG, "空き容量の予備を作れませんでした: ${e.message}")
            file.delete()
        }
    }

    /**
     * 予備を手放して空きを作る
     *
     * @return 空きを作れたか（予備がなければ false）
     */
    @Synchronized
    fun release(): Boolean {
        val released = file.length() > 0 && file.delete()
        if (released) Log.w(TAG, "空き容量がないため、予備を手放しました")
        return released
    }
}
