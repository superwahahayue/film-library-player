package com.muvio.player.data

import android.content.Context
import com.muvio.player.model.DownloadRecord
import com.muvio.player.model.FavoriteRecord
import com.muvio.player.model.SourceItem
import com.muvio.player.model.WatchRecord
import org.json.JSONArray
import org.json.JSONObject

class AppStore(private val context: Context) {
    private val prefs = context.getSharedPreferences("muvio_store_v1", Context.MODE_PRIVATE)

    private val retiredUrls = setOf(
        "https://supjav.com/",
        "https://vlxx.sex/",
        "https://www.hentaicity.com/",
        "http://vod-demo.onrender.com/pubdovod.php",
        "http://39kan.com/api.php/provide/vod",
        "http://vipmv.cc/api.php/provide/vod",
        "http://tangrenjie.tv/api.php/provide/vod",
        "http://tangrenjie.tv/api.php/provide/vod/at/xm",
        "http://api.kuapi.cc/api.php/provide/vod",
        "http://kudian10.com/api.php/provide/vod",
        "http://collect.wolongzyw.com/api.php/provide/vod",
        "http://api.ykapi.net/api.php/provide/vod",
        "http://apittzy.com/api.php/provide/vod",
        "http://sdzyapi.com/api.php/provide/vod/from/sdm3u8",
        "http://sdzyapi.com/api.php/provide/vod",
        "http://aosikazy.com/api.php/provide/vod",
        "http://api.apilyzy.com/api.php/provide/vod",
        "http://m3u8.bdxzyapi.com/api.php/provide/vod",
        "http://m3u8.apiyhzy.com/api.php/provide/vod",
        "http://feisuzy.com/api.php/provide/vod",
        "http://api.apibdzy.com/api.php/provide/vod",
        "http://www.zzrhgg.com/api.php/provide/vod",
        "http://prinevillesda.org/api.php/provide/vod",
        "http://hongniuzy2.com/api.php/provide/vod/from/hnm3u8",
        "http://cj.lziapi.com/api.php/provide/vod/from/lzm3u8",
        "http://jyzyapi.com/provide/vod/from/jinyingm3u8",
        "http://api.guangsuapi.com/api.php/provide/vod/from/gsm3u8",
        "https://api.guangsuapi.com/api.php/provide/vod/from/gsm3u8",
        "http://slapibf.com/api.php/provide/vod",
    )

