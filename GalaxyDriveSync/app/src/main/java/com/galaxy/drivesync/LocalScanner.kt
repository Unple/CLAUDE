package com.galaxy.drivesync

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document

/**
 * 🔍 "우편함 살펴보기" 담당
 *
 * 사용자가 고른 폴더 안을 (하위 폴더까지) 전부 훑어서
 * 파일 목록을 만들어 줍니다.
 */
data class LocalFile(
    val uri: Uri,          // 파일을 열 때 쓰는 주소
    val relPath: String,   // 고른 폴더 기준 경로 예) "사진/2026/a.jpg"
    val name: String,
    val mime: String,
    val size: Long,
    val modified: Long
)

object LocalScanner {

    fun scan(ctx: Context, treeUri: Uri): List<LocalFile> {
        val out = ArrayList<LocalFile>()
        val rootId = DocumentsContract.getTreeDocumentId(treeUri)
        walk(ctx, treeUri, rootId, "", out)
        return out
    }

    private fun walk(ctx: Context, tree: Uri, docId: String, prefix: String, out: MutableList<LocalFile>) {
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId)
        val cols = arrayOf(
            Document.COLUMN_DOCUMENT_ID,
            Document.COLUMN_DISPLAY_NAME,
            Document.COLUMN_MIME_TYPE,
            Document.COLUMN_SIZE,
            Document.COLUMN_LAST_MODIFIED
        )
        ctx.contentResolver.query(childrenUri, cols, null, null, null)?.use { c ->
            while (c.moveToNext()) {
                val id = c.getString(0)
                val name = c.getString(1) ?: continue
                val mime = c.getString(2) ?: "application/octet-stream"
                // 숨김 파일(.으로 시작), 휴지통/임시 파일은 건너뜀
                if (name.startsWith(".")) continue

                val rel = if (prefix.isEmpty()) name else "$prefix/$name"
                if (mime == Document.MIME_TYPE_DIR) {
                    walk(ctx, tree, id, rel, out)          // 하위 폴더 안으로 들어가기
                } else {
                    out += LocalFile(
                        uri = DocumentsContract.buildDocumentUriUsingTree(tree, id),
                        relPath = rel,
                        name = name,
                        mime = mime,
                        size = if (c.isNull(3)) -1 else c.getLong(3),
                        modified = if (c.isNull(4)) 0 else c.getLong(4)
                    )
                }
            }
        }
    }
}
