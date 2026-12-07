package com.muvio.player.ui

import android.app.Application
import android.os.SystemClock
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.muvio.player.data.AppStore
import com.muvio.player.data.CatalogEngine
import com.muvio.player.data.OfflineDownloads
import com.muvio.player.data.VideoDownloader
import com.muvio.player.model.DownloadRecord
import com.muvio.player.model.FilmGroup
import com.muvio.player.model.FilmItem
import com.muvio.player.model.PlayingMedia
import com.muvio.player.model.RepoPluginEntry
import com.muvio.player.model.SearchMode
import com.muvio.player.model.SourceItem
import com.muvio.player.model.SourceProbe
import com.muvio.player.model.WatchRecord
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

data class MuvioUiState(
    val query: String = "",
    val searchMode: SearchMode = SearchMode.AUTO,
    val searching: Boolean = false,
    val searched: Boolean = false,
    val searchDone: Int = 0,
    val searchTotal: Int = 0,
    val searchErrors: Int = 0,
    val results: List<FilmGroup> = emptyList(),
    val selectedGroup: FilmGroup? = null,
    val selectedSourceIdx: Int = 0,
    val selectedFilm: FilmItem? = null,
    val selectedLineIdx: Int = 0,
    val detailLoading: Boolean = false,
    val detailError: String = "",
    val sources: List<SourceItem> = emptyList(),
    val sourceProbes: Map<String, SourceProbe> = emptyMap(),
    val probingSources: Boolean = false,
    val repoPlugins: List<RepoPluginEntry> = emptyList(),
    val repoLoading: Boolean = false,
    val history: List<WatchRecord> = emptyList(),
    val searchHistory: List<String> = emptyList(),
    val downloads: List<DownloadRecord> = emptyList(),
    val playing: PlayingMedia? = null,
    val toast: String = "",
    val toastSeq: Long = 0L,
)

class MuvioViewModel(application: Application) : AndroidViewModel(application) {
    private val store = AppStore(application)
    private val downloader = VideoDownloader(application)
    private val offline by lazy { OfflineDownloads.get(application) }
    private var legacyDownloads = store.loadDownloads()

    private val _state = MutableStateFlow(
        MuvioUiState(
            sources = store.loadSources(CatalogEngine.defaultSources()),
            history = store.loadHistory(),
            searchHistory = store.loadSearchHistory(),
            downloads = legacyDownloads,
        )
    )
    val state: StateFlow<MuvioUiState> = _state.asStateFlow()

    private var searchJob: Job? = null
    private var detailJob: Job? = null
    private var probeJob: Job? = null

    private data class SpeedSample(
        val bytes: Long,
        val timeMs: Long,
        val speedBytesPerSec: Long,
    )

    private val speedSamples = mutableMapOf<String, SpeedSample>()

    init {
        viewModelScope.launch(Dispatchers.IO) {
            val initial = runCatching { offline.records() }.getOrDefault(emptyList())
            val combined = initial + legacyDownloads
            _state.update { it.copy(downloads = combined) }
        }
    }

    fun setQuery(q: String) {
        _state.update { it.copy(query = q) }
        if (q.trim().isEmpty() && (_state.value.searched || _state.value.searching)) {
            clearSearch()
        }
    }

    fun setSearchMode(mode: SearchMode) {
        val changed = _state.value.searchMode != mode
        _state.update { it.copy(searchMode = mode) }
        if (changed && _state.value.query.trim().isNotEmpty() && (_state.value.searched || _state.value.searching)) {
            runSearch()
        }
    }

    fun clearToast() {
        _state.update { it.copy(toast = "") }
    }

    fun showToast(msg: String) {
        toast(msg)
    }

    private fun toast(msg: String) {
        _state.update { it.copy(toast = msg, toastSeq = it.toastSeq + 1L) }
    }

    fun searchFromHistory(term: String) {
        _state.update { it.copy(query = term) }
        runSearch()
    }

    fun removeSearchHistory(term: String) {
        val next = _state.value.searchHistory.filterNot { it == term }
        store.saveSearchHistory(next)
        _state.update { it.copy(searchHistory = next) }
    }

    fun clearSearchHistory() {
        store.saveSearchHistory(emptyList())
        _state.update { it.copy(searchHistory = emptyList()) }
    }

