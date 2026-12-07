package com.muvio.player.ui

import android.app.Application
import android.os.SystemClock
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.muvio.player.data.AppStore
import com.muvio.player.data.CatalogEngine
import com.muvio.player.data.DlnaCaster
import com.muvio.player.data.DlnaDevice
import com.muvio.player.data.OfflineDownloads
import com.muvio.player.data.VideoDownloader
import com.muvio.player.model.DownloadRecord
import com.muvio.player.model.FailoverOption
import com.muvio.player.model.FavoriteRecord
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
import org.json.JSONArray
import org.json.JSONObject

data class MuvioUiState(
    val query: String = "",
    val searchMode: SearchMode = SearchMode.AUTO,
    val adultMode: Boolean = false,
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
    val favorites: List<FavoriteRecord> = emptyList(),
    val searchHistory: List<String> = emptyList(),
    val downloads: List<DownloadRecord> = emptyList(),
    val playing: PlayingMedia? = null,
    val autoFailoverBusy: Boolean = false,
    val dlnaDevices: List<DlnaDevice> = emptyList(),
    val dlnaScanning: Boolean = false,
    val dlnaFeedback: String = "",
    val castTarget: Pair<String, String>? = null,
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
            adultMode = store.loadAdultMode(),
            sources = store.loadSources(CatalogEngine.defaultSources()),
            history = store.loadHistory(),
            favorites = store.loadFavorites(),
            searchHistory = store.loadSearchHistory(),
            downloads = legacyDownloads,
        )
    )
    val state: StateFlow<MuvioUiState> = _state.asStateFlow()

    private var searchJob: Job? = null
    private var detailJob: Job? = null
    private var probeJob: Job? = null
    private var failoverJob: Job? = null
    private var dlnaJob: Job? = null
    private val episodeResumeCache = mutableMapOf<String, Long>()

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

    fun setAdultMode(enabled: Boolean) {
        if (_state.value.adultMode == enabled) return
        store.saveAdultMode(enabled)
        _state.update {
            it.copy(
                adultMode = enabled,
                searchMode = if (!enabled && it.searchMode == SearchMode.CODE) SearchMode.AUTO else it.searchMode,
            )
        }
        toast(
            if (enabled) "已切换至「完整模式」：已解锁全部片源与番号检索"
            else "已切换至「普通模式」：仅检索常规影视与动漫片源"
        )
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
        val adult = _state.value.adultMode
        if (raw.isEmpty()) {
            toast(if (adult) "请输入片名或番号" else "请输入电影、剧集或动漫名称")
            return
        }
        val rawMode = _state.value.searchMode
        val mode = if (!adult && rawMode == SearchMode.CODE) SearchMode.AUTO else rawMode
        var code = if (adult && mode != SearchMode.TITLE) CatalogEngine.normalizeCode(raw) else ""
        if (mode == SearchMode.CODE && code.isEmpty()) {
            toast("请输入完整番号，例如 ABC-123")
            return
        }
        if (mode == SearchMode.AUTO && raw != raw.uppercase() && raw.any(Char::isWhitespace) && !code.startsWith("FC2-PPV-")) {
            code = ""
        }
        val active = _state.value.sources.filter { s ->
            s.enabled &&
                (adult || !CatalogEngine.isAdultSource(s)) &&
                (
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

    fun favoriteKey(film: FilmItem): String =
        if (film.code.isNotBlank()) "fav:code:${film.code}" else "fav:${film.source.url}|${film.id.ifBlank { CatalogEngine.titleKey(film.title) }}"

    fun isFavorite(film: FilmItem): Boolean {
        val key = favoriteKey(film)
        return _state.value.favorites.any { it.key == key }
    }

    fun toggleFavorite(film: FilmItem, fallbackPoster: String = "") {
        val key = favoriteKey(film)
        val current = _state.value.favorites
        val updated = if (current.any { it.key == key }) {
            toast("已取消收藏 · ${film.title}")
            current.filterNot { it.key == key }
        } else {
            val rec = FavoriteRecord(
                key = key,
                title = film.title,
                filmId = film.id,
                year = film.year,
                category = film.category,
                note = film.note,
                description = film.description,
                poster = film.poster.ifBlank { fallbackPoster },
                code = film.code,
                pageUrl = film.pageUrl,
                source = film.source,
            )
            toast("已加入收藏 · ${film.title}")
            (listOf(rec) + current.filterNot { it.key == key }).take(48)
        }
        store.saveFavorites(updated)
        _state.update { it.copy(favorites = updated) }
    }

    fun openFavorite(fav: FavoriteRecord) {
        val film = FilmItem(
            source = fav.source,
            id = fav.filmId,
            title = fav.title,
            year = fav.year,
            category = fav.category,
            note = fav.note,
            description = fav.description,
            poster = fav.poster,
            code = fav.code,
            pageUrl = fav.pageUrl,
        )
        val groupKey = if (fav.code.isNotBlank()) "code:${fav.code}" else "${CatalogEngine.titleKey(fav.title)}|${fav.year}"
        selectGroup(FilmGroup(groupKey, listOf(film)))
    }

    fun removeFavorite(key: String) {
        val updated = _state.value.favorites.filterNot { it.key == key }
        store.saveFavorites(updated)
        _state.update { it.copy(favorites = updated) }
    }

    fun clearFavorites() {
        store.saveFavorites(emptyList())
        _state.update { it.copy(favorites = emptyList()) }
    }

    fun openCastSheet(title: String, url: String) {
        val clean = CatalogEngine.httpUrl(url)
        if (clean.isEmpty()) {
            toast("当前视频不支持在线投屏或直链复制")
            return
        }
        _state.update { it.copy(castTarget = title to clean) }
        scanDlnaDevices()
    }

    fun closeCastSheet() {
        dlnaJob?.cancel()
        _state.update { it.copy(castTarget = null, dlnaScanning = false) }
    }

    fun scanDlnaDevices() {
        dlnaJob?.cancel()
        _state.update { it.copy(dlnaScanning = true, dlnaFeedback = "正在扫描同一 Wi-Fi 下的电视/盒子…") }
        dlnaJob = viewModelScope.launch(Dispatchers.IO) {
            val found = runCatching { DlnaCaster.discover(1800L) }.getOrDefault(emptyList())
            val msg = if (found.isEmpty()) {
                "暂未发现 DLNA 设备，请确认与电视处于同一局域网并开启投屏"
            } else {
                "发现 ${found.size} 台可投屏设备"
            }
            _state.update { it.copy(dlnaScanning = false, dlnaDevices = found, dlnaFeedback = msg) }
        }
    }

    fun castToDlna(device: DlnaDevice) {
        val target = _state.value.castTarget ?: return
        dlnaJob?.cancel()
        _state.update { it.copy(dlnaScanning = true, dlnaFeedback = "正在投屏至 ${device.name}…") }
        dlnaJob = viewModelScope.launch(Dispatchers.IO) {
            val res = runCatching { DlnaCaster.cast(device, target.second, target.first) }
            if (res.isSuccess) {
                _state.update { it.copy(dlnaScanning = false, dlnaFeedback = "已投屏至 ${device.name}") }
                toast("已发送投屏至 ${device.name}")
            } else {
                val err = res.exceptionOrNull()?.message ?: "投屏失败"
                _state.update { it.copy(dlnaScanning = false, dlnaFeedback = "投屏失败：$err") }
                toast("投屏失败：$err")
            }
        }
    }

    private fun normalizeEpisodeTag(name: String): String =
        name.trim().lowercase().replace(Regex("""[\s\-_第集话话回期]"""), "")

    private fun matchEpisodeIndex(episodes: List<com.muvio.player.model.EpisodeItem>, targetName: String, fallbackIdx: Int): Int {
        if (episodes.isEmpty()) return -1
        val want = normalizeEpisodeTag(targetName)
        if (want.isNotEmpty()) {
            val exact = episodes.indexOfFirst { normalizeEpisodeTag(it.name) == want }
            if (exact >= 0) return exact
        }
        return if (fallbackIdx in episodes.indices) fallbackIdx else 0
    }

    fun playEpisode(film: FilmItem, lineIdx: Int, epIdx: Int) {
        val line = film.lines.getOrNull(lineIdx) ?: return
        val ep = line.episodes.getOrNull(epIdx) ?: return
        failoverJob?.cancel()
        val title = if (line.episodes.size <= 1) film.title else "${film.title} · ${ep.name}"
        val referer = film.streamReferers[ep.url] ?: film.pageUrl
        val key = "${film.source.url}|${film.id}|${ep.name}"
        val crossKey = "${CatalogEngine.titleKey(film.title)}|${normalizeEpisodeTag(ep.name)}"
        val exactPos = _state.value.history.firstOrNull { it.key == key }?.positionMs ?: 0L
        val inheritedPos = if (exactPos > 0L) {
            0L
        } else {
            episodeResumeCache[crossKey]
                ?: _state.value.history.firstOrNull { rec ->
                    rec.positionMs > 2000L && (
                        rec.title == title ||
                            CatalogEngine.titleKey(rec.title) == CatalogEngine.titleKey(title)
                        )
                }?.positionMs
                ?: 0L
        }
        val savedPos = if (exactPos > 0L) exactPos else inheritedPos
        if (inheritedPos > 2000L) {
            val sec = inheritedPos / 1000L
            toast("已自动继承上次观看进度 %02d:%02d".format(sec / 60, sec % 60))
        }

        val failoverLines = buildList {
            film.lines.forEachIndexed { otherLineIdx, otherLine ->
                if (otherLineIdx == lineIdx) return@forEachIndexed
                val matchedIdx = matchEpisodeIndex(otherLine.episodes, ep.name, epIdx)
                val otherEp = otherLine.episodes.getOrNull(matchedIdx) ?: return@forEachIndexed
                if (otherEp.url == ep.url) return@forEachIndexed
                add(
                    FailoverOption(
                        label = "${film.source.name} · ${otherLine.name}",
                        url = otherEp.url,
                        referer = film.streamReferers[otherEp.url] ?: film.pageUrl,
                        episodes = otherLine.episodes,
                        episodeIdx = matchedIdx,
                        streamReferers = film.streamReferers,
                        pageUrl = film.pageUrl,
                        sourceUrl = film.source.url,
                        filmId = film.id,
                    )
                )
            }
        }
        val groupItems = _state.value.selectedGroup?.items.orEmpty()
        val backups = groupItems.filter { it.source.url != film.source.url || it.id != film.id }.take(5)

        _state.update {
            it.copy(
                autoFailoverBusy = false,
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
                    targetEpisodeName = ep.name,
                    failoverQueue = failoverLines,
                    backupSources = backups,
                )
            )
        }
    }

    fun tryAutoFailover(failedPositionMs: Long, onExhausted: () -> Unit) {
        val current = _state.value.playing ?: run {
            onExhausted()
            return
        }
        if (current.downloadKey.isNotBlank()) {
            onExhausted()
            return
        }
        val resumePos = failedPositionMs.coerceAtLeast(current.startPositionMs)
        val nextImmediate = current.failoverQueue.firstOrNull()
        if (nextImmediate != null) {
            val epName = nextImmediate.episodes.getOrNull(nextImmediate.episodeIdx)?.name ?: current.targetEpisodeName
            val nextTitle = if (nextImmediate.episodes.size <= 1) {
                current.filmTitle.ifBlank { current.title }
            } else {
                "${current.filmTitle.ifBlank { current.title }} · $epName"
            }
            _state.update {
                it.copy(
                    autoFailoverBusy = false,
                    playing = current.copy(
                        title = nextTitle,
                        url = nextImmediate.url,
                        referer = nextImmediate.referer,
                        startPositionMs = resumePos,
                        episodes = nextImmediate.episodes,
                        currentEpisodeIdx = nextImmediate.episodeIdx,
                        streamReferers = nextImmediate.streamReferers,
                        pageUrl = nextImmediate.pageUrl,
                        sourceUrl = nextImmediate.sourceUrl,
                        filmId = nextImmediate.filmId,
                        failoverQueue = current.failoverQueue.drop(1),
                    )
                )
            }
            toast("原线路异常，已自动切换至 ${nextImmediate.label}")
            return
        }
        if (current.backupSources.isEmpty()) {
            onExhausted()
            return
        }
        failoverJob?.cancel()
        _state.update { it.copy(autoFailoverBusy = true) }
        failoverJob = viewModelScope.launch(Dispatchers.IO) {
            val remaining = current.backupSources.toMutableList()
            while (remaining.isNotEmpty()) {
                val candidate = remaining.removeAt(0)
                val resolved = runCatching { CatalogEngine.resolveDetails(candidate) }.getOrNull() ?: continue
                val opts = buildList {
                    resolved.lines.forEach { line ->
                        val mIdx = matchEpisodeIndex(line.episodes, current.targetEpisodeName, current.currentEpisodeIdx)
                        val mEp = line.episodes.getOrNull(mIdx) ?: return@forEach
                        if (mEp.url == current.url) return@forEach
                        add(
                            FailoverOption(
                                label = "${resolved.source.name} · ${line.name}",
                                url = mEp.url,
                                referer = resolved.streamReferers[mEp.url] ?: resolved.pageUrl,
                                episodes = line.episodes,
                                episodeIdx = mIdx,
                                streamReferers = resolved.streamReferers,
                                pageUrl = resolved.pageUrl,
                                sourceUrl = resolved.source.url,
                                filmId = resolved.id,
                            )
                        )
                    }
                }
                val first = opts.firstOrNull()
                if (first != null) {
                    val epName = first.episodes.getOrNull(first.episodeIdx)?.name ?: current.targetEpisodeName
                    val nextTitle = if (first.episodes.size <= 1) {
                        current.filmTitle.ifBlank { resolved.title }
                    } else {
                        "${current.filmTitle.ifBlank { resolved.title }} · $epName"
                    }
                    _state.update {
                        it.copy(
                            autoFailoverBusy = false,
                            playing = current.copy(
                                title = nextTitle,
                                url = first.url,
                                referer = first.referer,
                                startPositionMs = resumePos,
                                episodes = first.episodes,
                                currentEpisodeIdx = first.episodeIdx,
                                streamReferers = first.streamReferers,
                                pageUrl = first.pageUrl,
                                sourceUrl = first.sourceUrl,
                                filmId = first.filmId,
                                failoverQueue = opts.drop(1),
                                backupSources = remaining.toList(),
                            )
                        )
                    }
                    toast("原片源异常，已自动切换至 ${first.label}")
                    return@launch
                }
            }
            _state.update { state ->
                state.copy(
                    autoFailoverBusy = false,
                    playing = state.playing?.copy(backupSources = emptyList()),
                )
            }
            onExhausted()
        }
    }

    fun onPreloadedEpisodeTransition(newEpIdx: Int, prevDurationMs: Long) {
        val current = _state.value.playing ?: return
        val ep = current.episodes.getOrNull(newEpIdx) ?: return
        if (prevDurationMs > 2000L) {
            persistHistoryRecord(current, prevDurationMs, prevDurationMs)
        }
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
        _state.update {
            it.copy(
                playing = current.copy(
                    title = title,
                    url = ep.url,
                    referer = referer,
                    startPositionMs = 0L,
                    historyKey = key,
                    currentEpisodeIdx = newEpIdx,
                    targetEpisodeName = ep.name,
                )
            )
        }
        toast("已无缝切换至 ${ep.name}")
    }

    fun switchPlayingEpisode(epIdx: Int, prevPosMs: Long, prevDurMs: Long) {
        failoverJob?.cancel()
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
                autoFailoverBusy = false,
                playing = current.copy(
                    title = title,
                    url = ep.url,
                    referer = referer,
                    startPositionMs = savedPos,
                    historyKey = key,
                    downloadKey = "",
                    currentEpisodeIdx = epIdx,
                    targetEpisodeName = ep.name,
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
        val filmName = current.filmTitle.ifBlank { current.title }
        val epName = current.targetEpisodeName.ifBlank {
            current.episodes.getOrNull(current.currentEpisodeIdx)?.name.orEmpty()
        }
        if (filmName.isNotBlank()) {
            val crossKey = "${CatalogEngine.titleKey(filmName)}|${normalizeEpisodeTag(epName)}"
            if (finished) episodeResumeCache.remove(crossKey) else episodeResumeCache[crossKey] = positionMs
        }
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

    fun exportBackupJson(): String {
        val cur = _state.value
        val root = JSONObject().apply {
            put("schema", "muvio_backup_v1")
            put("adultMode", cur.adultMode)
            put(
                "sources",
                JSONArray().apply {
                    cur.sources.forEach { s ->
                        put(
                            JSONObject().apply {
                                put("name", s.name)
                                put("url", s.url)
                                put("kind", s.kind)
                                put("category", s.category)
                                put("scope", s.scope)
                                put("enabled", s.enabled)
                                put("detailUrl", s.detailUrl)
                                put("pluginId", s.pluginId)
                            }
                        )
                    }
                }
            )
            put(
                "disabled",
                JSONArray().apply {
                    cur.sources.filterNot { it.enabled }.forEach { put(it.url) }
                }
            )
            put(
                "favorites",
                JSONArray().apply {
                    cur.favorites.forEach { f ->
                        put(
                            JSONObject().apply {
                                put("key", f.key)
                                put("title", f.title)
                                put("filmId", f.filmId)
                                put("year", f.year)
                                put("category", f.category)
                                put("note", f.note)
                                put("description", f.description)
                                put("poster", f.poster)
                                put("code", f.code)
                                put("pageUrl", f.pageUrl)
                                put(
                                    "source",
                                    JSONObject().apply {
                                        put("name", f.source.name)
                                        put("url", f.source.url)
                                        put("kind", f.source.kind)
                                        put("category", f.source.category)
                                        put("scope", f.source.scope)
                                        put("enabled", f.source.enabled)
                                        put("detailUrl", f.source.detailUrl)
                                        put("pluginId", f.source.pluginId)
                                    }
                                )
                            }
                        )
                    }
                }
            )
            put(
                "recent",
                JSONArray().apply {
                    cur.history.forEach { h ->
                        put(
                            JSONObject().apply {
                                put("key", h.key)
                                put("title", h.title)
                                put("address", h.url)
                                put("url", h.url)
                                put("referer", h.referer)
                                put("poster", h.poster)
                                put("positionMs", h.positionMs)
                                put("durationMs", h.durationMs)
                                put("position", h.positionMs / 1000.0)
                                put("duration", h.durationMs / 1000.0)
                            }
                        )
                    }
                }
            )
        }
        return root.toString(2)
    }

    fun importBackupJson(raw: String) {
        val parsed = runCatching { JSONObject(raw) }.getOrElse {
            toast("备份文件格式无效，无法解析 JSON")
            return
        }
        val existingSourceUrls = _state.value.sources.mapTo(mutableSetOf()) { CatalogEngine.httpUrl(it.url) }
        val disabledSet = mutableSetOf<String>()
        parsed.optJSONArray("disabled")?.let { arr ->
            for (i in 0 until arr.length()) {
                val u = CatalogEngine.httpUrl(arr.optString(i))
                if (u.isNotEmpty()) disabledSet.add(u)
            }
        }
        val addedSources = mutableListOf<SourceItem>()
        parsed.optJSONArray("sources")?.let { arr ->
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val cleanUrl = CatalogEngine.httpUrl(o.optString("url"))
                val name = o.optString("name").trim()
                if (cleanUrl.isEmpty() || name.isEmpty()) continue
                val enabled = o.optBoolean("enabled", true) && cleanUrl !in disabledSet
                if (!enabled) disabledSet.add(cleanUrl)
                if (existingSourceUrls.add(cleanUrl)) {
                    addedSources.add(
                        SourceItem(
                            name = name,
                            url = cleanUrl,
                            kind = o.optString("kind", "maccms"),
                            category = o.optString("category"),
                            scope = o.optString("scope", "both"),
                            enabled = enabled,
                            detailUrl = o.optString("detailUrl", o.optString("detail_url")),
                            pluginId = o.optString("pluginId"),
                        )
                    )
                }
            }
        }
        val mergedSources = (_state.value.sources + addedSources).map { s ->
            if (CatalogEngine.httpUrl(s.url) in disabledSet) s.copy(enabled = false) else s
        }
        store.saveSources(mergedSources)

        val existingFavKeys = _state.value.favorites.mapTo(mutableSetOf()) { it.key }
        val addedFavs = mutableListOf<FavoriteRecord>()
        parsed.optJSONArray("favorites")?.let { arr ->
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val s = o.optJSONObject("source") ?: continue
                val key = o.optString("key").trim()
                val title = o.optString("title").trim()
                val srcUrl = CatalogEngine.httpUrl(s.optString("url"))
                val srcName = s.optString("name").trim()
                if (key.isEmpty() || title.isEmpty() || srcUrl.isEmpty() || srcName.isEmpty()) continue
                if (existingFavKeys.add(key)) {
                    addedFavs.add(
                        FavoriteRecord(
                            key = key,
                            title = title,
                            filmId = o.optString("filmId", o.optString("id")),
                            year = o.optString("year"),
                            category = o.optString("category"),
                            note = o.optString("note"),
                            description = o.optString("description"),
                            poster = o.optString("poster"),
                            code = o.optString("code"),
                            pageUrl = o.optString("pageUrl", o.optString("page_url")),
                            source = SourceItem(
                                name = srcName,
                                url = srcUrl,
                                kind = s.optString("kind", "maccms"),
                                category = s.optString("category"),
                                scope = s.optString("scope", "both"),
                                enabled = s.optBoolean("enabled", true),
                                detailUrl = s.optString("detailUrl", s.optString("detail_url")),
                                pluginId = s.optString("pluginId"),
                            ),
                        )
                    )
                }
            }
        }
        val mergedFavs = (addedFavs + _state.value.favorites).take(48)
        store.saveFavorites(mergedFavs)

        val existingHistKeys = _state.value.history.mapTo(mutableSetOf()) { it.key }
        val addedHist = mutableListOf<WatchRecord>()
        parsed.optJSONArray("recent")?.let { arr ->
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val key = o.optString("key").trim()
                val title = o.optString("title").trim()
                val url = CatalogEngine.httpUrl(o.optString("url", o.optString("address")))
                if (key.isEmpty() || title.isEmpty() || url.isEmpty()) continue
                if (existingHistKeys.add(key)) {
                    val posMs = if (o.has("positionMs")) o.optLong("positionMs", 0L)
                    else (o.optDouble("position", 0.0) * 1000.0).toLong()
                    val durMs = if (o.has("durationMs")) o.optLong("durationMs", 0L)
                    else (o.optDouble("duration", 0.0) * 1000.0).toLong()
                    addedHist.add(
                        WatchRecord(
                            key = key,
                            title = title,
                            url = url,
                            referer = o.optString("referer"),
                            poster = o.optString("poster"),
                            positionMs = posMs.coerceAtLeast(0L),
                            durationMs = durMs.coerceAtLeast(0L),
                        )
                    )
                }
            }
        }
        val mergedHist = (_state.value.history + addedHist).take(24)
        store.saveHistory(mergedHist)

        val nextAdult = if (parsed.has("adultMode")) parsed.optBoolean("adultMode", _state.value.adultMode) else _state.value.adultMode
        store.saveAdultMode(nextAdult)

        _state.update {
            it.copy(
                adultMode = nextAdult,
                sources = mergedSources,
                favorites = mergedFavs,
                history = mergedHist,
            )
        }
        toast("已导入备份：新增 ${addedSources.size} 个片源、${addedFavs.size} 条收藏")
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
        failoverJob?.cancel()
        val current = _state.value.playing
        if (current != null) {
            persistHistoryRecord(current, positionMs, durationMs)
        }
        _state.update { it.copy(playing = null, autoFailoverBusy = false) }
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
