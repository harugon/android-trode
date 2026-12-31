package com.harugon.trode.photos

import android.Manifest
import android.content.ContentResolver
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.util.Log
import androidx.core.content.ContextCompat
import com.harugon.trode.data.local.PhotoOverrideDao
import com.harugon.trode.data.local.PhotoOverrideEntity
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 端末の写真を撮影時刻で読む（MediaStore）
 *
 * 写真そのものはアプリに取り込まず、URI と撮影時刻だけを読む。写真の位置情報は読まない。
 * Android 14 以降で「選んだ写真だけ許可」にしたときは、許可した写真だけが読める。
 * MediaStore への問い合わせは写真の数や保存先によって時間がかかるので、すべて IO のスレッドで行う。
 */
@Singleton
class DevicePhotos @Inject constructor(
    @ApplicationContext private val context: Context,
    private val photoOverrideDao: PhotoOverrideDao,
    private val settings: PhotoSettingsStore
) {
    companion object {
        private const val TAG = "DevicePhotos"

        /** 1回に読む写真の上限（1日に撮る数としては十分） */
        private const val LIMIT = 500

        /** 場所の詳細で読む写真の上限（訪問の時間帯に入るものに絞る前の数） */
        private const val PLACE_LIMIT = 5000

        /** スクリーンショットの置き場所（Pictures/Screenshots や DCIM/Screenshots。機種で違うので、フォルダの名前で見分ける） */
        private const val SCREENSHOT_FOLDERS = "%/Screenshots/%"

        /** 写真を読む権限（どれか1つあれば読める） */
        val PERMISSIONS = arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
    }

    /** 写真を読めるか（すべての写真、または選んだ写真だけ） */
    fun hasAccess(): Boolean = PERMISSIONS.any {
        ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
    }

    /** 選んだ写真だけを許可されているか（すべての写真は読めない） */
    fun isPartialAccess(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_MEDIA_IMAGES) != PackageManager.PERMISSION_GRANTED &&
                hasAccess()

    /**
     * [start]〜[end] に撮った写真（古い順。[newestFirst] なら新しい順）
     *
     * スクリーンショットは、[screenshots]（ふだんは設定の [PhotoSettingsStore.screenshots]）のときだけ入れる。上限の数に入れないよう、読むときに外す。
     * 上限を超えるときは、[newestFirst] なら新しい方から、そうでなければ古い方から [limit] 枚を読む。
     * 呼び出し元のスレッドで問い合わせるので、IO のスレッドから呼ぶ。
     */
    private fun query(
        start: Long, end: Long, limit: Int = LIMIT, newestFirst: Boolean = false, screenshots: Boolean = settings.screenshots.value
    ): List<DevicePhoto> {
        if (!hasAccess()) return emptyList()
        val uri = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        val projection = arrayOf(MediaStore.Images.Media._ID, MediaStore.Images.Media.DATE_TAKEN)
        val selection = StringBuilder("${MediaStore.Images.Media.DATE_TAKEN} BETWEEN ? AND ?")
        val selectionArgs = mutableListOf(start.toString(), end.toString())
        if (!screenshots) {
            val path = MediaStore.Images.Media.RELATIVE_PATH
            selection.append(" AND ($path IS NULL OR $path NOT LIKE ?)")
            selectionArgs += SCREENSHOT_FOLDERS
        }
        return try {
            // 並び順の文字列に LIMIT を書くと Android 11 以降は例外になるので、引数で渡す
            val args = Bundle().apply {
                putString(ContentResolver.QUERY_ARG_SQL_SELECTION, selection.toString())
                putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, selectionArgs.toTypedArray())
                putStringArray(ContentResolver.QUERY_ARG_SORT_COLUMNS, arrayOf(MediaStore.Images.Media.DATE_TAKEN))
                putInt(
                    ContentResolver.QUERY_ARG_SORT_DIRECTION,
                    if (newestFirst) ContentResolver.QUERY_SORT_DIRECTION_DESCENDING else ContentResolver.QUERY_SORT_DIRECTION_ASCENDING
                )
                putInt(ContentResolver.QUERY_ARG_LIMIT, limit)
            }
            context.contentResolver.query(uri, projection, args, null)?.use { c ->
                val id = c.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
                val taken = c.getColumnIndexOrThrow(MediaStore.Images.Media.DATE_TAKEN)
                buildList {
                    while (c.moveToNext()) {
                        add(DevicePhoto(ContentUris.withAppendedId(uri, c.getLong(id)).toString(), c.getLong(taken)))
                    }
                }
            }.orEmpty()
        } catch (e: Exception) {
            Log.w(TAG, "写真を読めませんでした: ${e.message}")
            emptyList()
        }
    }

    /** 写真が増えた・消えたときと、スクリーンショットを出すかを変えたときに知らせる */
    private fun changes(): Flow<Unit> = combine(mediaChanges(), settings.screenshots) { _, _ -> }

    private fun mediaChanges(): Flow<Unit> = callbackFlow {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                trySend(Unit)
            }
        }
        trySend(Unit)
        context.contentResolver.registerContentObserver(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, true, observer)
        awaitClose { context.contentResolver.unregisterContentObserver(observer) }
    }

    /**
     * [start]〜[end] の区間に付ける写真を監視する（設定がオフ・権限がなければ空）
     *
     * @param longRange 何か月にもわたる区間か（写真が多いので、上限を上げて新しい方から読む）
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun observeLinks(start: Long, end: Long, slots: List<PhotoLinks.Slot>, longRange: Boolean = false): Flow<Map<Long, List<LinkedPhoto>>> =
        settings.enabled.flatMapLatest { enabled ->
            if (!enabled || !hasAccess()) return@flatMapLatest flowOf(emptyMap())
            combine(changes().map { if (longRange) query(start, end, PLACE_LIMIT, newestFirst = true) else query(start, end) }, photoOverrideDao.observeAll()) { photos, overrides ->
                PhotoLinks.assign(slots, photos, overrides)
            }
        }.flowOn(Dispatchers.IO)

    /**
     * [start]〜[end] に撮った写真のうち、外した写真（滞在の操作で「外した写真を戻す」に使う）
     *
     * スクリーンショットを出さない設定でも含める（含めないと、あとで設定をオンにしたときに外れたまま残る）。
     */
    suspend fun excludedBetween(start: Long, end: Long): List<String> = withContext(Dispatchers.IO) {
        val excluded = photoOverrideDao.getAll().filter { it.kind == PhotoOverrideEntity.KIND_EXCLUDE }.map { it.uri }.toSet()
        if (excluded.isEmpty()) return@withContext emptyList()
        query(start, end, screenshots = true).map { it.uri }.filter { it in excluded }
    }

    /**
     * 写真選択で選んだ写真を付けられるようにして、撮影時刻を読む（読めなければ null）
     *
     * 写真選択の URI は、許可を残さないとアプリを開き直したときに読めなくなる。
     */
    suspend fun adoptPicked(uri: Uri): Long? = withContext(Dispatchers.IO) {
        runCatching { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        runCatching {
            context.contentResolver.query(uri, arrayOf(MediaStore.MediaColumns.DATE_TAKEN), null, null, null)?.use { c ->
                if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else null
            }
        }.getOrNull()
    }

    /**
     * 場所で撮った写真を監視する（新しい順）
     *
     * 訪問の時間帯（[visits]）は呼び出し元が変わるたびに作り直す。写真を外す・戻す・追加する（写真の修正）、
     * 写真の設定、端末の写真が増える・消えるときは、ここで読み直す。
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun observeForPlace(placeId: Long, visits: List<Pair<Long, Long>>): Flow<List<LinkedPhoto>> =
        settings.enabled.flatMapLatest { enabled ->
            if (!enabled || visits.isEmpty()) return@flatMapLatest flowOf(emptyList())
            // 長く通っている場所は写真が多いので、新しい方から読む（場所の画像は最新の写真を使う）
            val photos = if (hasAccess()) {
                changes().map { query(visits.minOf { it.first }, visits.maxOf { it.second }, limit = PLACE_LIMIT, newestFirst = true) }
            } else {
                flowOf(emptyList())
            }
            combine(photos, photoOverrideDao.observeAll()) { list, overrides -> PhotoLinks.forPlace(placeId, visits, list, overrides) }
        }.flowOn(Dispatchers.IO)
}
