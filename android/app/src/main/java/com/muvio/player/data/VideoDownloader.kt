package com.muvio.player.data

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.os.Environment
import com.muvio.player.model.DownloadRecord
import java.net.URI

class VideoDownloader(private val context: Context) {
    private val manager = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager

    fun enqueue(title: String, url: String, referer: String = ""): DownloadRecord {
        val safeName = title.replace(Regex("""[<>:"/\\|?*\x00-\x1f]+"""), " ").trim().take(80).ifEmpty { "muvio_video" }
        val ext = when {
            ".m3u8" in url.lowercase() -> ".m3u8"
            ".webm" in url.lowercase() -> ".webm"
            ".mkv" in url.lowercase() -> ".mkv"
            else -> ".mp4"
        }
        val fileName = "$safeName$ext"
        val req = DownloadManager.Request(Uri.parse(url))
            .setTitle(title)
            .setDescription("幕影 · Muvio 视频下载")
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, "Muvio/$fileName")
            .addRequestHeader("User-Agent", CatalogEngine.USER_AGENT)
        if (referer.isNotBlank()) {
            req.addRequestHeader("Referer", referer)
            runCatching {
                val u = URI(referer)
                if (!u.scheme.isNullOrBlank() && !u.host.isNullOrBlank()) {
                    req.addRequestHeader("Origin", "${u.scheme}://${u.host}")
                }
            }
        }
        val id = manager.enqueue(req)
        return DownloadRecord(
            id = id,
            title = title,
            url = url,
            fileName = fileName,
            status = "下载中",
            progress = 0,
        )
    }

    fun refresh(records: List<DownloadRecord>): List<DownloadRecord> {
        if (records.isEmpty()) return records
        return records.map { rec ->
            if (rec.id <= 0L) return@map rec
            val query = DownloadManager.Query().setFilterById(rec.id)
            runCatching {
                manager.query(query)?.use { cursor ->
                    if (!cursor.moveToFirst()) return@runCatching rec
                    val statusInt = cursor.getInt(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
                    val downloaded = cursor.getLong(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR))
                    val total = cursor.getLong(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES))
                    val localUri = cursor.getString(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_LOCAL_URI)).orEmpty()
                    val pct = if (total > 0) ((downloaded * 100) / total).toInt().coerceIn(0, 100) else rec.progress
                    val label = when (statusInt) {
                        DownloadManager.STATUS_SUCCESSFUL -> "已完成"
                        DownloadManager.STATUS_FAILED -> "失败"
                        DownloadManager.STATUS_PAUSED -> "已暂停"
                        DownloadManager.STATUS_PENDING -> "排队中"
                        else -> "下载中"
                    }
                    rec.copy(status = label, progress = if (label == "已完成") 100 else pct, localUri = localUri)
                } ?: rec
            }.getOrDefault(rec)
        }
    }

    fun cancel(id: Long) {
        if (id > 0L) runCatching { manager.remove(id) }
    }
}
