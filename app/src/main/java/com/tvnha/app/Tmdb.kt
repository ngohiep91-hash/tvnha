package com.tvnha.app

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit

/**
 * Tên phim + ảnh (poster, ảnh nền) lấy từ TMDB thay cho của nguồn phim: tên tiếng Việt, chưa có bản Việt thì tên gốc.
 * Khoá API gắn lúc build (secret TMDB_API_KEY trên GitHub); không có khoá thì giữ nguyên như cũ.
 * Mỗi phim gọi 1 lần rồi nhớ trên máy, lần sau hiện ngay.
 */
object Tmdb {
    private const val API = "https://api.themoviedb.org/3"
    private const val IMG = "https://image.tmdb.org/t/p"
    /** Đánh dấu "TMDB không có phim này" trong bộ nhớ, khỏi hỏi lại. */
    private const val NONE = "-"

    class Info(val title: String, val poster: String?, val backdrop: String?)

    private lateinit var sp: SharedPreferences
    private val pool = Executors.newFixedThreadPool(8)
    /** Lượt đang hỏi: nhiều hàng cùng có một phim thì chỉ hỏi một lần. */
    private val pending = ConcurrentHashMap<String, Future<Info?>>()

    fun init(c: Context) { sp = c.getSharedPreferences("tmdb", Context.MODE_PRIVATE) }

    private val enabled get() = BuildConfig.TMDB_KEY.isNotEmpty()

    /** "m:123" -> ("movie", "123"); "tv:456:2023" -> ("tv", "456"). */
    private fun parse(tmdbKey: String): Pair<String, String>? {
        val p = tmdbKey.split(':')
        return when (p.getOrNull(0)) {
            "m" -> p.getOrNull(1)?.let { "movie" to it }
            "tv" -> p.getOrNull(1)?.let { "tv" to it }
            else -> null
        }
    }

    private fun cached(k: String): Info? = decode(sp.getString(k, null) ?: return null)

    private fun decode(s: String): Info? {
        if (s == NONE) return null
        val p = s.split('\u0001')
        return Info(p[0], p.getOrNull(1)?.ifEmpty { null }, p.getOrNull(2)?.ifEmpty { null })
    }

    /** Hỏi TMDB một phim; lỗi mạng thì không nhớ (lần sau hỏi lại), không có phim thì nhớ là không có. */
    private fun fetch(type: String, id: String): Info? {
        val k = "$type:$id"
        val json = try {
            JSONObject(Http.getText("$API/$type/$id?api_key=${BuildConfig.TMDB_KEY}&language=vi-VN&append_to_response=translations"))
        } catch (e: IOException) {
            if (e.message?.startsWith("HTTP 404") == true) sp.edit().putString(k, NONE).apply()
            return null
        }
        val field = if (type == "movie") "title" else "name"
        // Có bản dịch tiếng Việt thì dùng; không có thì TMDB trả tên tiếng Anh -> dùng tên gốc thay vào
        val tr = json.optJSONObject("translations")?.optJSONArray("translations")
        val vi = (0 until (tr?.length() ?: 0)).mapNotNull { tr?.optJSONObject(it) }
            .firstOrNull { it.optString("iso_639_1") == "vi" }?.optJSONObject("data")?.optString(field)?.trim()
        val title = vi?.takeIf { it.isNotEmpty() } ?: json.optString("original_$field").trim().ifEmpty { json.optString(field).trim() }
        if (title.isEmpty()) { sp.edit().putString(k, NONE).apply(); return null }
        fun img(path: String, size: String) = json.optString(path).takeIf { it.startsWith("/") }?.let { "$IMG/$size$it" }
        val info = Info(title, img("poster_path", "w342"), img("backdrop_path", "w780"))
        sp.edit().putString(k, listOf(info.title, info.poster.orEmpty(), info.backdrop.orEmpty()).joinToString("\u0001")).apply()
        return info
    }

    /**
     * Đổi tên + ảnh của các phim sang TMDB. Phim chưa có trong bộ nhớ thì hỏi song song, chờ chung tối đa [waitMs];
     * phim hỏi chưa kịp thì giữ như cũ lần này (lượt hỏi vẫn chạy tiếp và được nhớ cho lần sau). Chạy ở luồng nền.
     */
    fun enrich(list: List<Movie>, waitMs: Long = 1_500): List<Movie> {
        if (!enabled || list.isEmpty()) return list
        val jobs = list.map { m ->
            val (type, id) = m.tmdbKey?.let(::parse) ?: return@map null
            val k = "$type:$id"
            if (sp.contains(k)) return@map null
            pending.computeIfAbsent(k) { pool.submit<Info?> { try { fetch(type, id) } finally { pending.remove(k) } } }
        }
        val deadline = System.currentTimeMillis() + waitMs
        jobs.forEach { f ->
            try { f?.get((deadline - System.currentTimeMillis()).coerceAtLeast(0), TimeUnit.MILLISECONDS) } catch (_: Exception) { }
        }
        return list.map { m ->
            val (type, id) = m.tmdbKey?.let(::parse) ?: return@map m
            val info = cached("$type:$id") ?: return@map m
            m.copy(
                title = info.title,
                poster = info.poster ?: m.poster, posterFallback = if (info.poster != null) m.poster else m.posterFallback,
                backdrop = info.backdrop ?: m.backdrop, backdropFallback = if (info.backdrop != null) m.backdrop else m.backdropFallback,
            )
        }
    }
}
