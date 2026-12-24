package com.tvnha.app

import org.json.JSONArray
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.Charset
import java.util.zip.GZIPInputStream

/**
 * Phụ đề tiếng Việt từ OpenSubtitles (API REST cũ, không cần khoá) theo mã IMDb.
 *   phim lẻ: /search/imdbid-{số}/sublanguageid-vie
 *   phim bộ: /search/episode-{tập}/imdbid-{số}/season-{mùa}/sublanguageid-vie
 * Dùng khi nguồn phim không có Vietsub sẵn (bản gốc, hoặc phụ đề cứng bị lệch).
 */
object Subtitles {
    private const val API = "https://rest.opensubtitles.org/search"
    /** OpenSubtitles bắt buộc có User-Agent; đây là tên họ cho dùng thử. */
    private const val UA = "TemporaryUserAgent"

    data class Sub(val name: String, val url: String, val encoding: String?, val downloads: Int)

    private fun open(url: String): HttpURLConnection = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 10_000; readTimeout = 15_000
        setRequestProperty("User-Agent", UA)
    }

    /** Tối đa 10 bản .srt, nhiều lượt tải trước. */
    fun search(imdb: String, season: Int?, episode: Int?): List<Sub> {
        val id = imdb.removePrefix("tt").trimStart('0')
        val path = if (season != null && episode != null) "episode-$episode/imdbid-$id/season-$season" else "imdbid-$id"
        val c = open("$API/$path/sublanguageid-vie")
        val arr = try { JSONArray(c.inputStream.bufferedReader().use { it.readText() }) } finally { c.disconnect() }
        return (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
            .filter { it.optString("SubFormat").equals("srt", true) && it.optString("SubDownloadLink").startsWith("https://") }
            .map { Sub(it.optString("SubFileName"), it.optString("SubDownloadLink"), it.optString("SubEncoding").ifBlank { null }, it.optString("SubDownloadsCnt").toIntOrNull() ?: 0) }
            .sortedByDescending { it.downloads }
            .distinctBy { it.name }
            .take(10)
    }

    /** Tải (file .gz), đổi sang UTF-8, lưu vào [dir]; trả file .srt. */
    fun download(sub: Sub, dir: File): File {
        val out = File(dir, "sub-${sub.url.hashCode().toUInt()}.srt")
        if (out.length() > 0) return out
        val c = open(sub.url)
        val bytes = try { GZIPInputStream(c.inputStream).use { it.readBytes() } } finally { c.disconnect() }
        val cs = try { sub.encoding?.let { Charset.forName(it) } } catch (_: Exception) { null } ?: Charsets.UTF_8
        out.writeText(String(bytes, cs).removePrefix("﻿"), Charsets.UTF_8)
        return out
    }
}
