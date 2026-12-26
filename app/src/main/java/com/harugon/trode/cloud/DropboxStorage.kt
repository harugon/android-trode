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
import java.io.File
import java.io.IOException

/**
 * Dropbox のアプリ専用のフォルダ（アプリ/Trode）への読み書き
 *
 * アプリフォルダの権限で作った Dropbox のアプリなので、パスの「/」はアプリ専用のフォルダを指し、
 * ほかのファイルは見えない・触れない。
 * テストでは偽物に差し替える。
 */
interface DropboxStorage {
    /** [file] を [path] に置く（同じ名前があれば上書き。Dropbox に前の版が残る） */
    fun upload(path: String, file: File)

    /** [folder] の中のファイルの名前（フォルダがなければ空） */
    fun listFileNames(folder: String): List<String>

    fun delete(path: String)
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
                DropboxFailure("Dropbox との接続が無効になりました。もう一度つないでください", reconnect = true, cause = e)
            is NetworkIOException -> DropboxFailure("Dropbox に接続できませんでした", transient = true, cause = e)
            is RetryException -> DropboxFailure("Dropbox が混み合っています。あとで送り直します", transient = true, cause = e)
            is DbxException -> DropboxFailure("Dropbox でエラーになりました（${e.message ?: e.javaClass.simpleName}）", cause = e)
            is IOException -> DropboxFailure("送れませんでした（${e.message ?: e.javaClass.simpleName}）", transient = true, cause = e)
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
        if (size <= SINGLE_UPLOAD_LIMIT) {
            file.inputStream().use { client.files().uploadBuilder(path).withMode(WriteMode.OVERWRITE).uploadAndFinish(it) }
        } else {
            uploadInChunks(path, file, size)
        }
        Unit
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

    override fun listFileNames(folder: String): List<String> = wrap {
        val names = mutableListOf<String>()
        var result = try {
            client.files().listFolder(folder)
        } catch (e: ListFolderErrorException) {
            if (e.errorValue.isPath && e.errorValue.pathValue.isNotFound) return@wrap emptyList()
            throw e
        }
        while (true) {
            result.entries.filterIsInstance<FileMetadata>().mapTo(names) { it.name }
            if (!result.hasMore) break
            result = client.files().listFolderContinue(result.cursor)
        }
        names
    }

    override fun delete(path: String) = wrap { client.files().deleteV2(path); Unit }

    private inline fun <T> wrap(block: () -> T): T = try {
        block()
    } catch (e: Exception) {
        throw describe(e)
    }
}
