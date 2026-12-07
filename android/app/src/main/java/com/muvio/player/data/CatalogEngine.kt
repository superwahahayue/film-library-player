package com.muvio.player.data

import com.muvio.player.model.EpisodeItem
import com.muvio.player.model.FilmItem
import com.muvio.player.model.LineItem
import com.muvio.player.model.RepoPluginEntry
import com.muvio.player.model.SourceItem
import com.muvio.player.model.SourceProbe
import com.muvio.player.model.WebSiteRule
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.StringReader
import java.net.URI
import java.net.URLEncoder
import java.text.Normalizer
import java.util.concurrent.TimeUnit

object CatalogEngine {
    const val USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    const val DEFAULT_REPO_URL =
        "https://raw.githubusercontent.com/superwahahayue/film-library-player/main/plugins/repo.json"

    val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private val codeRegex = Regex(
        """(?<![A-Z0-9])(?:(FC2)[\s_\-]*?(?:PPV[\s_\-]*?)?([0-9]{4,10})|([0-9]?[A-Z]{2,12})[\s_\-]*([0-9]{3,8})|([0-9]{6})[_\-]([0-9]{3,5}))(?![A-Z0-9])"""
    )
    private val mediaUrlRegex = Regex("""https?://[^\s'"<>\\]+?(?:\.m3u8|\.mp4)(?:\?[^\s'"<>\\]*)?""", RegexOption.IGNORE_CASE)
    private val packedRegex = Regex(
        """eval\(function\(p,a,c,k,e,[dr]\)\{.*?\}\('((?:\\.|[^'\\])*)',\s*(\d+),\s*(\d+),\s*'((?:\\.|[^'\\])*)'\.split\('\|'\)""",
        RegexOption.DOT_MATCHES_ALL
    )

    val builtInWebRules: Map<String, WebSiteRule> = listOf(
        WebSiteRule("javhd", "JAVHd", "https://javhd.today", "/search/video/?s={query}&page={page}&ajax=1", "div.video", "a.thumbnail[href], a[href*=\"/video/\"]", ".video-title, h3, h2", searchOrigin = "https://javhd.name", ajax = true, scope = "code", category = "番号检索", resolver = "JAVHd"),
        WebSiteRule("javguru", "JavGuru", "https://jav.guru", "{prefix}/?s={query}", "main.site-main div.inside-article, main.site-main div.row", "div.imgg a[href]", "h2, h3", scope = "code", category = "番号检索", resolver = "JavGuru"),
        WebSiteRule("javtiful", "Javtiful", "https://javtiful.com", "/search?q={query}&page={page}", "article.video-card:not(.video-card--partner)", "a.video-card__thumbnail[href], a[href*=\"/video/\"]", ".video-card__title, h2, h3, h4", scope = "code", category = "番号检索", resolver = "Javtiful"),
        WebSiteRule("missav", "MissAV", "https://missav.ws", "/en/search/{query}?page={page}", ".thumbnail", "a.text-secondary[href], .text-secondary a[href]", ".text-secondary", searchOrigin = "https://missav.live", scope = "code", category = "番号检索", resolver = "MissAV"),
        WebSiteRule("eporner", "Eporner", "https://www.eporner.com", "/api/v2/video/search/?query={query}&per_page=25&page={page}&format=json", jsonItems = "videos", scope = "both", category = "综合视频", resolver = "Eporner"),
        WebSiteRule("xvideos", "Xvideos", "https://www.xvideos.com", "/?k={query}&p={page}", "div.thumb-block", "p.title a[href]", "p.title a", zeroBased = true, scope = "both", category = "综合视频", resolver = "Xvideos", titleAttr = "title"),
        WebSiteRule("hanime", "Hanime", "https://hanime1.me", "/search?query={query}&page={page}", ".video-item-container, .home-rows-videos-wrapper > a[href*=\"/watch?v=\"]", "a[href*=\"/watch?v=\"]", ".title, .home-rows-videos-title", scope = "both", category = "里番动漫", resolver = "Hanime", trustSearch = true),
        WebSiteRule("donghuastream", "Donghuastream", "https://donghuastream.org", "/?s={query}", "article.bs", "a[href]", ".tt, h2, h3", scope = "title", category = "国漫动画", resolver = "Animestream"),
        WebSiteRule("animekhor", "Animekhor", "https://animekhor.org", "/?s={query}", "article.bs", "a[href]", ".tt, h2, h3", scope = "title", category = "国漫动画", resolver = "Animestream"),
        WebSiteRule("animexin", "Animexin", "https://animexin.dev", "/?s={query}", "article.bs", "a[href]", ".tt, h2, h3", scope = "title", category = "国漫动画", resolver = "Animestream"),
    ).associateBy { it.origin.trimEnd('/') + "/" }

    private val dynamicWebRules = mutableMapOf<String, WebSiteRule>()

    fun defaultSources(): List<SourceItem> = builtInWebRules.values.map { rule ->
        SourceItem(
            name = rule.name,
            url = rule.origin.trimEnd('/') + "/",
            kind = "web",
            category = rule.category,
            scope = rule.scope,
            enabled = true,
            pluginId = rule.id,
        )
    }

