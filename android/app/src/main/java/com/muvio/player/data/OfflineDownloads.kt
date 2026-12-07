package com.muvio.player.data

import android.app.Notification
import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheKeyFactory
import androidx.media3.datasource.cache.NoOpCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.offline.DefaultDownloadIndex
import androidx.media3.exoplayer.offline.DefaultDownloaderFactory
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadManager
import androidx.media3.exoplayer.offline.DownloadNotificationHelper
import androidx.media3.exoplayer.offline.DownloadRequest
import androidx.media3.exoplayer.offline.DownloadService
import androidx.media3.exoplayer.scheduler.Scheduler
import com.muvio.player.R
import com.muvio.player.model.DownloadRecord
import org.json.JSONObject
import java.io.File
import java.util.UUID
import java.util.concurrent.Executor

@OptIn(UnstableApi::class)
class OfflineDownloads private constructor(private val context: Context) {
    private val database = StandaloneDatabaseProvider(context)
    private val cache = SimpleCache(File(context.filesDir, "offline-media"), NoOpCacheEvictor(), database)
    private val index = DefaultDownloadIndex(database)
    private val executor = Executor { it.run() }

    companion object {
        private var instance: OfflineDownloads? = null

        @Synchronized
        fun get(context: Context): OfflineDownloads =
            instance ?: OfflineDownloads(context.applicationContext).also { instance = it }

        fun isHls(url: String): Boolean =
            Uri.parse(url).path.orEmpty().endsWith(".m3u8", ignoreCase = true)
    }

    private fun cacheFactory(id: String) = CacheDataSource.Factory()
        .setCache(cache)
        .setCacheKeyFactory { spec -> id + ":" + CacheKeyFactory.DEFAULT.buildCacheKey(spec) }

    fun playbackFactory(id: String): CacheDataSource.Factory =
        cacheFactory(id).setCacheWriteDataSinkFactory(null)

    val manager = DownloadManager(context, index) { request ->
        val referer = metadata(request).optString("referer")
        val headers = mutableMapOf("User-Agent" to CatalogEngine.USER_AGENT)
        if (referer.isNotBlank()) {
            headers["Referer"] = referer
            val uri = Uri.parse(referer)
            if (uri.scheme != null && uri.authority != null) {
                headers["Origin"] = uri.scheme + "://" + uri.authority
            }
        }
        val upstream = OkHttpDataSource.Factory(CatalogEngine.httpClient).setDefaultRequestProperties(headers)
        DefaultDownloaderFactory(cacheFactory(request.id).setUpstreamDataSourceFactory(upstream), executor)
            .createDownloader(request)
    }.apply {
        maxParallelDownloads = 2
        resumeDownloads()
    }

    fun enqueue(title: String, url: String, referer: String) {
        val request = DownloadRequest.Builder(UUID.randomUUID().toString(), Uri.parse(url))
            .setMimeType(if (isHls(url)) MimeTypes.APPLICATION_M3U8 else null)
            .setData(JSONObject().put("title", title).put("referer", referer).toString().toByteArray(Charsets.UTF_8))
            .build()
        add(request)
    }

    fun pause(id: String) {
        DownloadService.sendSetStopReason(context, MuvioDownloadService::class.java, id, 1, false)
    }

    fun resume(id: String) {
        val download = index.getDownload(id) ?: return
        if (download.state == Download.STATE_FAILED) add(download.request)
        else DownloadService.sendSetStopReason(
            context, MuvioDownloadService::class.java, id, Download.STOP_REASON_NONE, true,
        )
    }

    fun remove(id: String) {
        DownloadService.sendRemoveDownload(context, MuvioDownloadService::class.java, id, false)
    }

    fun completedRequest(id: String): DownloadRequest? =
        index.getDownload(id)?.takeIf { it.state == Download.STATE_COMPLETED }?.request

    fun records(): List<DownloadRecord> {
        val live = manager.currentDownloads.associateBy { it.request.id }
        return index.getDownloads().use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    val saved = cursor.download
                    val item = live[saved.request.id] ?: saved
                    val status = when (item.state) {
                        Download.STATE_COMPLETED -> "已完成"
                        Download.STATE_STOPPED -> "已暂停"
                        Download.STATE_DOWNLOADING -> "下载中"
                        Download.STATE_FAILED -> "失败"
                        Download.STATE_REMOVING -> continue
                        else -> "排队中"
                    }
                    val downloaded = item.bytesDownloaded.coerceAtLeast(0L)
                    val knownTotal = item.contentLength.takeIf { it > 0L } ?: 0L
                    val pctRaw = item.percentDownloaded
                    val progress = when {
                        item.state == Download.STATE_COMPLETED -> 100
                        pctRaw >= 0f -> pctRaw.toInt().coerceIn(0, 100)
                        knownTotal > 0L -> ((downloaded * 100L) / knownTotal).toInt().coerceIn(0, 100)
                        else -> -1
                    }
                    val estimatedTotal = if (
                        knownTotal == 0L &&
                        item.state != Download.STATE_COMPLETED &&
                        downloaded > 0L &&
                        pctRaw >= 1f
                    ) {
                        ((downloaded.toDouble() / pctRaw.toDouble()) * 100.0).toLong().coerceAtLeast(downloaded)
                    } else {
                        0L
                    }
                    val totalBytes = when {
                        knownTotal > 0L -> knownTotal
                        item.state == Download.STATE_COMPLETED -> downloaded
                        else -> estimatedTotal
                    }
                    val totalEstimated = knownTotal == 0L && item.state != Download.STATE_COMPLETED && estimatedTotal > 0L
                    add(DownloadRecord(
                        id = 0L,
                        title = metadata(item.request).optString("title", item.request.uri.toString()),
                        url = item.request.uri.toString(),
                        fileName = "",
                        status = status,
                        progress = progress,
                        downloadKey = item.request.id,
                        downloadedBytes = downloaded,
                        totalBytes = totalBytes,
                        totalEstimated = totalEstimated,
                    ))
                }
            }.asReversed()
        }
    }

    private fun add(request: DownloadRequest) {
        DownloadService.sendAddDownload(context, MuvioDownloadService::class.java, request, true)
    }

    private fun metadata(request: DownloadRequest): JSONObject =
        runCatching { JSONObject(request.data.toString(Charsets.UTF_8)) }.getOrDefault(JSONObject())
}

@OptIn(UnstableApi::class)
class MuvioDownloadService : DownloadService(1, 1000L, "muvio_downloads", R.string.app_name, 0) {
    override fun getDownloadManager(): DownloadManager = OfflineDownloads.get(this).manager

    override fun getScheduler(): Scheduler? = null

    override fun getForegroundNotification(downloads: MutableList<Download>, notMetRequirements: Int): Notification =
        DownloadNotificationHelper(this, "muvio_downloads").buildProgressNotification(
            this, android.R.drawable.stat_sys_download, null, null, downloads, notMetRequirements,
        )
}
