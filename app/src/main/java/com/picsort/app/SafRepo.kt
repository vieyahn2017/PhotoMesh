package com.picsort.app

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import java.io.IOException

/**
 * 基于 SAF（Storage Access Framework）的文件夹操作。
 * 不需要任何存储权限：写入权限来自用户选择的目录授权。
 */
object SafRepo {

    data class DocEntry(
        val docId: String,
        val name: String,
        val mime: String?,
        val isDir: Boolean,
        val size: Long,
        val lastModified: Long
    )

    private val IMAGE_EXTENSIONS = setOf(
        "jpg", "jpeg", "jpe", "jfif", "png", "webp", "gif", "bmp",
        "heic", "heif", "avif", "dng", "tif", "tiff"
    )

    private fun isImage(mime: String?, name: String): Boolean {
        if (mime != null && mime.startsWith("image/")) return true
        return name.substringAfterLast('.', "").lowercase() in IMAGE_EXTENSIONS
    }

    /** 列出某个目录下的直接子项 */
    fun queryChildren(
        resolver: ContentResolver,
        treeUri: Uri,
        parentDocId: String
    ): List<DocEntry> {
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED
        )
        val result = ArrayList<DocEntry>()
        resolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
            while (cursor.moveToNext()) {
                val docId = cursor.getString(0) ?: continue
                val name = cursor.getString(1) ?: continue
                val mime = cursor.getString(2)
                result.add(
                    DocEntry(
                        docId = docId,
                        name = name,
                        mime = mime,
                        isDir = mime == DocumentsContract.Document.MIME_TYPE_DIR,
                        size = cursor.getLong(3),
                        lastModified = cursor.getLong(4)
                    )
                )
            }
        }
        return result
    }

    /** 当前文件夹（根目录）下的图片，按文件名排序 */
    fun listImages(resolver: ContentResolver, treeUri: Uri): List<ImageItem> {
        val rootId = DocumentsContract.getTreeDocumentId(treeUri)
        return queryChildren(resolver, treeUri, rootId)
            .asSequence()
            .filter { !it.isDir && isImage(it.mime, it.name) }
            .map {
                ImageItem(
                    uri = DocumentsContract.buildDocumentUriUsingTree(treeUri, it.docId),
                    docId = it.docId,
                    name = it.name,
                    size = it.size,
                    mime = it.mime
                )
            }
            .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
            .toList()
    }

    /** 当前文件夹的显示名，用于拼出「文件夹名_分类」子文件夹 */
    fun folderDisplayName(resolver: ContentResolver, treeUri: Uri): String {
        val rootId = DocumentsContract.getTreeDocumentId(treeUri)
        val documentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, rootId)
        try {
            resolver.query(
                documentUri,
                arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
                null, null, null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val name = cursor.getString(0)
                    if (!name.isNullOrBlank()) return name
                }
            }
        } catch (e: Exception) {
            // 拿不到就退回 docId
        }
        return rootId.substringAfterLast(':').substringAfterLast('/')
    }

    /** 当前文件夹下的直接子目录名 */
    fun listSubDirs(resolver: ContentResolver, treeUri: Uri): List<String> {
        val rootId = DocumentsContract.getTreeDocumentId(treeUri)
        return queryChildren(resolver, treeUri, rootId)
            .filter { it.isDir }
            .map { it.name }
    }

    /** 取分类文件夹的 docId，不存在就在当前文件夹下新建 */
    fun ensureCategoryDir(resolver: ContentResolver, treeUri: Uri, name: String): String {
        val rootId = DocumentsContract.getTreeDocumentId(treeUri)
        queryChildren(resolver, treeUri, rootId)
            .firstOrNull { it.isDir && it.name == name }
            ?.let { return it.docId }

        val parent = DocumentsContract.buildDocumentUriUsingTree(treeUri, rootId)
        val created = DocumentsContract.createDocument(
            resolver,
            parent,
            DocumentsContract.Document.MIME_TYPE_DIR,
            name
        ) ?: throw IOException("无法创建分类文件夹：$name")
        return DocumentsContract.getDocumentId(created)
    }

    /** 把一张图片移动到分类文件夹（同目录树内：复制 + 删除源文件） */
    fun moveImage(
        resolver: ContentResolver,
        treeUri: Uri,
        item: ImageItem,
        targetDirId: String
    ): Boolean {
        val source = DocumentsContract.buildDocumentUriUsingTree(treeUri, item.docId)
        val targetParent = DocumentsContract.buildDocumentUriUsingTree(treeUri, targetDirId)

        val copied = try {
            DocumentsContract.copyDocument(resolver, source, targetParent) != null
        } catch (e: Exception) {
            false
        }
        val copyOk = copied || copyManually(resolver, source, item, targetParent)
        if (!copyOk) return false

        return try {
            DocumentsContract.deleteDocument(resolver, source)
        } catch (e: Exception) {
            false
        }
    }

    /** 部分 provider 不支持 copyDocument，退化为流式复制 */
    private fun copyManually(
        resolver: ContentResolver,
        source: Uri,
        item: ImageItem,
        targetParent: Uri
    ): Boolean {
        val mime = item.mime ?: resolver.getType(source) ?: "application/octet-stream"
        val newDoc = try {
            DocumentsContract.createDocument(resolver, targetParent, mime, item.name)
        } catch (e: Exception) {
            null
        } ?: return false

        var ok = false
        try {
            resolver.openInputStream(source)?.use { src ->
                resolver.openOutputStream(newDoc, "w")?.use { dst ->
                    src.copyTo(dst)
                    ok = true
                }
            }
        } catch (e: Exception) {
            ok = false
        }
        if (!ok) {
            try {
                DocumentsContract.deleteDocument(resolver, newDoc)
            } catch (ignored: Exception) {
            }
        }
        return ok
    }
}