    fun parseSourceList(text: String): List<SourceItem> {
        val clean = text.trim().removePrefix("\uFEFF")
        val rows = if (clean.startsWith("[")) JSONArray(clean) else {
            val root = JSONObject(clean)
            root.optJSONArray("sources") ?: root.optJSONArray("sites") ?: JSONArray()
        }
        return buildList {
            for (i in 0 until rows.length()) {
                val row = rows.optJSONObject(i) ?: continue
                val url = httpUrl(row.optString("url").ifBlank { row.optString("api") })
                val kind = row.optString("kind", "maccms")
                if (url.isEmpty() || kind !in setOf("maccms", "json")) continue
                add(SourceItem(
                    name = row.optString("name").trim().ifBlank { url },
                    url = url,
                    kind = kind,
                    category = row.optString("category").ifBlank { "影视" },
                    enabled = row.optBoolean("enabled", true),
                    detailUrl = httpUrl(row.optString("detail_url").ifBlank { row.optString("detailUrl") }),
                ))
            }
        }
    }

    fun normalizeCode(raw: String?): String {
        val text = raw?.trim()?.uppercase() ?: return ""
        val m = codeRegex.matchEntire(text) ?: return ""
        return formatCode(m)
    }

    private fun extractCodes(text: String): Set<String> =
        codeRegex.findAll(text.uppercase()).map { formatCode(it) }.toSet()

    private fun extractFirstCode(text: String): String {
        val codes = extractCodes(text)
        return if (codes.size == 1) codes.first() else ""
    }

    private fun formatCode(m: MatchResult): String {
        if (m.groupValues[1].isNotEmpty()) return "FC2-PPV-${m.groupValues[2]}"
        if (m.groupValues[5].isNotEmpty()) return "${m.groupValues[5]}-${m.groupValues[6]}"
        return "${m.groupValues[3]}-${m.groupValues[4]}"
    }

    private val siteSuffixRegex = Regex(
        """\s*[-|–—]\s*(?:H[動动]漫/裏番/[線线]上看\s*[-|–—]\s*)?(?:Hanime1?\.me|Hanime|MissAV|JAVHd|JavGuru|Javtiful|SuperJav|Vlxx|Eporner|Xvideos|HentaiCity|七色番)\s*$""",
        RegexOption.IGNORE_CASE,
    )
    private val noiseTagRegex = Regex(
        """[\[\【(（]\s*(?:中文字幕|中字[后後][补補]|中字|无修正|無修正|无修|無修|步兵|骑兵|騎兵|生肉|熟肉|未[删刪][减減]|完[结結]|全集|高清|蓝光|藍光|国语|國語|粤语|粵語|双语|雙語|uncensored|chinese|sub(?:bed)?|raw|hd|fhd|4k|1080p|720p|480p|ai)\s*[\]\】)）]""",
        RegexOption.IGNORE_CASE,
    )
    private val anyBracketRegex = Regex("""[\[\【][^\]\】]{1,24}[\]\】]""")
    private val animeFormatRegex = Regex("""(?:^\s*(?:OVA|OAD)\b\s*|\s*\bTHE\s+ANIMATION\b\s*$)""", RegexOption.IGNORE_CASE)
    private val querySplitRegex = Regex("""[\s·\-_/|:：,，、()（）\[\]【】《》「」『』～~!！?？]+""")

    fun titleKey(text: String): String {
        val nfkc = Normalizer.normalize(text, Normalizer.Form.NFKC)
        return ZhFold.fold(nfkc).lowercase().replace(Regex("""[^\p{L}\p{N}]+"""), "")
    }

    fun cleanQuery(text: String): String {
        var cur = text.trim()
        while (true) {
            val next = siteSuffixRegex.replace(cur, "").trim()
            if (next == cur) break
            cur = next
        }
        return cur.replace(Regex("""\s+"""), " ").trim()
    }

    fun coreTitle(text: String): String {
        val cleaned = cleanQuery(text)
        val stripped = animeFormatRegex.replace(noiseTagRegex.replace(cleaned, " "), " ")
            .replace(Regex("""\s+"""), " ").trim()
        return if (titleKey(stripped).isNotEmpty()) stripped else cleaned
    }

    fun searchQueries(query: String, code: String): List<String> {
        if (code.isNotBlank()) return listOf(code)
        val primary = cleanQuery(query)
        if (primary.isEmpty()) return emptyList()
        val out = mutableListOf(primary)
        val core = coreTitle(primary)
        if (core.isNotEmpty() && core != primary) out.add(core)
        val noBrackets = animeFormatRegex.replace(anyBracketRegex.replace(primary, " "), " ")
            .replace(Regex("""\s+"""), " ").trim()
        if (noBrackets.isNotEmpty() && titleKey(noBrackets).length >= 2 && noBrackets !in out) {
            out.add(noBrackets)
        }
        return out
    }

    fun queryTokens(text: String): List<String> =
        text.split(querySplitRegex)
            .map { titleKey(it) }
            .filter { it.isNotEmpty() }
            .distinct()