    fun clearSearch() {
        searchJob?.cancel()
        detailJob?.cancel()
        _state.update {
            it.copy(
                query = "",
                searching = false,
                searched = false,
                searchDone = 0,
                searchTotal = 0,
                searchErrors = 0,
                results = emptyList(),
                selectedGroup = null,
                selectedFilm = null,
                detailLoading = false,
                detailError = "",
            )
        }
    }

    fun runSearch() {
        val raw = CatalogEngine.cleanQuery(_state.value.query)
        if (raw.isEmpty()) {
            toast("请输入片名或番号")
            return
        }
        val mode = _state.value.searchMode
        var code = if (mode != SearchMode.TITLE) CatalogEngine.normalizeCode(raw) else ""
        if (mode == SearchMode.CODE && code.isEmpty()) {
            toast("请输入完整番号，例如 ABC-123")
            return
        }
        if (mode == SearchMode.AUTO && raw != raw.uppercase() && raw.any(Char::isWhitespace) && !code.startsWith("FC2-PPV-")) {
            code = ""
        }
        val active = _state.value.sources.filter { s ->
            s.enabled && (
                s.kind != "web" ||
                    (code.isNotEmpty() && s.scope in setOf("code", "both")) ||
                    (code.isEmpty() && s.scope in setOf("title", "both"))
                )
        }
        if (active.isEmpty()) {
            toast("请先在「片源」中启用至少一个片源")
            return
        }
        searchJob?.cancel()
        val nextSearchHistory = (listOf(raw) + _state.value.searchHistory.filterNot { it.equals(raw, ignoreCase = true) }).take(12)
        store.saveSearchHistory(nextSearchHistory)
        _state.update {
            it.copy(
                searching = true,
                searched = true,
                searchDone = 0,
                searchTotal = active.size,
                searchErrors = 0,
                results = emptyList(),
                selectedGroup = null,
                selectedFilm = null,
                searchHistory = nextSearchHistory,
            )
        }
        searchJob = viewModelScope.launch(Dispatchers.IO) {
            val sem = Semaphore(5)
            val grouped = linkedMapOf<String, MutableList<FilmItem>>()
            val lock = Any()
            active.map { source ->
                async {
                    sem.withPermit {
                        val found = runCatching { CatalogEngine.searchSource(source, raw, code) }
                        synchronized(lock) {
                            if (found.isSuccess) {
                                for (film in found.getOrDefault(emptyList())) {
                                    val key = if (code.isNotEmpty() && film.code.isNotEmpty()) {
                                        "code:${film.code}"
                                    } else {
                                        "${CatalogEngine.titleKey(film.title)}|${film.year}"
                                    }
                                    val bucket = grouped.getOrPut(key) { mutableListOf() }
                                    if (bucket.none { it.source.url == film.source.url && it.id == film.id }) {
                                        bucket.add(film)
                                    }
                                }
                                val snapshot = grouped.entries
                                    .map { (k, v) -> FilmGroup(k, v.toList()) }
                                    .sortedWith(
                                        compareBy<FilmGroup>(
                                            { g ->
                                                CatalogEngine.matchRelevance(
                                                    g.primary.title, raw,
                                                    code = code, filmCode = g.primary.code, pageUrl = g.primary.pageUrl
                                                ) ?: 4
                                            },
                                            { -it.providerCount },
                                            { CatalogEngine.titleKey(it.primary.title).length },
                                            { CatalogEngine.titleKey(it.primary.title) },
                                        )
                                    )
                                _state.update {
                                    it.copy(searchDone = it.searchDone + 1, results = snapshot)
                                }
                            } else {
                                _state.update {
                                    it.copy(searchDone = it.searchDone + 1, searchErrors = it.searchErrors + 1)
                                }
                            }
                        }
                    }
                }
            }.awaitAll()
            _state.update { it.copy(searching = false) }
        }
    }

    fun selectGroup(group: FilmGroup) {
        _state.update {
            it.copy(
                selectedGroup = group,
                selectedSourceIdx = 0,
                selectedLineIdx = 0,
                selectedFilm = group.primary,
                detailError = "",
            )
        }
        loadFilmDetail(group.primary)
    }

    fun closeDetail() {
        detailJob?.cancel()
        _state.update { it.copy(selectedGroup = null, selectedFilm = null, detailLoading = false, detailError = "") }
    }

    fun selectSourceInDetail(index: Int) {
        val group = _state.value.selectedGroup ?: return
        val film = group.items.getOrNull(index) ?: return
        _state.update { it.copy(selectedSourceIdx = index, selectedLineIdx = 0, selectedFilm = film, detailError = "") }
        loadFilmDetail(film)
    }

