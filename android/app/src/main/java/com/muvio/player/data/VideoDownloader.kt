package com.muvio.player.data

import android.app.DownloadManager
import android.content.Context
import com.muvio.player.model.DownloadRecord

class VideoDownloader(private val context: Context) {
    private val manager = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager

    fun refresh(records: List<DownloadRecord>): List<DownloadRecord> {
        if (records.isEmpty()) return records
        return records.map { rec ->
            if (rec.id <= 0L) return@map rec
            val query = DownloadManager.Query().setFilterById(rec.id)
            runCatching {
                manager.query(query)?.use { cursor ->
                    if (!cursor.moveToFirst()) return@runCatching rec.copy(status = "失败", localUri = "")
                    val statusInt = cursor.getInt(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
                    val downloaded = cursor.getLong(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR))
                    val total = cursor.getLong(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES))
                    val manifestOnly = OfflineDownloads.isHls(rec.url) || rec.fileName.endsWith(".m3u8", ignoreCase = true)
                    val localUri = if (statusInt == DownloadManager.STATUS_SUCCESSFUL && !manifestOnly) {
                        manager.getUriForDownloadedFile(rec.id)?.toString().orEmpty()
                    } else ""
                    val safeDownloaded = downloaded.coerceAtLeast(0L)
                    val safeTotal = total.coerceAtLeast(0L)
                    val pct = when {
                        safeTotal > 0L -> ((safeDownloaded * 100L) / safeTotal).toInt().coerceIn(0, 100)
                        statusInt == DownloadManager.STATUS_RUNNING -> -1
                        else -> rec.progress
                    }
                    val label = when (statusInt) {
                        DownloadManager.STATUS_SUCCESSFUL -> if (manifestOnly) "需重新下载" else if (localUri.isEmpty()) "文件不可用" else "已完成"
                        DownloadManager.STATUS_FAILED -> "失败"
                        DownloadManager.STATUS_PAUSED -> "等待网络"
                        DownloadManager.STATUS_PENDING -> "排队中"
                        else -> "下载中"
                    }
                    rec.copy(
                        status = label,
                        progress = if (label == "已完成") 100 else pct,
                        localUri = localUri,
                        downloadedBytes = safeDownloaded,
                        totalBytes = if (safeTotal > 0L) safeTotal else if (label == "已完成") safeDownloaded else 0L,
                        totalEstimated = false,
                    )
                } ?: rec
            }.getOrDefault(rec)
        }
    }

    fun cancel(id: Long) {
        if (id > 0L) runCatching { manager.remove(id) }
    }
}