    /** Return relevance tier (0=best .. 3=token/prefix match) or null if irrelevant. */
    fun matchRelevance(title: String, query: String, code: String = "", filmCode: String = "", pageUrl: String = ""): Int? {
        if (title.isBlank()) return null
        if (code.isNotBlank()) {
            if (filmCode == code) return 0
            if (code in extractCodes(title) || (pageUrl.isNotBlank() && code in extractCodes(pageUrl))) return 1
            return null
        }
        val cleanedQ = cleanQuery(query)
        val qKey = titleKey(cleanedQ)
        val tKey = titleKey(title)
        if (qKey.isEmpty() || tKey.isEmpty()) return null
        val cqKey = titleKey(coreTitle(cleanedQ))
        val ctKey = titleKey(coreTitle(title))
        if (tKey == qKey || (cqKey.isNotEmpty() && ctKey == cqKey)) return 0
        if (tKey.startsWith(qKey) || (cqKey.isNotEmpty() && ctKey.startsWith(cqKey))) return 1
        if (qKey in tKey || (cqKey.isNotEmpty() && cqKey in ctKey)) return 2
        if (cqKey.isNotEmpty() && ctKey.length >= 4 && ctKey in cqKey) return 2
        val tokens = queryTokens(coreTitle(cleanedQ))
        if (tokens.size > 1 && tokens.all { it in tKey }) return 3
        if (cqKey.isNotEmpty() && ctKey.length >= 3 && cqKey.startsWith(ctKey) && ctKey.length * 2 >= cqKey.length) return 3
        return null
    }

    fun httpUrl(raw: String?): String {
        val s = raw?.trim().orEmpty()
        return if (s.startsWith("http://") || s.startsWith("https://")) s else ""
    }

    private fun resolveUrl(base: String, href: String): String {
        val clean = href.trim()
        if (clean.isEmpty() || clean.startsWith("data:") || clean.startsWith("javascript:")) return ""
        return runCatching { URI(base).resolve(clean).toString() }
            .getOrElse { if (clean.startsWith("http")) clean else "" }
            .let { httpUrl(it) }
    }

