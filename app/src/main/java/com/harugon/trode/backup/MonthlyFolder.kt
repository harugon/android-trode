package com.harugon.trode.backup

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import com.harugon.trode.R
import com.harugon.trode.i18n.txt
import java.io.File
import java.io.IOException
import java.io.InputStream
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject

/** 選んだフォルダ [tree] の中の、文書 [id] のフォルダを読み書きする */
internal class DocumentFolder(private val resolver: ContentResolver, private val tree: Uri, private val id: String) {

    data class Child(val id: String, val name: String, val size: Long?, val isFolder: Boolean)

    fun children(): List<Child> {
        val uri = DocumentsContract.buildChildDocumentsUriUsingTree(tree, id)
        val columns = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_SIZE, Document.COLUMN_MIME_TYPE)
        val cursor = resolver.query(uri, columns, null as Bundle?, null) ?: throw IOException(txt(R.string.couldnt_read_the_backup_folder))
        return cursor.use { c ->
            // 一部しか返っていない一覧で「ない」と決めない
            if ((c.extras ?: Bundle.EMPTY).getBoolean(DocumentsContract.EXTRA_LOADING)) throw IOException(txt(R.string.the_backup_folder_is_still_loading_try))
            buildList {
                while (c.moveToNext()) {
                    add(Child(c.getString(0), c.getString(1).orEmpty(), if (c.isNull(2)) null else c.getLong(2), c.getString(3) == Document.MIME_TYPE_DIR))
                }
            }
        }
    }

    fun create(mimeType: String, name: String): String {
        val uri = DocumentsContract.createDocument(resolver, uri(id), mimeType, name) ?: throw IOException(txt(R.string.couldnt_create_a_file_in_the_backup))
        return DocumentsContract.getDocumentId(uri)
    }

    /** 実際に付いた名前（保存先のアプリが変えることがある） */
    fun nameOf(documentId: String): String? =
        resolver.query(uri(documentId), arrayOf(Document.COLUMN_DISPLAY_NAME), null as Bundle?, null)?.use { if (it.moveToFirst()) it.getString(0) else null }

    fun write(documentId: String, file: File) {
        val out = resolver.openOutputStream(uri(documentId), "wt") ?: throw IOException(txt(R.string.couldnt_open_the_backup_location))
        out.use { o -> file.inputStream().use { it.copyTo(o, 64 * 1024) } }
    }

    fun read(documentId: String): InputStream = resolver.openInputStream(uri(documentId)) ?: throw IOException(txt(R.string.couldnt_open_the_file))

    fun delete(documentId: String): Boolean = DocumentsContract.deleteDocument(resolver, uri(documentId))

    fun folder(documentId: String) = DocumentFolder(resolver, tree, documentId)

    private fun uri(documentId: String) = DocumentsContract.buildDocumentUriUsingTree(tree, documentId)

    companion object {
        fun root(resolver: ContentResolver, tree: Uri) = DocumentFolder(resolver, tree, DocumentsContract.getTreeDocumentId(tree))
    }
}

/** 選んだフォルダの中の、この端末のフォルダ [name] に置く（同じフォルダを何台で使っても混ざらない） */
internal class FolderMonthlyTarget(private val root: DocumentFolder, private val name: String) : MonthlyTarget {

    private var opened: DocumentFolder? = null
    private var ids: MutableMap<String, String> = mutableMapOf()

    private fun folder(): DocumentFolder = opened ?: root.run {
        val existing = children().firstOrNull { it.isFolder && it.name == name }
        folder(existing?.id ?: create(Document.MIME_TYPE_DIR, name))
    }.also { opened = it }

    override suspend fun list(): Map<String, Long?> {
        val files = folder().children().filter { !it.isFolder }
        ids = files.associateTo(mutableMapOf()) { it.name to it.id }
        return files.associate { it.name to it.size }
    }