    fun selectLineInDetail(index: Int) {
        _state.update { it.copy(selectedLineIdx = index) }
    }

    private fun loadFilmDetail(film: FilmItem) {
        detailJob?.cancel()
        if (film.lines.isNotEmpty()) {
            _state.update { it.copy(detailLoading = false, selectedFilm = film, detailError = "") }
            return
        }
        _state.update { it.copy(detailLoading = true, detailError = "") }
        detailJob = viewModelScope.launch(Dispatchers.IO) {
            val res = runCatching { CatalogEngine.resolveDetails(film) }
            if (res.isSuccess) {
                _state.update { it.copy(detailLoading = false, selectedFilm = res.getOrNull(), selectedLineIdx = 0) }
            } else {
                _state.update {
                    it.copy(
                        detailLoading = false,
                        detailError = res.exceptionOrNull()?.message ?: "解析播放线路失败",
                    )
                }
            }
        }
    }

    fun playEpisode(film: FilmItem, lineIdx: Int, epIdx: Int) {
        val line = film.lines.getOrNull(lineIdx) ?: return
        val ep = line.episodes.getOrNull(epIdx) ?: return
        val title = if (line.episodes.size <= 1) film.title else "${film.title} · ${ep.name}"
        val referer = film.streamReferers[ep.url] ?: film.pageUrl
        val key = "${film.source.url}|${film.id}|${ep.name}"
        val savedPos = _state.value.history.firstOrNull { it.key == key }?.positionMs ?: 0L
        _state.update {
            it.copy(
                playing = PlayingMedia(
                    title = title,
                    url = ep.url,
                    referer = referer,
                    poster = film.poster,
                    startPositionMs = savedPos,
                    historyKey = key,
                    filmTitle = film.title,
                    episodes = line.episodes,
                    currentEpisodeIdx = epIdx,
                    streamReferers = film.streamReferers,
                    pageUrl = film.pageUrl,
                    sourceUrl = film.source.url,
                    filmId = film.id,
                )
            )
        }
    }

    fun switchPlayingEpisode(epIdx: Int, prevPosMs: Long, prevDurMs: Long) {
        val current = _state.value.playing ?: return
        val ep = current.episodes.getOrNull(epIdx) ?: return
        persistHistoryRecord(current, prevPosMs, prevDurMs)
        val title = if (current.episodes.size <= 1) {
            current.filmTitle.ifBlank { current.title }
        } else {
            "${current.filmTitle.ifBlank { current.title }} · ${ep.name}"
        }
        val referer = current.streamReferers[ep.url] ?: current.pageUrl.ifBlank { current.referer }
        val key = if (current.sourceUrl.isNotBlank() && current.filmId.isNotBlank()) {
            "${current.sourceUrl}|${current.filmId}|${ep.name}"
        } else {
            ep.url
        }
        val savedPos = _state.value.history.firstOrNull { it.key == key }?.positionMs ?: 0L
        _state.update {
            it.copy(
                playing = current.copy(
                    title = title,
                    url = ep.url,
                    referer = referer,
                    startPositionMs = savedPos,
                    historyKey = key,
                    downloadKey = "",
                    currentEpisodeIdx = epIdx,
                )
            )
        }
    }

    fun savePlaybackProgress(positionMs: Long, durationMs: Long) {
        val current = _state.value.playing ?: return
        persistHistoryRecord(current, positionMs, durationMs)
    }

    private fun persistHistoryRecord(current: PlayingMedia, positionMs: Long, durationMs: Long) {
        if (positionMs <= 2000L) return
        val finished = durationMs > 0L && positionMs >= durationMs - 3000L
        val rec = WatchRecord(
            key = current.historyKey.ifBlank { current.url },
            title = current.title,
            url = current.url,
            referer = current.referer,
            poster = current.poster,
            positionMs = if (finished) 0L else positionMs,
            durationMs = durationMs,
        )
        val updated = (listOf(rec) + _state.value.history.filterNot { it.key == rec.key }).take(24)
        store.saveHistory(updated)
        _state.update { it.copy(history = updated) }
    }