    fun fetchText(url: String, referer: String = ""): String {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .header("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8")
            .apply {
                if (referer.isNotBlank()) {
                    header("Referer", referer)
                    runCatching {
                        val u = URI(referer)
                        if (!u.scheme.isNullOrBlank() && !u.host.isNullOrBlank()) {
                            header("Origin", "${u.scheme}://${u.host}")
                        }
                    }
                }
            }
            .build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IllegalStateException("HTTP ${resp.code}")
            return resp.body?.string().orEmpty()
        }
    }

    fun searchSource(source: SourceItem, query: String, code: String): List<FilmItem> {
        val cleaned = cleanQuery(query)
        val rule = if (source.kind == "web") (dynamicWebRules[source.url] ?: builtInWebRules[source.url]) else null
        val trustSearch = code.isBlank() && rule?.trustSearch == true
        var lastErr: Throwable? = null
        var succeeded = false
        for (term in searchQueries(cleaned, code)) {
            val attempt = runCatching {
                when (source.kind) {
                    "web" -> searchWeb(source, term, code)
                    "json" -> searchCustomJson(source, term)
                    else -> searchMacCms(source, term, code)
                }
            }
            if (attempt.isFailure) {
                lastErr = attempt.exceptionOrNull()
                if (!succeeded) throw lastErr!!
                continue
            }
            succeeded = true
            val raw = attempt.getOrDefault(emptyList())
            val ranked = raw.mapIndexedNotNull { idx, film ->
                val tier = matchRelevance(film.title, cleaned, code = code, filmCode = film.code, pageUrl = film.pageUrl)
                    ?: if (trustSearch && film.title.isNotBlank()) 4 else return@mapIndexedNotNull null
                val normalized = if (code.isNotBlank()) film.copy(code = code) else film
                val secondary = if (tier == 4) idx else titleKey(normalized.title).length
                Triple(tier, secondary, normalized)
            }.sortedWith(compareBy({ it.first }, { it.second }))
                .map { it.third }
                .take(40)
            if (ranked.isNotEmpty()) return ranked
        }
        if (!succeeded && lastErr != null) throw lastErr
        return emptyList()
    }

    private fun searchMacCms(source: SourceItem, query: String, code: String): List<FilmItem> {
        val q = URLEncoder.encode(code.ifBlank { query }, "UTF-8")
        val sep = if ('?' in source.url) "&" else "?"
        val actions = listOf("videolist", "list")
        var lastErr: Throwable? = null
        for (action in actions) {
            val endpoint = "${source.url}${sep}ac=$action&wd=$q"
            val result = runCatching {
                val body = fetchText(endpoint)
                parseMacCmsPayload(source, body)
            }
            if (result.isSuccess) {
                val items = result.getOrDefault(emptyList())
                if (items.isNotEmpty()) return items.take(40)
            } else {
                lastErr = result.exceptionOrNull()
            }
        }
        if (lastErr != null) throw lastErr
        return emptyList()
    }

    private fun parseMacCmsPayload(source: SourceItem, body: String): List<FilmItem> {
        val trimmed = body.trimStart('\uFEFF', ' ', '\t', '\r', '\n')
        if (trimmed.startsWith("{") || trimmed.startsWith("[")) {
            val arr = if (trimmed.startsWith("{")) {
                JSONObject(trimmed).optJSONArray("list") ?: JSONArray()
            } else {
                JSONArray(trimmed)
            }
            return buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val title = o.optString("vod_name").trim()
                    if (title.isEmpty()) continue
                    val id = o.optString("vod_id").trim()
                    val codeVal = normalizeCode(o.optString("vod_code"))
                        .ifEmpty { normalizeCode(o.optString("vod_number")) }
                        .ifEmpty { extractFirstCode(title) }
                    add(
                        FilmItem(
                            source = source,
                            id = id,
                            title = title,
                            year = o.optString("vod_year").trim(),
                            category = o.optString("type_name").trim(),
                            note = o.optString("vod_remarks").trim(),
                            description = o.optString("vod_content").ifBlank { o.optString("vod_blurb") }
                                .replace(Regex("<[^>]+>"), "").trim(),
                            poster = httpUrl(o.optString("vod_pic").ifBlank { o.optString("pic") }),
                            code = codeVal,
                            lines = parseMacCmsLines(o.optString("vod_play_from"), o.optString("vod_play_url")),
                        )
                    )
                }
            }
        }
        if (trimmed.startsWith("<?xml") || trimmed.startsWith("<rss") || trimmed.startsWith("<list")) {
            return parseMacCmsXml(source, trimmed)
        }
        return emptyList()
    }

    private fun parseMacCmsXml(source: SourceItem, xml: String): List<FilmItem> {
        val factory = XmlPullParserFactory.newInstance()
        val parser = factory.newPullParser()
        parser.setInput(StringReader(xml))
        val out = mutableListOf<FilmItem>()
        var inVideo = false
        var tag = ""
        var id = ""
        var title = ""
        var year = ""
        var category = ""
        var note = ""
        var desc = ""
        var pic = ""
        val flags = mutableListOf<String>()
        val urls = mutableListOf<String>()
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> {
                    tag = parser.name
                    if (tag == "video") {
                        inVideo = true
                        id = ""; title = ""; year = ""; category = ""; note = ""; desc = ""; pic = ""
                        flags.clear(); urls.clear()
                    } else if (inVideo && tag == "dd") {
                        flags.add(parser.getAttributeValue(null, "flag") ?: "")
                    }
                }
                XmlPullParser.TEXT -> if (inVideo) {
                    val t = parser.text ?: ""
                    when (tag) {
                        "id" -> id += t
                        "name" -> title += t
                        "year" -> year += t
                        "type" -> category += t
                        "note" -> note += t
                        "des" -> desc += t
                        "pic" -> pic += t
                        "dd" -> if (urls.size < flags.size) urls.add(t) else if (urls.isNotEmpty()) urls[urls.lastIndex] += t
                    }
                }
                XmlPullParser.END_TAG -> {
                    if (parser.name == "video" && inVideo) {
                        inVideo = false
                        if (title.isNotBlank()) {
                            out.add(
                                FilmItem(
                                    source = source,
                                    id = id.trim(),
                                    title = title.trim(),
                                    year = year.trim(),
                                    category = category.trim(),
                                    note = note.trim(),
                                    description = desc.replace(Regex("<[^>]+>"), "").trim(),
                                    poster = httpUrl(pic),
                                    code = extractFirstCode(title),
                                    lines = parseMacCmsLines(flags.joinToString("$$$"), urls.joinToString("$$$")),
                                )
                            )
                        }
                    }
                    tag = ""
                }
            }
            event = parser.next()
        }
        return out
    }

    private fun parseMacCmsLines(fromRaw: String, urlRaw: String): List<LineItem> {
        val names = fromRaw.split("$$$")
        val groups = urlRaw.split("$$$")
        return buildList {
            groups.forEachIndexed { idx, grp ->
                val eps = buildList {
                    grp.split("#").forEach { part ->
                        val direct = httpUrl(part)
                        if (direct.isNotEmpty()) {
                            add(EpisodeItem("播放 ${size + 1}", direct))
                        } else if ('$' in part) {
                            val (lbl, u) = part.split('$', limit = 2)
                            val clean = httpUrl(u)
                            if (clean.isNotEmpty()) {
                                add(EpisodeItem(lbl.trim().ifEmpty { "播放 ${size + 1}" }, clean))
                            }
                        }
                    }
                }
                if (eps.isNotEmpty()) {
                    val lineName = names.getOrNull(idx)?.trim().orEmpty().ifEmpty { "线路 ${size + 1}" }
                    add(LineItem(lineName, eps))
                }
            }
        }
    }

    private fun searchCustomJson(source: SourceItem, query: String): List<FilmItem> {
        val q = URLEncoder.encode(query, "UTF-8")
        val sep = if ('?' in source.url) "&" else "?"
        val body = fetchText("${source.url}${sep}q=$q")
        val arr = if (body.trimStart().startsWith("{")) {
            JSONObject(body).optJSONArray("items") ?: JSONArray()
        } else {
            JSONArray(body)
        }
        return buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val title = o.optString("title").trim()
                if (title.isEmpty()) continue
                val lines = mutableListOf<LineItem>()
                val rawLines = o.optJSONArray("lines")
                if (rawLines != null) {
                    for (li in 0 until rawLines.length()) {
                        val lo = rawLines.optJSONObject(li) ?: continue
                        val eps = mutableListOf<EpisodeItem>()
                        val rawEps = lo.optJSONArray("episodes")
                        if (rawEps != null) {
                            for (ei in 0 until rawEps.length()) {
                                val eo = rawEps.optJSONObject(ei) ?: continue
                                val eu = httpUrl(eo.optString("url"))
                                if (eu.isNotEmpty()) {
                                    eps.add(EpisodeItem(eo.optString("name", "第${eps.size + 1}集"), eu))
                                }
                            }
                        }
                        if (eps.isNotEmpty()) {
                            lines.add(LineItem(lo.optString("name", "线路 ${lines.size + 1}"), eps))
                        }
                    }
                }
                val playUrl = httpUrl(o.optString("play_url"))
                if (lines.isEmpty() && playUrl.isNotEmpty()) {
                    lines.add(LineItem("默认线路", listOf(EpisodeItem("正片", playUrl))))
                }
                add(
                    FilmItem(
                        source = source,
                        id = o.optString("id"),
                        title = title,
                        year = o.optString("year"),
                        category = o.optString("category"),
                        note = o.optString("note"),
                        description = o.optString("description"),
                        poster = httpUrl(o.optString("poster").ifBlank { o.optString("cover") }),
                        code = normalizeCode(o.optString("code")),
                        lines = lines,
                    )
                )
            }
        }
    }

    private fun searchWeb(source: SourceItem, query: String, code: String): List<FilmItem> {
        val rule = dynamicWebRules[source.url] ?: builtInWebRules[source.url]
            ?: throw IllegalStateException("未找到该网页片源规则")
        val term = code.ifBlank { query }
        val encoded = URLEncoder.encode(term, "UTF-8").replace("+", "%20")
        val pageNum = if (rule.zeroBased) "0" else "1"
        val baseOrigin = rule.searchOrigin.ifBlank { rule.origin }
        val endpoint = baseOrigin + rule.searchPath
            .replace("{query}", encoded)
            .replace("{page}", pageNum)
            .replace("{prefix}", "")
            .replace("{suffix}", "")

        val body = fetchText(endpoint, referer = "$baseOrigin/")
        if (rule.jsonItems.isNotBlank()) {
            val arr = JSONObject(body).optJSONArray(rule.jsonItems) ?: return emptyList()
            return buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val title = o.optString("title").trim()
                    val url = resolveUrl(endpoint, o.optString("url"))
                    if (title.isEmpty() || url.isEmpty()) continue
                    val poster = o.optJSONObject("default_thumb")?.optString("src").orEmpty()
                        .ifBlank { o.optString("poster") }
                    add(
                        FilmItem(
                            source = source,
                            id = url,
                            title = title,
                            category = rule.category,
                            note = "站内播放",
                            poster = httpUrl(poster),
                            code = extractFirstCode(title),
                            pageUrl = url,
                        )
                    )
                }
            }.take(30)
        }

        val html = if (rule.ajax) JSONObject(body).optString("html") else body
        val doc = Jsoup.parse(html, endpoint)
        if (doc.selectFirst("#challenge-form, #cf-challenge-running") != null) {
            throw IllegalStateException("站点要求浏览器验证")
        }
        val seen = mutableSetOf<String>()
        return buildList {
            for (card in doc.select(rule.cards)) {
                val link = (if (rule.link.isNotBlank()) card.selectFirst(rule.link) else null)
                    ?: card.takeIf { it.tagName() == "a" && it.hasAttr("href") }
                    ?: continue
                val href = resolveUrl(endpoint, link.attr("href"))
                if (href.isEmpty() || !seen.add(href)) continue
                val img = link.selectFirst("img") ?: card.selectFirst("img")
                val label = if (rule.title.isNotBlank()) card.selectFirst(rule.title) else null
                val rawTitle = listOf(
                    if (rule.name in setOf("JavGuru", "Javtiful")) img?.attr("alt").orEmpty() else "",
                    if (rule.titleAttr.isNotBlank()) link.attr(rule.titleAttr) else "",
                    if (rule.name == "Xvideos") link.attr("title") else "",
                    label?.text().orEmpty(),
                    card.attr("title"),
                    link.attr("title"),
                    link.text(),
                ).firstOrNull { it.isNotBlank() }.orEmpty().removePrefix("Thumbnail for ").trim()
                if (rawTitle.isEmpty()) continue
                val rawPoster = listOf("data-src", "data-original", "data-lazy-src", "data-thumb", "src")
                    .mapNotNull { attr -> img?.attr(attr)?.trim()?.takeIf { it.isNotEmpty() && !it.startsWith("data:") } }
                    .firstOrNull().orEmpty()
                val poster = resolveUrl(endpoint, rawPoster)
                val foundCode = extractFirstCode(rawTitle).ifBlank { extractFirstCode(href) }
                if (code.isNotBlank() && foundCode.isNotBlank() && foundCode != code) continue
                add(
                    FilmItem(
                        source = source,
                        id = href,
                        title = rawTitle,
                        category = rule.category,
                        note = "站内播放",
                        poster = poster,
                        code = foundCode,
                        pageUrl = href,
                    )
                )
            }
        }.take(30)
    }

    fun resolveDetails(film: FilmItem): FilmItem {
        if (film.lines.isNotEmpty()) return film
        if (film.source.kind == "maccms") {
            val sep = if ('?' in film.source.url) "&" else "?"
            for (ac in listOf("detail", "videolist")) {
                val body = runCatching { fetchText("${film.source.url}${sep}ac=$ac&ids=${film.id}") }.getOrNull() ?: continue
                val match = parseMacCmsPayload(film.source, body).firstOrNull { it.lines.isNotEmpty() }
                if (match != null) {
                    return film.copy(
                        title = match.title.ifBlank { film.title },
                        year = match.year.ifBlank { film.year },
                        category = match.category.ifBlank { film.category },
                        note = match.note.ifBlank { film.note },
                        description = match.description.ifBlank { film.description },
                        poster = match.poster.ifBlank { film.poster },
                        lines = match.lines,
                    )
                }
            }
            throw IllegalStateException("该源未返回可播放地址")
        }
        if (film.source.kind == "web" && film.pageUrl.isNotBlank()) {
            return resolveWebFilm(film)
        }
        throw IllegalStateException("暂无可解析的播放线路")
    }

    private fun resolveWebFilm(film: FilmItem): FilmItem {
        val rule = dynamicWebRules[film.source.url] ?: builtInWebRules[film.source.url]
        val resolver = rule?.resolver.orEmpty()
        val streams = mutableListOf<Triple<String, String, String>>() // label, url, referer

        if (resolver == "Animestream") {
            val body = fetchText(film.pageUrl, referer = film.source.url)
            val doc = Jsoup.parse(body, film.pageUrl)
            val epLinks = doc.select(".eplister li a[href]")
            val targets = if (epLinks.isEmpty()) listOf("" to film.pageUrl) else {
                epLinks.reversed().take(24).mapIndexed { idx, el ->
                    val num = el.selectFirst(".epl-num")?.text()?.trim().orEmpty().ifEmpty { "${idx + 1}" }
                    "第${num}集" to resolveUrl(film.pageUrl, el.attr("href"))
                }
            }
            // Resolve first episode directly + let user pick others via quick ok.ru extraction
            val firstTarget = targets.firstOrNull { it.second.isNotBlank() }
            if (firstTarget != null) {
                val epBody = fetchText(firstTarget.second, referer = film.pageUrl)
                extractOkRuStreams(epBody, firstTarget.second).forEach { (lbl, u) ->
                    streams.add(Triple(lbl, u, "https://ok.ru/"))
                }
            }
        } else {
            val body = fetchText(film.pageUrl, referer = film.source.url)
            when (resolver) {
                "Eporner" -> resolveEpornerStreams(body, film.pageUrl, streams)
                "Xvideos" -> resolveXvideosStreams(body, film.pageUrl, streams)
                "Hanime" -> resolveHanimeStreams(body, film.pageUrl, streams)
                else -> resolveGenericWebStreams(body, film.pageUrl, streams)
            }
        }

        if (streams.isEmpty()) {
            throw IllegalStateException("未解析到站内直链，可点击「来源网页」打开原站。")
        }
        val lines = streams.mapIndexed { idx, (lbl, url, _) ->
            LineItem(lbl.ifBlank { "线路 ${idx + 1}" }, listOf(EpisodeItem("正片", url)))
        }
        val refs = streams.associate { (_, url, ref) -> url to ref }
        return film.copy(lines = lines, streamReferers = refs)
    }

    private fun resolveEpornerStreams(body: String, pageUrl: String, out: MutableList<Triple<String, String, String>>) {
        val vid = Regex("""vid\s*=\s*['"]([A-Za-z0-9]+)['"]""").find(body)?.groupValues?.get(1) ?: return
        val hashHex = Regex("""hash\s*=\s*['"]([0-9a-fA-F]{32})['"]""").find(body)?.groupValues?.get(1) ?: return
        val hashBase36 = (0 until 32 step 8).joinToString("") { i ->
            hashHex.substring(i, i + 8).toLong(16).toString(36)
        }
        val xhr = fetchText("https://www.eporner.com/xhr/video/$vid?hash=$hashBase36&fallback=false&embed=false", referer = pageUrl)
        val sources = JSONObject(xhr).optJSONObject("sources")?.optJSONObject("mp4") ?: return
        val keys = sources.keys().asSequence().toList().sortedByDescending {
            Regex("""(\d+)""").find(it)?.groupValues?.get(1)?.toIntOrNull() ?: 0
        }
        for (q in keys) {
            val src = sources.optJSONObject(q)?.optString("src").orEmpty()
            if (httpUrl(src).isNotEmpty()) out.add(Triple("Eporner $q", src, pageUrl))
        }
    }

    private fun resolveXvideosStreams(body: String, pageUrl: String, out: MutableList<Triple<String, String, String>>) {
        val patterns = listOf(
            "Xvideos HLS" to Regex("""setVideoHLS\(\s*['"]([^'"]+)['"]\s*\)"""),
            "Xvideos 高清" to Regex("""setVideoUrlHigh\(\s*['"]([^'"]+)['"]\s*\)"""),
            "Xvideos 标清" to Regex("""setVideoUrlLow\(\s*['"]([^'"]+)['"]\s*\)"""),
        )
        for ((lbl, re) in patterns) {
            val u = httpUrl(re.find(body)?.groupValues?.get(1))
            if (u.isNotEmpty()) out.add(Triple(lbl, u, pageUrl))
        }
    }

    private fun resolveHanimeStreams(body: String, pageUrl: String, out: MutableList<Triple<String, String, String>>) {
        val doc = Jsoup.parse(body, pageUrl)
        for (src in doc.select("video source[src]")) {
            val u = resolveUrl(pageUrl, src.attr("src"))
            val size = src.attr("size").trim()
            if (u.isNotEmpty()) out.add(Triple(if (size.isNotEmpty()) "Hanime ${size}p" else "Hanime MP4", u, pageUrl))
        }
        if (out.isEmpty()) resolveGenericWebStreams(body, pageUrl, out)
    }

    private fun extractOkRuStreams(body: String, pageUrl: String): List<Pair<String, String>> {
        val embeds = mutableListOf<String>()
        Regex("""https?:\\?/\\?/(?:www\.)?(?:ok|odnoklassniki)\.ru\\?/videoembed\\?/[0-9]+""").findAll(body).forEach {
            embeds.add(it.value.replace("\\/", "/"))
        }
        // Also decode base64 option values (Animestream server dropdown)
        val doc = Jsoup.parse(body, pageUrl)
        for (opt in doc.select("select.mirror option[value]")) {
            val v = opt.attr("value").trim()
            if (v.length > 16) {
                runCatching {
                    val decoded = String(android.util.Base64.decode(v, android.util.Base64.DEFAULT))
                    Regex("""https?://(?:www\.)?(?:ok|odnoklassniki)\.ru/videoembed/[0-9]+""").find(decoded)?.value?.let(embeds::add)
                }
            }
        }
        val out = mutableListOf<Pair<String, String>>()
        for (embed in embeds.distinct().take(2)) {
            val html = runCatching { fetchText(embed, referer = pageUrl) }.getOrNull() ?: continue
            val rawOpts = Regex("""data-options="([^"]+)"""").find(html)?.groupValues?.get(1) ?: continue
            val unescaped = org.jsoup.parser.Parser.unescapeEntities(rawOpts, false)
            val metaRaw = JSONObject(unescaped).optJSONObject("flashvars")?.opt("metadata") ?: continue
            val meta = if (metaRaw is String) JSONObject(metaRaw) else metaRaw as? JSONObject ?: continue
            val videos = meta.optJSONArray("videos") ?: continue
            val labels = mapOf("full" to "1080p", "hd" to "720p", "sd" to "480p")
            for (i in videos.length() - 1 downTo 0) {
                val vo = videos.optJSONObject(i) ?: continue
                val q = vo.optString("name").lowercase()
                val label = labels[q] ?: continue
                val u = httpUrl(vo.optString("url"))
                if (u.isNotEmpty()) out.add("OK.ru $label" to u)
            }
            if (out.isNotEmpty()) break
        }
        return out
    }

    private fun resolveGenericWebStreams(body: String, pageUrl: String, out: MutableList<Triple<String, String, String>>) {
        val unpacked = unpackPacker(body)
        val combined = "$body\n$unpacked".replace("\\/", "/")
        val seen = mutableSetOf<String>()
        for (m in mediaUrlRegex.findAll(combined)) {
            val u = m.value
            if (seen.add(u)) {
                val lbl = if (".m3u8" in u.lowercase()) "HLS 高清" else "MP4 直链"
                out.add(Triple(lbl, u, pageUrl))
                if (out.size >= 4) break
            }
        }
        if (out.isEmpty()) {
            val doc = Jsoup.parse(body, pageUrl)
            val iframes = doc.select("iframe[src], iframe[data-src]")
                .mapNotNull { resolveUrl(pageUrl, it.attr("src").ifBlank { it.attr("data-src") }).takeIf(String::isNotBlank) }
                .distinct().take(3)
            for (frameUrl in iframes) {
                val frameBody = runCatching { fetchText(frameUrl, referer = pageUrl) }.getOrNull() ?: continue
                val frameCombined = "$frameBody\n${unpackPacker(frameBody)}".replace("\\/", "/")
                for (m in mediaUrlRegex.findAll(frameCombined)) {
                    val u = m.value
                    if (seen.add(u)) {
                        val lbl = if (".m3u8" in u.lowercase()) "HLS 线路" else "MP4 线路"
                        out.add(Triple(lbl, u, frameUrl))
                        if (out.size >= 4) return
                    }
                }
            }
        }
    }

    fun unpackPacker(html: String): String {
        val sb = StringBuilder()
        for (m in packedRegex.findAll(html)) {
            val payload = m.groupValues[1].replace("\\'", "'").replace("\\\\", "\\")
            val radix = m.groupValues[2].toIntOrNull() ?: continue
            val count = m.groupValues[3].toIntOrNull() ?: continue
            val symtab = m.groupValues[4].split('|')
            if (radix !in 2..62) continue
            val unpacked = Regex("""\b\w+\b""").replace(payload) { tok ->
                val idx = decodeBase(tok.value, radix)
                if (idx in 0 until count && idx < symtab.size && symtab[idx].isNotEmpty()) symtab[idx] else tok.value
            }
            sb.append(unpacked).append('\n')
        }
        return sb.toString()
    }

    private fun decodeBase(token: String, radix: Int): Int {
        val alphabet = "0123456789abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ"
        var value = 0
        for (ch in token) {
            val digit = alphabet.indexOf(ch)
            if (digit < 0 || digit >= radix) return -1
            value = value * radix + digit
        }
        return value
    }

    fun fetchOfficialRepo(repoUrl: String = DEFAULT_REPO_URL): List<RepoPluginEntry> {
        val body = fetchText(repoUrl)
        val root = JSONObject(body)
        val arr = root.optJSONArray("plugins") ?: return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val rel = o.optString("url").trim()
                val dl = resolveUrl(repoUrl, rel)
                add(
                    RepoPluginEntry(
                        id = o.optString("id"),
                        name = o.optString("name"),
                        version = o.optString("version", "1.0.0"),
                        category = o.optString("category", "网页片源"),
                        scope = o.optString("scope", "both"),
                        kind = o.optString("kind", "json_plugin"),
                        description = o.optString("description"),
                        downloadUrl = dl,
                    )
                )
            }
        }
    }

    fun installRepoPlugin(entry: RepoPluginEntry): SourceItem {
        val builtIn = builtInWebRules.values.firstOrNull { it.id == entry.id }
        if (builtIn != null) {
            return SourceItem(
                name = builtIn.name,
                url = builtIn.origin.trimEnd('/') + "/",
                kind = "web",
                category = builtIn.category,
                scope = builtIn.scope,
                enabled = true,
                pluginId = builtIn.id,
            )
        }
        if (entry.kind == "json_plugin" && entry.downloadUrl.isNotBlank()) {
            val body = fetchText(entry.downloadUrl)
            val o = JSONObject(body)
            val origin = o.optString("origin").trimEnd('/')
            val rule = WebSiteRule(
                id = entry.id,
                name = o.optString("name", entry.name),
                origin = origin,
                searchPath = o.optString("search_path"),
                cards = o.optString("cards"),
                link = o.optString("link"),
                title = o.optString("title"),
                searchOrigin = o.optString("search_origin").trimEnd('/'),
                jsonItems = o.optString("json_items"),
                ajax = o.optBoolean("ajax", false),
                zeroBased = o.optBoolean("zero_based", false),
                scope = o.optString("scope", entry.scope),
                category = o.optString("category", entry.category),
                resolver = o.optString("resolver"),
                titleAttr = o.optString("title_attr"),
                trustSearch = o.optBoolean("trust_search", false),
            )
            val key = "$origin/"
            dynamicWebRules[key] = rule
            return SourceItem(rule.name, key, "web", rule.category, rule.scope, true, pluginId = rule.id)
        }
        throw IllegalStateException("该脚本插件暂未提供安卓适配规则")
    }

    private val adultHosts = setOf(
        "155api.com",
        "xingba111.com",
        "91md.me",
        "jkunzyapi.com",
        "beiyong.slapibf.com",
        "slapibf.com",
        "lbapi9.com",
        "apiyutu.com",
        "hsckzy.xyz",
        "apilj.com",
        "javhd.today",
        "jav.guru",
        "javtiful.com",
        "missav.ws",
        "missav.live",
        "www.eporner.com",
        "eporner.com",
        "www.xvideos.com",
        "xvideos.com",
        "hanime1.me",
        "supjav.com",
        "vlxx.sex",
        "www.hentaicity.com",
    )

    private val adultKeywords = listOf(
        "番号", "里番", "成人", "伦理", "18+", "麻豆", "杏吧", "黄色仓库",
        "玉兔", "辣椒", "森林资源", "乐播", "155资源", "jkun", "hentai", "jav", "porn", "xvideos",
    )

    fun isAdultSource(source: SourceItem): Boolean {
        if (source.scope == "code") return true
        val host = runCatching { URI(source.url).host }.getOrNull().orEmpty().lowercase()
        if (host in adultHosts) return true
        val haystack = "${source.name} ${source.category}".lowercase()
        return adultKeywords.any { it in haystack }
    }

    private val probeClient: OkHttpClient by lazy {
        httpClient.newBuilder()
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(6, TimeUnit.SECONDS)
            .build()
    }

    fun probeSource(source: SourceItem): SourceProbe {
        val target = when {
            source.kind == "maccms" -> {
                val sep = if ('?' in source.url) "&" else "?"
                "${source.url}${sep}ac=list&pg=1"
            }
            else -> source.url
        }
        val started = System.nanoTime()
        return runCatching {
            val req = Request.Builder()
                .url(target)
                .header("User-Agent", USER_AGENT)
                .build()
            probeClient.newCall(req).execute().use { resp ->
                val ms = ((System.nanoTime() - started) / 1_000_000L).coerceAtLeast(1L)
                if (resp.code in 200..399) {
                    SourceProbe(ok = true, latencyMs = ms, label = "${ms}ms")
                } else {
                    SourceProbe(ok = false, latencyMs = ms, label = "HTTP ${resp.code}")
                }
            }
        }.getOrElse {
            SourceProbe(ok = false, label = "连接失败")
        }
    }
}
