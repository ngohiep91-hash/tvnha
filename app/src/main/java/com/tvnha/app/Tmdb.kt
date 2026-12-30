package com.tvnha.app

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit

/**
 * Tên phim + ảnh (poster, ảnh nền) lấy từ TMDB thay cho của nguồn phim. Tên: chỉ khi TMDB có bản tiếng Việt;
 * không có thì giữ tên tiếng Việt của nguồn (tên gốc của phim Trung/Ấn hiện ra chữ Hán/Tamil, khó đọc — đã thử trên TV).
 * Khoá API gắn lúc build (secret TMDB_API_KEY trên GitHub); không có khoá thì giữ nguyên như cũ.
 * Mỗi phim gọi 1 lần rồi nhớ trên máy, lần sau hiện ngay.
 */
object Tmdb {
    /** Hai tên miền của cùng một máy chủ TMDB. DNS của Viettel trả api.themoviedb.org về 127.0.0.1 nên để sau. */
    private val HOSTS = listOf("https://api.tmdb.org/3", "https://api.themoviedb.org/3")
    private const val IMG = "https://image.tmdb.org/t/p"
    /** Đánh dấu "TMDB không có phim này" trong bộ nhớ, khỏi hỏi lại. */
    private const val NONE = "-"

    /** [title] = tên tiếng Việt trên TMDB (null = TMDB chưa có, giữ tên của nguồn). */
    class Info(val title: String?, val poster: String?, val backdrop: String?)

    private lateinit var sp: SharedPreferences
    private val pool = Executors.newFixedThreadPool(8)
    /** Lượt đang hỏi: nhiều hàng cùng có một phim thì chỉ hỏi một lần. */
    private val pending = ConcurrentHashMap<String, Future<Info?>>()

    // "tmdb2": bản 1.0.17 đã lưu tên gốc (chữ Hán/Tamil) -> bỏ bộ nhớ cũ, hỏi lại theo cách mới
    fun init(c: Context) {
        c.deleteSharedPreferences("tmdb")
        sp = c.getSharedPreferences("tmdb2", Context.MODE_PRIVATE)
    }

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
        return Info(p[0].ifEmpty { null }, p.getOrNull(1)?.ifEmpty { null }, p.getOrNull(2)?.ifEmpty { null })
    }

    /** Hỏi TMDB một phim; lỗi mạng thì không nhớ (lần sau hỏi lại), không có phim thì nhớ là không có. */
    private fun fetch(type: String, id: String): Info? {
        val k = "$type:$id"
        val json = try {
            tryHosts(HOSTS) { JSONObject(Http.getText("$it/$type/$id?api_key=${BuildConfig.TMDB_KEY}&language=vi-VN&append_to_response=translations")) }
        } catch (e: Exception) {
            if (e.message?.startsWith("HTTP 404") == true) sp.edit().putString(k, NONE).apply()
            return null
        }
        val field = if (type == "movie") "title" else "name"
        // Chỉ nhận bản dịch tiếng Việt (trường "title" khi thiếu bản Việt là tên tiếng Anh, không dùng)
        val tr = json.optJSONObject("translations")?.optJSONArray("translations")
        val vi = (0 until (tr?.length() ?: 0)).mapNotNull { tr?.optJSONObject(it) }
            .firstOrNull { it.optString("iso_639_1") == "vi" }?.optJSONObject("data")?.optString(field)?.trim()?.ifEmpty { null }
        fun img(path: String, size: String) = json.optString(path).takeIf { it.startsWith("/") }?.let { "$IMG/$size$it" }
        val info = Info(vi, img("poster_path", "w342"), img("backdrop_path", "w780"))
        if (info.title == null && info.poster == null && info.backdrop == null) { sp.edit().putString(k, NONE).apply(); return null }
        sp.edit().putString(k, listOf(info.title.orEmpty(), info.poster.orEmpty(), info.backdrop.orEmpty()).joinToString("\u0001")).apply()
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
        return list.map(::applyCached)
    }

    /** Còn phim đang hỏi dở (tên về trễ hơn lúc danh sách hiện ra). */
    val busy get() = pending.isNotEmpty()

    /** Thay tên + ảnh bằng bản đã nhớ, không gọi mạng; gọi lại nhiều lần vẫn giữ đúng ảnh dự phòng của nguồn. */
    fun applyCached(m: Movie): Movie {
        val (type, id) = m.tmdbKey?.let(::parse) ?: return m
        return withInfo(m, cached("$type:$id") ?: return m)
    }

    internal fun withInfo(m: Movie, i: Info): Movie {
        val p = i.poster?.takeIf { it != m.poster }
        val b = i.backdrop?.takeIf { it != m.backdrop }
        return m.copy(
            title = i.title ?: m.title,
            poster = p ?: m.poster, posterFallback = if (p != null) m.poster else m.posterFallback,
            backdrop = b ?: m.backdrop, backdropFallback = if (b != null) m.backdrop else m.backdropFallback,
        )
    }

    /** Thử lần lượt các máy chủ; máy chủ đã trả lời mã lỗi ("HTTP 404"…) thì thôi, chỉ đổi khi không kết nối được. */
    internal fun <T> tryHosts(hosts: List<String>, get: (String) -> T): T {
        var err: Exception? = null
        for (h in hosts) try { return get(h) } catch (e: Exception) {
            if (e.message?.startsWith("HTTP ") == true) throw e
            err = e
        }
        throw err!!
    }
}
