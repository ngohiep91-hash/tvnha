package com.tvnha.app

import org.json.JSONArray
import java.net.URLEncoder
import kotlin.math.abs

/** Lời bài hát chạy theo nhạc, lấy từ LRCLIB (kho lời mở, không cần khoá). Chỉ gửi đi tên bài + ca sĩ. */
object Lyrics {
    /** [at] = mili giây bắt đầu câu; [text] rỗng = đoạn nhạc không lời. */
    data class Line(val at: Long, val text: String)

    /** Rỗng = chưa có lời khớp giờ cho bài này. Chạy ở luồng nền. */
    fun find(title: String, artist: String, seconds: Long): List<Line> {
        val track = "track_name=" + enc(songName(title, artist))
        // Ca sĩ ghi khác nhau ("A, B" / "A & B") thì lần hai tìm theo tên bài, rồi tự lọc ca sĩ
        for (q in listOf("$track&artist_name=${enc(artist)}", track)) {
            val hits = JSONArray(Http.getText("https://lrclib.net/api/search?$q"))
            (0 until hits.length()).map { hits.getJSONObject(it) }
                // Lệch thời lượng là bản thu khác: lời sẽ chạy sai giờ
                .filter { !it.isNull("syncedLyrics") && abs(it.optDouble("duration", -99.0) - seconds) <= 4 && sameArtist(artist, it.optString("artistName")) }
                .sortedBy { abs(it.optDouble("duration") - seconds) }
                .forEach { hit -> parse(hit.getString("syncedLyrics")).takeIf { it.isNotEmpty() }?.let { return it } }
        }
        return emptyList()
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    /** "Tên bài (Official Video)", "Tên bài (feat. X)" -> "Tên bài". */
    fun clean(title: String) = title
        .replace(Regex("""\s*[(\[](official|lyric|audio|video|mv|m/v|visualizer|remaster|hd|4k|feat\.|ft\.)[^)\]]*[)\]]""", RegexOption.IGNORE_CASE), "")
        .trim().ifEmpty { title }

    /** Tên video kiểu "Ca sĩ - Tên bài ft. X (M/V)" hoặc "CA SĨ | TÊN BÀI | OFFICIAL MUSIC VIDEO" -> "Tên bài". */
    fun songName(title: String, artist: String): String {
        val t = clean(title).replace(Regex("""\s(feat|ft)\.?\s.*""", RegexOption.IGNORE_CASE), "")
        return t.split(" - ", " | ").map { it.trim() }
            .firstOrNull { it.isNotEmpty() && !sameArtist(it, artist) && !it.startsWith("official", ignoreCase = true) } ?: t
    }

    fun sameArtist(a: String, b: String): Boolean {
        val x = a.lowercase().filter { it.isLetterOrDigit() }
        val y = b.lowercase().filter { it.isLetterOrDigit() }
        return x.isNotEmpty() && y.isNotEmpty() && (x in y || y in x)
    }

    private val stamp = Regex("""\[(\d{1,3}):(\d{1,2}(?:\.\d{1,3})?)]""")

    /** Định dạng .lrc: mỗi dòng có một hoặc nhiều mốc [phút:giây] đứng trước câu hát. */
    fun parse(lrc: String): List<Line> = lrc.lines().flatMap { l ->
        val text = l.replace(stamp, "").trim()
        stamp.findAll(l).map { Line(it.groupValues[1].toLong() * 60_000 + (it.groupValues[2].toDouble() * 1000).toLong(), text) }.toList()
    }.sortedBy { it.at }
}
