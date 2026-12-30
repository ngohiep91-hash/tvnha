package com.tvnha.app

data class Channel(
    val name: String,
    val url: String,
    val logo: String?,
    val group: String,
    val referer: String?,
    val userAgent: String?,
    /** Mã kênh trong lịch phát sóng (tvg-id), nếu có. */
    val tvgId: String? = null,
) {
    /** Trận đấu (danh sách bóng đá); null = kênh thường. */
    val match by lazy { Match.parse(name) }
    /** Tên hiện trên màn hình. */
    val label get() = match?.title ?: name
}

/** Đọc playlist M3U/M3U8 chuẩn (EXTINF, EXTVLCOPT, header kiểu "url|Referer=..."). */
object M3uParser {
    private val attrRe = Regex("""([\w-]+)="([^"]*)"""")

    fun parse(text: String): List<Channel> {
        val out = ArrayList<Channel>()
        var name: String? = null
        var logo: String? = null
        var group = ""
        var ref: String? = null
        var ua: String? = null
        var tvgId: String? = null

        for (raw in text.lineSequence()) {
            val line = raw.trim()
            when {
                line.isEmpty() -> Unit
                line.startsWith("#EXTINF", ignoreCase = true) -> {
                    val attrs = attrRe.findAll(line).associate { it.groupValues[1].lowercase() to it.groupValues[2] }
                    val comma = firstCommaOutsideQuotes(line)
                    name = (if (comma >= 0) line.substring(comma + 1).trim() else "").ifBlank { "Kênh không tên" }
                    logo = attrs["tvg-logo"]?.takeIf { it.isNotBlank() }
                    group = attrs["group-title"].orEmpty().trim()
                    ref = attrs["http-referrer"] ?: attrs["http-referer"]
                    ua = attrs["http-user-agent"]
                    tvgId = attrs["tvg-id"]?.trim()?.takeIf { it.isNotEmpty() }
                }
                line.startsWith("#EXTVLCOPT", ignoreCase = true) -> {
                    val kv = line.substringAfter(':')
                    val key = kv.substringBefore('=').trim().lowercase()
                    val value = kv.substringAfter('=', "").trim()
                    when (key) {
                        "http-referrer", "http-referer" -> ref = value
                        "http-user-agent" -> ua = value
                    }
                }
                line.startsWith("#") -> Unit
                else -> {
                    val n = name ?: continue
                    var url = line
                    if ('|' in url) {
                        val opts = url.substringAfter('|')
                        url = url.substringBefore('|')
                        for (p in opts.split('&')) {
                            val k = p.substringBefore('=').trim().lowercase()
                            val v = p.substringAfter('=', "").trim()
                            if (k == "referer" || k == "referrer") ref = v
                            if (k == "user-agent") ua = v
                        }
                    }
                    out.add(Channel(n, url, logo, group, ref?.ifBlank { null }, ua?.ifBlank { null }, tvgId))
                    name = null
                }
            }
        }
        return out
    }

    /** Link lịch phát sóng (XMLTV) ghi ở dòng đầu: #EXTM3U url-tvg="…" hoặc x-tvg-url="…". */
    fun epgUrl(text: String): String? {
        for (raw in text.lineSequence().take(20)) {
            val line = raw.trim()
            if (!line.startsWith("#EXTM3U", ignoreCase = true)) continue
            val attrs = attrRe.findAll(line).associate { it.groupValues[1].lowercase() to it.groupValues[2] }
            val u = (attrs["url-tvg"] ?: attrs["x-tvg-url"])?.split(',')?.map { it.trim() }
                ?.firstOrNull { it.startsWith("http://") || it.startsWith("https://") }
            if (u != null) return u
        }
        return null
    }

    private val noteRe = Regex("""^Updated\s+(\d[\d/:. -]*)$""", RegexOption.IGNORE_CASE)

    /** Dòng ghi chú giờ cập nhật nằm lẫn trong danh sách ("Updated 30/12 10:07") -> "30/12 10:07"; null = kênh thật. */
    fun updatedAt(c: Channel): String? = noteRe.find(c.name.trim())?.groupValues?.get(1)?.trim()

    private fun firstCommaOutsideQuotes(s: String): Int {
        var q = false
        for (i in s.indices) {
            when (s[i]) {
                '"' -> q = !q
                ',' -> if (!q) return i
            }
        }
        return -1
    }
}
