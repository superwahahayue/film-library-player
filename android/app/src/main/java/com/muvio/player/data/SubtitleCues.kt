package com.muvio.player.data

import android.content.Context
import android.net.Uri

data class SubtitleCue(
    val startMs: Long,
    val endMs: Long,
    val text: String,
)

object SubtitleCues {
    private val arrowRegex = Regex("""([0-9:.]+,[0-9]{1,3}|[0-9:.]+\.[0-9]{1,3})\s*-->\s*([0-9:.]+,[0-9]{1,3}|[0-9:.]+\.[0-9]{1,3})""")
    private val tagRegex = Regex("""<[^>]+>""")

    fun load(context: Context, uri: Uri): List<SubtitleCue> = runCatching {
        val raw = context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
            ?: return emptyList()
        parse(raw)
    }.getOrDefault(emptyList())

    fun parse(raw: String): List<SubtitleCue> {
        val normalized = raw.removePrefix("\uFEFF").replace("\r\n", "\n").replace('\r', '\n')
        val blocks = normalized.split(Regex("""\n\s*\n"""))
        val cues = ArrayList<SubtitleCue>(blocks.size)
        for (block in blocks) {
            val lines = block.lines().map { it.trim() }.filter { it.isNotEmpty() }
            if (lines.isEmpty()) continue
            val timeLineIdx = lines.indexOfFirst { it.contains("-->") }
            if (timeLineIdx < 0) continue
            val match = arrowRegex.find(lines[timeLineIdx]) ?: continue
            val start = parseTimestampMs(match.groupValues[1]) ?: continue
            val end = parseTimestampMs(match.groupValues[2]) ?: continue
            if (end <= start) continue
            val content = lines.drop(timeLineIdx + 1)
                .joinToString("\n") { tagRegex.replace(it, "").trim() }
                .trim()
            if (content.isNotEmpty()) {
                cues.add(SubtitleCue(start, end, content))
            }
        }
        return cues.sortedBy { it.startMs }
    }

    fun activeText(cues: List<SubtitleCue>, positionMs: Long, offsetMs: Long): String {
        if (cues.isEmpty()) return ""
        val target = (positionMs - offsetMs).coerceAtLeast(0L)
        var lo = 0
        var hi = cues.lastIndex
        var candidate = -1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (cues[mid].startMs <= target) {
                candidate = mid
                lo = mid + 1
            } else {
                hi = mid - 1
            }
        }
        if (candidate < 0) return ""
        for (i in candidate downTo (candidate - 3).coerceAtLeast(0)) {
            val c = cues[i]
            if (target in c.startMs until c.endMs) return c.text
        }
        return ""
    }

    private fun parseTimestampMs(token: String): Long? = runCatching {
        val clean = token.trim().replace(',', '.')
        val dot = clean.lastIndexOf('.')
        if (dot < 0) return null
        val msPart = clean.substring(dot + 1).padEnd(3, '0').take(3).toLong()
        val hms = clean.substring(0, dot).split(':')
        val sec = when (hms.size) {
            3 -> hms[0].toLong() * 3600L + hms[1].toLong() * 60L + hms[2].toLong()
            2 -> hms[0].toLong() * 60L + hms[1].toLong()
            else -> return null
        }
        sec * 1000L + msPart
    }.getOrNull()
}
