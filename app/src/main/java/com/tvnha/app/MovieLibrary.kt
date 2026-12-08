package com.tvnha.app

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

/**
 * Phim của riêng người dùng (lưu trên máy):
 *  - "Xem tiếp": phim đang xem dở, mới nhất đứng đầu, kèm tập + tiến độ để vẽ thanh dưới poster.
 *  - "Danh sách của tôi": phim đã lưu (giữ OK trên poster, hoặc nút ở trang chi tiết).
 */
object MovieLibrary {
    private const val MAX_RECENT = 20
    private const val MAX_FAV = 200

    private lateinit var sp: SharedPreferences

    fun init(c: Context) {
        sp = c.getSharedPreferences("library", Context.MODE_PRIVATE)
    }

    /** Một phim trong "Xem tiếp". [episode] = "Tập 5" (rỗng với phim lẻ), [progress] 0..1. */
    class Recent(val movie: Movie, val episode: String, val progress: Float)

    // ---------- Xem tiếp ----------

    fun recent(): List<Recent> = read("recent").mapNotNull { o ->
        val m = movieOf(o) ?: return@mapNotNull null
        Recent(m, o.optString("ep"), o.optDouble("p", 0.0).toFloat())
    }

    fun progressOf(id: String): Recent? = recent().firstOrNull { it.movie.id == id }

    /** Bắt đầu xem một phim: đưa lên đầu hàng "Xem tiếp". */
    fun touch(m: Movie, episode: String) {
        val old = read("recent").firstOrNull { it.optString("id") == m.id }
        val o = jsonOf(m).put("ep", episode).put("p", if (old?.optString("ep") == episode) old.optDouble("p", 0.0) else 0.0)
        write("recent", listOf(o) + read("recent").filter { it.optString("id") != m.id }, MAX_RECENT)
    }

    /** Cập nhật tập + tiến độ của phim đang xem (không đổi thứ tự). */
    fun progress(id: String, episode: String, pos: Long, dur: Long) {
        if (dur <= 0) return
        val list = read("recent")
        val o = list.firstOrNull { it.optString("id") == id } ?: return
        o.put("ep", episode).put("p", (pos.toDouble() / dur).coerceIn(0.0, 1.0))
        write("recent", list, MAX_RECENT)
    }

    /** Xem hết phim (tập cuối): bỏ khỏi "Xem tiếp". */
    fun finish(id: String) = write("recent", read("recent").filter { it.optString("id") != id }, MAX_RECENT)

    // ---------- Danh sách của tôi ----------

    fun favorites(): List<Movie> = read("fav").mapNotNull { movieOf(it) }

    fun isFavorite(id: String) = read("fav").any { it.optString("id") == id }

    /** Thêm / bỏ; trả về true nếu vừa thêm. */
    fun toggleFavorite(m: Movie): Boolean {
        val list = read("fav")
        if (list.any { it.optString("id") == m.id }) {
            write("fav", list.filter { it.optString("id") != m.id }, MAX_FAV)
            return false
        }
        write("fav", listOf(jsonOf(m)) + list, MAX_FAV)
        return true
    }

    /** Dấu vân tay để biết hai hàng của mình có đổi không (khỏi vẽ lại thừa). */
    fun signature(): String = sp.getString("recent", "") + "#" + sp.getString("fav", "")

    // ---------- Lưu trữ ----------

    private fun read(key: String): List<JSONObject> = try {
        val a = JSONArray(sp.getString(key, "[]"))
        (0 until a.length()).mapNotNull { a.optJSONObject(it) }
    } catch (_: Exception) { emptyList() }

    private fun write(key: String, list: List<JSONObject>, max: Int) {
        val a = JSONArray()
        list.take(max).forEach { a.put(it) }
        sp.edit().putString(key, a.toString()).apply()
    }

    private fun jsonOf(m: Movie) = JSONObject()
        .put("id", m.id).put("t", m.title)
        .putOpt("po", m.poster).putOpt("bd", m.backdrop).putOpt("y", m.year)
        .putOpt("s", m.summary).putOpt("pf", m.posterFallback).putOpt("bf", m.backdropFallback)
        .putOpt("tm", m.tmdbKey)

    private fun JSONObject.str(k: String) = if (has(k) && !isNull(k)) optString(k).takeIf { it.isNotBlank() } else null

    private fun movieOf(o: JSONObject): Movie? {
        val id = o.str("id") ?: return null
        return Movie(
            id = id, title = o.optString("t"), poster = o.str("po"), backdrop = o.str("bd"),
            year = if (o.has("y")) o.optInt("y") else null, badge = null, summary = o.str("s"),
            posterFallback = o.str("pf"), backdropFallback = o.str("bf"), tmdbKey = o.str("tm"),
        )
    }
}
