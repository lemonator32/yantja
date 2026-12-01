package com.yantja.app.core.backup

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/**
 * The folder backups go to (docs/EXPORT_AND_BACKUP.md, "Automatic backups"). Its top level holds the metadata
 * archives; [MEDIA] holds every media file they refer to, named `<sha256>.<extension>`. A directory argument of null
 * means the top level. Only the top level and [MEDIA] are ever used.
 */
interface BackupFolder {
    data class FileInfo(val name: String, val size: Long?)

    /** The files (not folders) in [dir]; empty when it does not exist. */
    fun list(dir: String?): List<FileInfo>

    /** Creates [name] in [dir], or replaces what is there. [dir] is created when missing. */
    fun write(dir: String?, name: String, mimeType: String): OutputStream

    /** The file, or null when there is none. */
    fun read(dir: String?, name: String): InputStream?

    fun delete(dir: String?, name: String): Boolean

    companion object {
        const val MEDIA = "media"
    }
}

/**
 * A [BackupFolder] in a folder the user picked with the system folder picker. Listings are cached for the life of
 * the object, so use a new one for each run.
 */
class SafBackupFolder(private val resolver: ContentResolver, private val tree: Uri) : BackupFolder {
    private data class Child(val id: String, val size: Long?, val isDirectory: Boolean)

    private val rootId: String = DocumentsContract.getTreeDocumentId(tree)
    private val children = HashMap<String, MutableMap<String, Child>>()

    override fun list(dir: String?): List<BackupFolder.FileInfo> {
        val id = directory(dir, create = false) ?: return emptyList()
        return childrenOf(id).filterValues { !it.isDirectory }.map { (name, child) ->
            BackupFolder.FileInfo(name, child.size)
        }
    }

    override fun write(dir: String?, name: String, mimeType: String): OutputStream {
        val parent = directory(dir, create = true)!!
        val siblings = childrenOf(parent)
        val existing = siblings[name]?.takeIf { !it.isDirectory }
        val uri = if (existing != null) {
            document(existing.id)
        } else {
            val created = DocumentsContract.createDocument(resolver, document(parent), mimeType, name)
                ?: throw IOException("Cannot create $name in the backup folder")
            siblings[name] = Child(DocumentsContract.getDocumentId(created), null, false)
            created
        }
        return resolver.openOutputStream(uri, "wt") ?: throw IOException("Cannot write $name")
    }

    override fun read(dir: String?, name: String): InputStream? {
        val parent = directory(dir, create = false) ?: return null
        val child = childrenOf(parent)[name]?.takeIf { !it.isDirectory } ?: return null
        return try {
            resolver.openInputStream(document(child.id))
        } catch (e: FileNotFoundException) {
            null
        }
    }

    override fun delete(dir: String?, name: String): Boolean {
        val parent = directory(dir, create = false) ?: return false
        val siblings = childrenOf(parent)
        val child = siblings[name]?.takeIf { !it.isDirectory } ?: return false
        val deleted = try {
            DocumentsContract.deleteDocument(resolver, document(child.id))
        } catch (e: FileNotFoundException) {
            true
        }
        if (deleted) siblings.remove(name)
        return deleted
    }

    private fun directory(dir: String?, create: Boolean): String? {
        if (dir == null) return rootId
        val top = childrenOf(rootId)
        top[dir]?.let { return it.id.takeIf { _ -> it.isDirectory } }
        if (!create) return null
        val created = DocumentsContract.createDocument(resolver, document(rootId), Document.MIME_TYPE_DIR, dir)
            ?: throw IOException("Cannot create $dir in the backup folder")
        val id = DocumentsContract.getDocumentId(created)
        top[dir] = Child(id, null, true)
        children[id] = HashMap()
        return id
    }

    /** One query per folder: listing a media folder of thousands of files one lookup at a time would be slow. */
    private fun childrenOf(parentId: String): MutableMap<String, Child> = children.getOrPut(parentId) {
        val found = HashMap<String, Child>()
        val columns = arrayOf(
            Document.COLUMN_DOCUMENT_ID,
            Document.COLUMN_DISPLAY_NAME,
            Document.COLUMN_SIZE,
            Document.COLUMN_MIME_TYPE,
        )
        val uri = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parentId)
        val cursor = resolver.query(uri, columns, null, null, null)
            ?: throw IOException("Cannot read the backup folder")
        cursor.use {
            while (it.moveToNext()) {
                val name = it.getString(1) ?: continue
                val size = if (it.isNull(2)) null else it.getLong(2)
                found[name] = Child(it.getString(0), size, it.getString(3) == Document.MIME_TYPE_DIR)
            }
        }
        found
    }

    private fun document(id: String): Uri = DocumentsContract.buildDocumentUriUsingTree(tree, id)
}
