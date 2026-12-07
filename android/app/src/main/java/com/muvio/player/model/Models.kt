package com.muvio.player.model

enum class SearchMode(val label: String) {
    AUTO("自动"),
    TITLE("片名"),
    CODE("番号"),
}

data class SourceItem(
    val name: String,
    val url: String,
    val kind: String = "maccms", // maccms | json | web
    val category: String = "",
    val scope: String = "both",  // code | title | both
    val enabled: Boolean = true,
    val detailUrl: String = "",
    val pluginId: String = "",
)

data class EpisodeItem(
    val name: String,
    val url: String,
)

data class LineItem(
    val name: String,
    val episodes: List<EpisodeItem>,
)

data class FilmItem(
    val source: SourceItem,
    val id: String,
    val title: String,
    val year: String = "",
    val category: String = "",
    val note: String = "",
    val description: String = "",
    val poster: String = "",
    val code: String = "",
    val pageUrl: String = "",
    val lines: List<LineItem> = emptyList(),
    val streamReferers: Map<String, String> = emptyMap(),
)

data class FilmGroup(
    val key: String,
    val items: List<FilmItem>,
) {
    val primary: FilmItem get() = items.first()
    val poster: String get() = items.firstNotNullOfOrNull { it.poster.takeIf(String::isNotBlank) }.orEmpty()
    val providerCount: Int get() = items.size
}

data class WebSiteRule(
    val id: String,
    val name: String,
    val origin: String,
    val searchPath: String,
    val cards: String = "",
    val link: String = "",
    val title: String = "",
    val searchOrigin: String = "",
    val jsonItems: String = "",
    val ajax: Boolean = false,
    val zeroBased: Boolean = false,
    val scope: String = "code",
    val category: String = "番号检索",
    val resolver: String = "",
    val titleAttr: String = "",
    val trustSearch: Boolean = false,
)

data class RepoPluginEntry(
    val id: String,
    val name: String,
    val version: String,
    val category: String,
    val scope: String,
    val kind: String,
    val description: String,
    val downloadUrl: String,
    val installed: Boolean = false,
)

data class WatchRecord(
    val key: String,
    val title: String,
    val url: String,
    val referer: String = "",
    val poster: String = "",
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
)

data class DownloadRecord(
    val id: Long,
    val title: String,
    val url: String,
    val fileName: String,
    val status: String = "下载中",
    val progress: Int = 0,
    val localUri: String = "",
    val downloadKey: String = "",
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val speedBytesPerSec: Long = 0L,
    val totalEstimated: Boolean = false,
) {
    val recordKey: String get() = downloadKey.ifBlank { "legacy:$id" }
    val canPlay: Boolean get() = status == "已完成" && (downloadKey.isNotBlank() || localUri.isNotBlank())
}

data class SourceProbe(
    val ok: Boolean,
    val latencyMs: Long = 0L,
    val label: String = "",
)

data class FavoriteRecord(
    val key: String,
    val title: String,
    val filmId: String,
    val year: String = "",
    val category: String = "",
    val note: String = "",
    val description: String = "",
    val poster: String = "",
    val code: String = "",
    val pageUrl: String = "",
    val source: SourceItem,
)

data class FailoverOption(
    val label: String,
    val url: String,
    val referer: String,
    val episodes: List<EpisodeItem> = emptyList(),
    val episodeIdx: Int = 0,
    val streamReferers: Map<String, String> = emptyMap(),
    val pageUrl: String = "",
    val sourceUrl: String = "",
    val filmId: String = "",
)

data class PlayingMedia(
    val title: String,
    val url: String,
    val referer: String = "",
    val poster: String = "",
    val startPositionMs: Long = 0L,
    val historyKey: String = "",
    val downloadKey: String = "",
    val filmTitle: String = "",
    val episodes: List<EpisodeItem> = emptyList(),
    val currentEpisodeIdx: Int = 0,
    val streamReferers: Map<String, String> = emptyMap(),
    val pageUrl: String = "",
    val sourceUrl: String = "",
    val filmId: String = "",
    val targetEpisodeName: String = "",
    val failoverQueue: List<FailoverOption> = emptyList(),
    val backupSources: List<FilmItem> = emptyList(),
) {
    val hasNextEpisode: Boolean get() = episodes.size > 1 && currentEpisodeIdx in 0 until episodes.lastIndex
    val hasPrevEpisode: Boolean get() = episodes.size > 1 && currentEpisodeIdx > 0
}