    fun loadSources(defaults: List<SourceItem>): List<SourceItem> {
        val raw = prefs.getString("sources", null)
        val saved = raw?.takeIf { it.isNotBlank() }?.let { value -> runCatching {
            val arr = JSONArray(value)
            val list = mutableListOf<SourceItem>()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val url = o.optString("url").trim()
                val name = o.optString("name").trim()
                if (url.isNotEmpty() && name.isNotEmpty()) {
                    list.add(
                        SourceItem(
                            name = name,
                            url = url,
                            kind = o.optString("kind", "maccms"),
                            category = o.optString("category"),
                            scope = o.optString("scope", "both"),
                            enabled = o.optBoolean("enabled", true),
                            detailUrl = o.optString("detailUrl"),
                            pluginId = o.optString("pluginId"),
                        )
                    )
                }
            }
            list
        }.getOrNull() }
        var sources = saved ?: defaults
        val needsSeed = !prefs.getBoolean("default_catalog_seeded", false)
        val needsCleanup = !prefs.getBoolean("sources_cleanup_v2", false)
        if (!needsSeed && !needsCleanup) return sources
        if (needsCleanup) {
            sources = sources.filterNot { CatalogEngine.httpUrl(it.url) in retiredUrls }
        }
        val catalog = runCatching {
            context.assets.open("sources.json").bufferedReader(Charsets.UTF_8).use {
                CatalogEngine.parseSourceList(it.readText())
            }
        }.getOrDefault(emptyList())
        val known = sources.mapTo(mutableSetOf()) { CatalogEngine.httpUrl(it.url) }
        val merged = sources + catalog.filter { known.add(it.url) }
        saveSources(merged)
        prefs.edit()
            .putBoolean("default_catalog_seeded", true)
            .putBoolean("sources_cleanup_v1", true)
            .putBoolean("sources_cleanup_v2", true)
            .apply()
        return merged
    }

    fun saveSources(sources: List<SourceItem>) {
        val arr = JSONArray()
        for (s in sources) {
            arr.put(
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
        prefs.edit().putString("sources", arr.toString()).apply()
    }

    fun loadHistory(): List<WatchRecord> {
        val raw = prefs.getString("history", null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val url = o.optString("url")
                    val title = o.optString("title")
                    if (url.isNotBlank() && title.isNotBlank()) {
                        add(
                            WatchRecord(
                                key = o.optString("key", url),
                                title = title,
                                url = url,
                                referer = o.optString("referer"),
                                poster = o.optString("poster"),
                                positionMs = o.optLong("positionMs", 0L),
                                durationMs = o.optLong("durationMs", 0L),
                            )
                        )
                    }
                }
            }
        }.getOrDefault(emptyList())
    }

    fun saveHistory(records: List<WatchRecord>) {
        val arr = JSONArray()
        for (r in records.take(24)) {
            arr.put(
                JSONObject().apply {
                    put("key", r.key)
                    put("title", r.title)
                    put("url", r.url)
                    put("referer", r.referer)
                    put("poster", r.poster)
                    put("positionMs", r.positionMs)
                    put("durationMs", r.durationMs)
                }
            )
        }
        prefs.edit().putString("history", arr.toString()).apply()
    }

    fun loadDownloads(): List<DownloadRecord> {
        val raw = prefs.getString("downloads", null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    add(
                        DownloadRecord(
                            id = o.optLong("id", 0L),
                            title = o.optString("title"),
                            url = o.optString("url"),
                            fileName = o.optString("fileName"),
                            status = o.optString("status", "已完成"),
                            progress = o.optInt("progress", 0),
                            localUri = o.optString("localUri"),
                            downloadedBytes = o.optLong("downloadedBytes", 0L),
                            totalBytes = o.optLong("totalBytes", 0L),
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    fun saveDownloads(records: List<DownloadRecord>) {
        val arr = JSONArray()
        for (d in records.take(40)) {
            arr.put(
                JSONObject().apply {
                    put("id", d.id)
                    put("title", d.title)
                    put("url", d.url)
                    put("fileName", d.fileName)
                    put("status", d.status)
                    put("progress", d.progress)
                    put("localUri", d.localUri)
                    put("downloadedBytes", d.downloadedBytes)
                    put("totalBytes", d.totalBytes)
                }
            )
        }
        prefs.edit().putString("downloads", arr.toString()).apply()
    }

    fun loadAdultMode(): Boolean = prefs.getBoolean("adult_mode", false)

    fun saveAdultMode(enabled: Boolean) {
        prefs.edit().putBoolean("adult_mode", enabled).apply()
    }

    fun loadSearchHistory(): List<String> {
        val raw = prefs.getString("search_history", null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val term = arr.optString(i).trim()
                    if (term.isNotEmpty() && term !in this) add(term)
                }
            }.take(12)
        }.getOrDefault(emptyList())
    }

    fun saveSearchHistory(terms: List<String>) {
        val arr = JSONArray()
        terms.map(String::trim).filter(String::isNotEmpty).distinct().take(12).forEach { arr.put(it) }
        prefs.edit().putString("search_history", arr.toString()).apply()
    }

    fun loadFavorites(): List<FavoriteRecord> {
        val raw = prefs.getString("favorites", null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val s = o.optJSONObject("source") ?: continue
                    val srcUrl = s.optString("url").trim()
                    val srcName = s.optString("name").trim()
                    val title = o.optString("title").trim()
                    if (srcUrl.isEmpty() || srcName.isEmpty() || title.isEmpty()) continue
                    add(
                        FavoriteRecord(
                            key = o.optString("key"),
                            title = title,
                            filmId = o.optString("filmId"),
                            year = o.optString("year"),
                            category = o.optString("category"),
                            note = o.optString("note"),
                            description = o.optString("description"),
                            poster = o.optString("poster"),
                            code = o.optString("code"),
                            pageUrl = o.optString("pageUrl"),
                            source = SourceItem(
                                name = srcName,
                                url = srcUrl,
                                kind = s.optString("kind", "maccms"),
                                category = s.optString("category"),
                                scope = s.optString("scope", "both"),
                                enabled = s.optBoolean("enabled", true),
                                detailUrl = s.optString("detailUrl"),
                                pluginId = s.optString("pluginId"),
                            ),
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    fun saveFavorites(records: List<FavoriteRecord>) {
        val arr = JSONArray()
        for (f in records.take(48)) {
            arr.put(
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
        prefs.edit().putString("favorites", arr.toString()).apply()
    }
}
