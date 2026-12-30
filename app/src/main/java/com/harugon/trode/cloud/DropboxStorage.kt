package com.harugon.trode.cloud

import com.dropbox.core.DbxException
import com.dropbox.core.DbxRequestConfig
import com.dropbox.core.InvalidAccessTokenException
import com.dropbox.core.NetworkIOException
import com.dropbox.core.RetryException
import com.dropbox.core.oauth.DbxCredential
import com.dropbox.core.v2.DbxClientV2
import com.dropbox.core.v2.files.CommitInfo
import com.dropbox.core.v2.files.FileMetadata
import com.dropbox.core.v2.files.ListFolderErrorException
import com.dropbox.core.v2.files.UploadSessionCursor
import com.dropbox.core.v2.files.WriteMode
import com.harugon.trode.BuildConfig
import com.harugon.trode.R
import com.harugon.trode.backup.MonthlyFormat.toHex
import com.harugon.trode.i18n.txt
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/**
 * Dropbox のアプリ専用のフォルダ（アプリ/Trode）への読み書き
 *
 * アプリフォルダの権限で作った Dropbox のアプリなので、パスの「/」はアプリ専用のフォルダを指し、
 * ほかのファイルは見えない・触れない。
 * テストでは偽物に差し替える。
 */
interface DropboxStorage {
    /** [file] を [path] に置き、届いた中身が同じか確かめる（同じ名前があれば上書き。Dropbox に前の版が残る） */
    fun upload(path: String, file: File)

    /** [folder] の中のファイルの名前（フォルダがなければ空） */
    fun listFileNames(folder: String): List<String>

    /** [folder] の中のファイルの名前と大きさ（フォルダがなければ空） */
    fun listFiles(folder: String): Map<String, Long>

    fun delete(path: String)
}

/** Dropbox の content_hash（4MB ごとの SHA-256 をつなげたものの SHA-256） */
internal fun dropboxContentHash(file: File): String {
    val whole = MessageDigest.getInstance("SHA-256")
    file.inputStream().use { input ->
        while (true) {
            val block = input.readNBytes(4 * 1024 * 1024)
            if (block.isEmpty()) break
            whole.update(MessageDigest.getInstance("SHA-256").digest(block))
        }
    }
    return whole.digest().toHex()
}

/**
 * Dropbox とのやりとりの失敗
 *
 * @property reconnect 認可が無効になった（ユーザーが Dropbox 側で取り消した等）。つなぎ直すしかない
 * @property transient 通信できないなど、時間をおけば直りそうなもの
 */
class DropboxFailure(message: String, val reconnect: Boolean = false, val transient: Boolean = false, cause: Throwable? = null) :
    IOException(message, cause)

/** 公式の SDK で Dropbox とやりとりする */
class SdkDropboxStorage(credential: DbxCredential) : DropboxStorage {

    companion object {
        /** 1回で送れる大きさ（API の上限は 150MB。超えるものは分けて送る） */
        private const val SINGLE_UPLOAD_LIMIT = 140L * 1024 * 1024
        private const val CHUNK = 32L * 1024 * 1024

        /** 認可で求める権限（Dropbox のアプリの設定で、同じものを有効にしておく） */
        val SCOPES = listOf("account_info.read", "files.metadata.read", "files.content.write")

        fun requestConfig(): DbxRequestConfig =
            DbxRequestConfig.newBuilder("Trode/${BuildConfig.VERSION_NAME}").withAutoRetryEnabled().build()

        fun readCredential(json: String): DbxCredential = DbxCredential.Reader.readFully(json)

        fun writeCredential(credential: DbxCredential): String = DbxCredential.Writer.writeToString(credential)

        /** SDK の例外を、画面に出せる理由に直す */
        fun describe(e: Throwable): DropboxFailure = when (e) {
            is DropboxFailure -> e
            is InvalidAccessTokenException ->
                DropboxFailure(txt(R.string.the_dropbox_connection_is_no_longer), reconnect = true, cause = e)
            is NetworkIOException -> DropboxFailure(txt(R.string.couldnt_connect_to_dropbox), transient = true, cause = e)
            is RetryException -> DropboxFailure(txt(R.string.dropbox_is_busy_trode_will_send_it_later), transient = true, cause = e)
            is DbxException -> DropboxFailure(txt(R.string.dropbox_returned_an_error, e.message ?: e.javaClass.simpleName), cause = e)
            is IOException -> DropboxFailure(txt(R.string.couldnt_send, e.message ?: e.javaClass.simpleName), transient = true, cause = e)
            else -> DropboxFailure(e.message ?: e.javaClass.simpleName, cause = e)
        }
    }

    private val client = DbxClientV2(requestConfig(), credential)

    /** つないだアカウントの名前 */
    fun accountName(): String = wrap { client.users().currentAccount.name.displayName }

    /** 認可を取り消す（接続を切るとき） */
    fun revoke() = wrap { client.auth().tokenRevoke() }

    override fun upload(path: String, file: File) = wrap {
        val size = file.length()
        val sent = if (size <= SINGLE_UPLOAD_LIMIT) {
            file.inputStream().use { client.files().uploadBuilder(path).withMode(WriteMode.OVERWRITE).uploadAndFinish(it) }
        } else {
            uploadInChunks(path, file, size)
        }
        if (sent.contentHash != null && sent.contentHash != dropboxContentHash(file)) {
            throw DropboxFailure(txt(R.string.the_file_changed_while_it_was_being_sent), transient = true)
        }
    }

    private fun uploadInChunks(path: String, file: File, size: Long): FileMetadata = file.inputStream().use { input ->
        val sessionId = client.files().uploadSessionStart().uploadAndFinish(input, CHUNK).sessionId
        var offset = CHUNK
        while (size - offset > CHUNK) {
            client.files().uploadSessionAppendV2(UploadSessionCursor(sessionId, offset)).uploadAndFinish(input, CHUNK)
            offset += CHUNK
        }
        val commit = CommitInfo.newBuilder(path).withMode(WriteMode.OVERWRITE).build()
        client.files().uploadSessionFinish(UploadSessionCursor(sessionId, offset), commit).uploadAndFinish(input, size - offset)
    }

    override fun listFileNames(folder: String): List<String> = listFiles(folder).keys.toList()

    override fun listFiles(folder: String): Map<String, Long> = wrap {
        val files = mutableMapOf<String, Long>()
        var result = try {
            client.files().listFolder(folder)
        } catch (e: ListFolderErrorException) {
            if (e.errorValue.isPath && e.errorValue.pathValue.isNotFound) return@wrap emptyMap()
            throw e
        }
        while (true) {
            result.entries.filterIsInstance<FileMetadata>().associateTo(files) { it.name to it.size }
            if (!result.hasMore) break
            result = client.files().listFolderContinue(result.cursor)
        }
        files
    }

    override fun delete(path: String) = wrap { client.files().deleteV2(path); Unit }

    private inline fun <T> wrap(block: () -> T): T = try {
        block()
    } catch (e: Exception) {
        throw describe(e)
    }
}
