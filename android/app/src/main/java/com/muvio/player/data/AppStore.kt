package com.muvio.player.data

import android.content.Context
import com.muvio.player.model.DownloadRecord
import com.muvio.player.model.SourceItem
import com.muvio.player.model.WatchRecord
import org.json.JSONArray
import org.json.JSONObject

class AppStore(private val context: Context) {
    private val prefs = context.getSharedPreferences("muvio_store_v1", Context.MODE_PRIVATE)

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
        val sources = saved ?: defaults
        if (prefs.getBoolean("default_catalog_seeded", false)) return sources
        val catalog = runCatching {
            context.assets.open("sources.json").bufferedReader(Charsets.UTF_8).use {
                CatalogEngine.parseSourceList(it.readText())
            }
        }.getOrDefault(emptyList())
        if (catalog.isEmpty()) return sources
        val known = sources.mapTo(mutableSetOf()) { CatalogEngine.httpUrl(it.url) }
        return (sources + catalog.filter { known.add(it.url) }).also {
            saveSources(it)
            prefs.edit().putBoolean("default_catalog_seeded", true).apply()
        }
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
                }
            )
        }
        prefs.edit().putString("downloads", arr.toString()).apply()
    }
}