    fun playDirectUrl(url: String, title: String = "直链播放", referer: String = "", startMs: Long = 0L) {
        val clean = CatalogEngine.httpUrl(url)
        if (clean.isEmpty()) {
            toast("请输入有效的 HTTP / HTTPS 视频链接")
            return
        }
        _state.update {
            it.copy(
                playing = PlayingMedia(
                    title = title.ifBlank { "直链播放" },
                    url = clean,
                    referer = referer,
                    startPositionMs = startMs,
                    historyKey = clean,
                )
            )
        }
    }

    fun playLocalUri(uri: String, title: String) {
        _state.update {
            it.copy(playing = PlayingMedia(title = title, url = uri, historyKey = uri))
        }
    }

    fun closePlayer(positionMs: Long, durationMs: Long) {
        val current = _state.value.playing
        if (current != null) {
            persistHistoryRecord(current, positionMs, durationMs)
        }
        _state.update { it.copy(playing = null) }
    }

    fun playHistory(rec: WatchRecord) {
        if (rec.key.startsWith("download:")) {
            val id = rec.key.removePrefix("download:")
            val match = runCatching { offline.records().firstOrNull { it.downloadKey == id && it.canPlay } }.getOrNull()
            if (match == null) toast("离线视频已移除或不可用") else playDownload(match)
            return
        }
        _state.update {
            it.copy(
                playing = PlayingMedia(
                    title = rec.title,
                    url = rec.url,
                    referer = rec.referer,
                    poster = rec.poster,
                    startPositionMs = rec.positionMs,
                    historyKey = rec.key,
                )
            )
        }
    }

    fun removeHistory(key: String) {
        val updated = _state.value.history.filterNot { it.key == key }
        store.saveHistory(updated)
        _state.update { it.copy(history = updated) }
    }

    fun clearHistory() {
        store.saveHistory(emptyList())
        _state.update { it.copy(history = emptyList()) }
    }

    fun toggleSource(url: String) {
        val next = _state.value.sources.map { if (it.url == url) it.copy(enabled = !it.enabled) else it }
        store.saveSources(next)
        _state.update { it.copy(sources = next) }
    }

    fun setSourcesEnabled(urls: Set<String>, enabled: Boolean) {
        if (urls.isEmpty()) return
        val next = _state.value.sources.map { if (it.url in urls) it.copy(enabled = enabled) else it }
        store.saveSources(next)
        _state.update { it.copy(sources = next) }
        toast(if (enabled) "已全部启用 ${urls.size} 个片源" else "已全部停用 ${urls.size} 个片源")
    }

    fun probeSources(targets: List<SourceItem>) {
        if (targets.isEmpty()) return
        probeJob?.cancel()
        _state.update { it.copy(probingSources = true) }
        probeJob = viewModelScope.launch(Dispatchers.IO) {
            val sem = Semaphore(6)
            var okCount = 0
            var failCount = 0
            val lock = Any()
            targets.map { src ->
                async {
                    sem.withPermit {
                        val res = CatalogEngine.probeSource(src)
                        synchronized(lock) {
                            if (res.ok) okCount++ else failCount++
                        }
                        _state.update { state ->
                            state.copy(sourceProbes = state.sourceProbes + (src.url to res))
                        }
                    }
                }
            }.awaitAll()
            _state.update { it.copy(probingSources = false) }
            toast("检测完成：${okCount} 个可用，${failCount} 个异常")
        }
    }

    fun disableFailedSources() {
        val failedUrls = _state.value.sourceProbes
            .filterValues { !it.ok }
            .keys
        if (failedUrls.isEmpty()) {
            toast("当前没有检测到失效片源")
            return
        }
        val affected = _state.value.sources.count { it.enabled && it.url in failedUrls }
        if (affected == 0) {
            toast("异常片源已处于停用状态")
            return
        }
        val next = _state.value.sources.map {
            if (it.url in failedUrls) it.copy(enabled = false) else it
        }
        store.saveSources(next)
        _state.update { it.copy(sources = next) }
        toast("已停用 $affected 个异常片源")
    }

    fun removeSource(url: String) {
        val next = _state.value.sources.filterNot { it.url == url }
        store.saveSources(next)
        _state.update { it.copy(sources = next) }
    }