    override suspend fun put(name: String, file: File): String {
        val folder = folder()
        val sha = MonthlyFormat.sha256(file)
        // 同じ名前のものがあれば、同じ中身ならそのまま使い、中身が違えば（書きかけ・壊れた）書き直す。
        // 読めないだけのものは、中身が正しいかもしれないので上書きしない
        val existing = ids[name]
        if (existing != null) {
            val before = hashOf(existing) ?: throw IOException(txt(R.string.couldnt_read_a_file_already_in_the))
            if (before == sha) return name
        }
        val id = existing ?: folder.create("application/zip", name)
        try {
            folder.write(id, file)
            if (hashOf(id) != sha) throw IOException(txt(R.string.the_saved_file_had_different_contents))
        } catch (e: Exception) {
            // 消すのは、今回作ったものだけ（前からあるものは、ほかの本体も使っている）
            if (existing == null) runCatching { folder.delete(id) }
            throw e
        }
        val actual = folder.nameOf(id) ?: name
        ids[actual] = id
        return actual
    }

    override suspend fun intact(file: MonthFile): Boolean {
        val id = ids[file.name] ?: return false
        return hashOf(id) == file.sha256
    }

    /** 読めなければ null */
    private fun hashOf(id: String): String? =
        try { folder().read(id).use(MonthlyFormat::sha256) } catch (e: Exception) { null }

    override suspend fun delete(name: String) {
        val id = ids[name] ?: return
        if (!folder().delete(id)) throw IOException(txt(R.string.couldnt_delete_a_file_in_the_backup))
        ids.remove(name)
    }
}

/** 復元のために選んだフォルダから読む */
internal class FolderMonthlySource private constructor(private val folder: DocumentFolder, private val ids: Map<String, String>) : MonthlySource {
    override fun names(): Set<String> = ids.keys
    override fun open(name: String): InputStream = folder.read(ids.getValue(name))

    companion object {
        /** 選んだフォルダそのものか、その中の端末のフォルダを開く */
        fun open(resolver: ContentResolver, tree: Uri): FolderMonthlySource {
            val root = DocumentFolder.root(resolver, tree)
            fun source(folder: DocumentFolder, children: List<DocumentFolder.Child>) =
                FolderMonthlySource(folder, children.filter { !it.isFolder }.associate { it.name to it.id })
                    .takeIf { it.names().any(MonthlyFormat::isBaseFile) }

            val children = root.children()
            source(root, children)?.let { return it }
            val devices = children.filter { it.isFolder && it.name.startsWith(MonthlyFormat.DIR_PREFIX) }
                .mapNotNull { child -> root.folder(child.id).let { source(it, it.children()) } }
            // どの端末のものかを勝手に決めない
            if (devices.size > 1) throw MonthlyRestore.Problem(txt(R.string.there_are_backups_from_more_than_one, MonthlyFormat.DIR_PREFIX))
            return devices.firstOrNull() ?: throw MonthlyRestore.Problem(txt(R.string.no_monthly_backup_found_choose_the, MonthlyFormat.DIR_PREFIX))
        }
    }
}

/** 選んだフォルダへ、月ごとのバックアップを置く（自動バックアップと「今すぐバックアップ」） */
class MonthlyFolderBackup @Inject constructor(
    @ApplicationContext private val context: Context,
    private val manager: MonthlyBackupManager,
    private val settings: BackupSettingsStore
) {
    suspend fun run(config: AutoBackupConfig): BackupManifest {
        val tree = config.folder ?: error(txt(R.string.no_backup_folder_is_selected))
        val target = FolderMonthlyTarget(DocumentFolder.root(context.contentResolver, tree), settings.monthlyFolderName())
        val outcome = manager.run(
            target,
            readLedger = { settings.monthlyLedger(tree) },
            writeLedger = { settings.saveMonthlyLedger(tree, it) },
            check = { check(settings.config.value.generation == config.generation) { txt(R.string.the_backup_folder_has_changed) } }
        )
        return (outcome as MonthlyBackupManager.Outcome.Done).manifest
    }
}