    fun addSourceInput(rawInput: String) {
        val text = rawInput.trim()
        if (text.isEmpty()) return
        val existing = _state.value.sources.map { it.url }.toMutableSet()
        val added = mutableListOf<SourceItem>()
        if (text.startsWith("{") || text.startsWith("[")) {
            runCatching { CatalogEngine.parseSourceList(text) }.onSuccess { entries ->
                added.addAll(entries.filter { existing.add(it.url) })
            }
        } else {
            val u = CatalogEngine.httpUrl(text)
            if (u.isNotEmpty() && existing.add(u)) {
                val host = runCatching { java.net.URI(u).host }.getOrNull().orEmpty().ifEmpty { "自定义片源" }
                added.add(SourceItem(host, u, "maccms", "自定义"))
            }
        }
        if (added.isEmpty()) {
            toast("未识别到新的有效片源地址或 JSON")
            return
        }
        val next = _state.value.sources + added
        store.saveSources(next)
        _state.update { it.copy(sources = next) }
        toast("已添加 ${added.size} 个片源")
    }

    fun syncOfficialRepo() {
        if (_state.value.repoLoading) return
        _state.update { it.copy(repoLoading = true) }
        viewModelScope.launch(Dispatchers.IO) {
            val res = runCatching { CatalogEngine.fetchOfficialRepo() }
            if (res.isSuccess) {
                val installedIds = _state.value.sources.mapNotNull { it.pluginId.takeIf(String::isNotBlank) }.toSet()
                val rows = res.getOrDefault(emptyList()).map { it.copy(installed = it.id in installedIds) }
                _state.update { it.copy(repoLoading = false, repoPlugins = rows) }
                toast("已同步官方仓库（共 ${rows.size} 个插件）")
            } else {
                _state.update { it.copy(repoLoading = false) }
                toast("同步仓库失败：${res.exceptionOrNull()?.message ?: "请检查网络或代理"}")
            }
        }
    }

    fun installPlugin(entry: RepoPluginEntry) {
        viewModelScope.launch(Dispatchers.IO) {
            val res = runCatching { CatalogEngine.installRepoPlugin(entry) }
            if (res.isSuccess) {
                val item = res.getOrThrow()
                val next = _state.value.sources.filterNot { it.url == item.url || it.pluginId == item.pluginId } + item
                store.saveSources(next)
                val updatedRepo = _state.value.repoPlugins.map { if (it.id == entry.id) it.copy(installed = true) else it }
                _state.update { it.copy(sources = next, repoPlugins = updatedRepo) }
                toast("已安装 ${entry.name} 并加入片源")
            } else {
                toast("安装失败：${res.exceptionOrNull()?.message ?: "未知错误"}")
            }
        }
    }

    fun enqueueDownload(title: String, url: String, referer: String = "") {
        val clean = CatalogEngine.httpUrl(url)
        if (clean.isEmpty()) {
            toast("无法下载该地址")
            return
        }
        if (runCatching { offline.records().any { it.url == clean } }.getOrDefault(false)) {
            toast("下载列表已包含这个视频")
            return
        }
        if (startOfflineDownload(title, clean, referer)) {
            refreshDownloads()
        }
    }

    fun enqueueDownloadsBatch(items: List<Triple<String, String, String>>) {
        if (items.isEmpty()) return
        val existing = runCatching { offline.records().map { it.url }.toMutableSet() }.getOrDefault(mutableSetOf())
        var added = 0
        var skipped = 0
        var failed = 0
        for ((title, rawUrl, referer) in items) {
            val clean = CatalogEngine.httpUrl(rawUrl)
            if (clean.isEmpty()) {
                failed++
                continue
            }
            if (!existing.add(clean)) {
                skipped++
                continue
            }
            val ok = runCatching { offline.enqueue(title, clean, referer) }.isSuccess
            if (ok) added++ else failed++
        }
        if (added > 0) refreshDownloads()
        val msg = when {
            added > 0 && skipped > 0 -> "已加入 $added 集到下载队列（跳过 $skipped 集重复）"
            added > 0 -> "已加入 $added 集到下载队列"
            skipped > 0 && failed == 0 -> "所选剧集已在下载列表中"
            else -> "无法启动下载，请检查线路地址"
        }
        toast(msg)
    }

    private fun startOfflineDownload(title: String, url: String, referer: String = ""): Boolean =
        runCatching { offline.enqueue(title, url, referer) }
            .onSuccess { toast("已加入下载队列") }
            .onFailure { toast("下载启动失败：" + it.message) }.isSuccess

    fun refreshDownloads() {
        val refreshed = downloader.refresh(legacyDownloads)
        if (refreshed != legacyDownloads) {
            legacyDownloads = refreshed
            store.saveDownloads(refreshed)
        }
        val records = runCatching { offline.records() }.getOrElse { return }
        val nowMs = SystemClock.elapsedRealtime()
        val combined = records + refreshed
        val activeKeys = HashSet<String>(combined.size)
        val withSpeed = combined.map { rec ->
            val key = rec.recordKey
            activeKeys.add(key)
            if (rec.status != "下载中") {
                speedSamples.remove(key)
                rec.copy(speedBytesPerSec = 0L)
            } else {
                val prev = speedSamples[key]
                val speed = when {
                    prev == null -> {
                        speedSamples[key] = SpeedSample(rec.downloadedBytes, nowMs, 0L)
                        0L
                    }
                    rec.downloadedBytes < prev.bytes -> {
                        speedSamples[key] = SpeedSample(rec.downloadedBytes, nowMs, 0L)
                        0L
                    }
                    else -> {
                        val dt = nowMs - prev.timeMs
                        val delta = rec.downloadedBytes - prev.bytes
                        when {
                            dt < 300L -> prev.speedBytesPerSec
                            delta > 0L -> {
                                val instant = (delta * 1000L) / dt
                                val smoothed = if (prev.speedBytesPerSec > 0L) {
                                    (prev.speedBytesPerSec * 3L + instant * 7L) / 10L
                                } else {
                                    instant
                                }
                                speedSamples[key] = SpeedSample(rec.downloadedBytes, nowMs, smoothed)
                                smoothed
                            }
                            dt >= 3000L -> {
                                speedSamples[key] = SpeedSample(rec.downloadedBytes, nowMs, 0L)
                                0L
                            }
                            else -> prev.speedBytesPerSec
                        }
                    }
                }
                rec.copy(speedBytesPerSec = speed)
            }
        }
        speedSamples.keys.retainAll(activeKeys)
        _state.update { it.copy(downloads = withSpeed) }
    }

    fun clearFinishedDownloads() {
        val removable = _state.value.downloads.filter {
            it.status !in setOf("下载中", "排队中", "已暂停", "等待网络")
        }
        if (removable.isEmpty()) return
        removable.forEach { rec ->
            if (rec.downloadKey.isNotBlank()) {
                runCatching { offline.remove(rec.downloadKey) }
            } else {
                downloader.cancel(rec.id)
            }
        }
        val removedKeys = removable.map { it.recordKey }.toSet()
        legacyDownloads = legacyDownloads.filterNot { it.recordKey in removedKeys }
        store.saveDownloads(legacyDownloads)
        removedKeys.forEach { speedSamples.remove(it) }
        _state.update { state ->
            state.copy(downloads = state.downloads.filterNot { it.recordKey in removedKeys })
        }
        toast("已清理 ${removable.size} 条记录")
    }

    fun pauseDownload(rec: DownloadRecord) {
        runCatching { offline.pause(rec.downloadKey) }
            .onFailure { toast("无法暂停下载：" + it.message) }
    }

    fun resumeDownload(rec: DownloadRecord) {
        if (rec.downloadKey.isNotBlank()) {
            runCatching { offline.resume(rec.downloadKey) }
                .onFailure { toast("无法继续下载：" + it.message) }
        } else if (startOfflineDownload(rec.title, rec.url)) {
            // Old system downloads cannot transfer their partial data to Media3.
            removeDownload(rec)
        }
    }

    fun playDownload(rec: DownloadRecord) {
        if (!rec.canPlay) return
        if (rec.downloadKey.isBlank()) {
            playLocalUri(rec.localUri, rec.title)
            return
        }
        val historyKey = "download:" + rec.downloadKey
        val position = _state.value.history.firstOrNull { it.key == historyKey }?.positionMs ?: 0L
        _state.update { it.copy(playing = PlayingMedia(
            title = rec.title, url = rec.url, startPositionMs = position,
            historyKey = historyKey, downloadKey = rec.downloadKey,
        )) }
    }

    fun removeDownload(rec: DownloadRecord) {
        speedSamples.remove(rec.recordKey)
        if (rec.downloadKey.isNotBlank()) {
            runCatching { offline.remove(rec.downloadKey) }
                .onFailure { toast("无法移除下载：" + it.message) }
            return
        }
        downloader.cancel(rec.id)
        legacyDownloads = legacyDownloads.filterNot { it.recordKey == rec.recordKey }
        store.saveDownloads(legacyDownloads)
        _state.update { state -> state.copy(downloads = state.downloads.filterNot { it.recordKey == rec.recordKey }) }
    }
}
