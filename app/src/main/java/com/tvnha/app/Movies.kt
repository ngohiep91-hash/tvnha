package com.tvnha.app

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException

// ============================================================
//  LỚP INTERFACE CỦA MỤC PHIM
//  Giao diện (MoviesActivity, MovieDetailActivity) chỉ làm việc
//  với các kiểu dữ liệu + interface dưới đây, không biết nguồn.
//  Muốn thêm nguồn: viết một class implement MovieSource rồi
//  trả nó ra trong MovieSources.current().
// ============================================================

data class Movie(
    val id: String,
    val title: String,
    val poster: String?,     // ảnh dọc 2:3
    val backdrop: String?,   // ảnh ngang 16:9
    val year: Int?,
    val badge: String?,      // nhãn nhỏ góc poster, vd "HD", "Tập 12"
    val summary: String?,    // mô tả ngắn cho banner
)

data class MovieRow(val title: String, val items: List<Movie>)

data class Episode(
    val name: String,
    val url: String,
    val referer: String? = null,
    val userAgent: String? = null,
)

data class MovieDetail(
    val movie: Movie,
    val description: String,
    val genres: List<String>,
    val episodes: List<Episode>,
)

/** Hợp đồng cho mọi nguồn phim. Các hàm chạy ở luồng nền, được phép chặn và ném lỗi. */
interface MovieSource {
    val name: String
    fun home(): List<MovieRow>
    fun search(query: String): List<Movie>
    fun detail(id: String): MovieDetail
}

object MovieSources {
    /** Nguồn đang dùng; null = chưa cấu hình. Link .json = danh mục tĩnh, còn lại = Base URL API. */
    fun current(): MovieSource? {
        val u = Prefs.movieCatalogUrl.trim().trimEnd('/')
        if (u.isBlank()) return null
        return if (u.substringBefore('?').endsWith(".json", ignoreCase = true)) JsonCatalogSource(u) else ApiSource(u)
    }
}

// ============================================================
//  Đọc JSON theo định dạng của TV Nhà (dùng chung cho mọi nguồn)
//  Đặc tả: docs/movie-catalog.md
// ============================================================

internal object MovieJson {
    fun JSONObject.str(k: String): String? =
        if (has(k) && !isNull(k)) optString(k).trim().ifEmpty { null } else null

    fun movie(m: JSONObject, fallbackId: String): Movie? {
        val title = m.str("title") ?: return null
        return Movie(
            id = m.str("id") ?: fallbackId, title = title, poster = m.str("poster"), backdrop = m.str("backdrop"),
            year = if (m.has("year")) m.optInt("year").takeIf { it > 0 } else null,
            badge = m.str("badge"), summary = m.str("description"),
        )
    }

    fun detail(m: JSONObject, movie: Movie): MovieDetail {
        val genres = m.optJSONArray("genres")?.let { g -> (0 until g.length()).mapNotNull { g.optString(it).ifBlank { null } } }.orEmpty()
        val eps = ArrayList<Episode>()
        m.optJSONArray("episodes")?.let { e ->
            for (k in 0 until e.length()) {
                val ep = e.optJSONObject(k) ?: continue
                val u = ep.str("url") ?: continue
                eps.add(Episode(ep.str("name") ?: "Tập ${k + 1}", u, ep.str("referer"), ep.str("userAgent")))
            }
        }
        if (eps.isEmpty()) m.str("url")?.let { eps.add(Episode("Xem phim", it, m.str("referer"), m.str("userAgent"))) }
        return MovieDetail(movie, m.str("description").orEmpty(), genres, eps)
    }

    fun items(arr: JSONArray?, prefix: String): List<Movie> {
        if (arr == null) return emptyList()
        val out = ArrayList<Movie>()
        for (j in 0 until arr.length()) {
            val m = arr.optJSONObject(j) ?: continue
            movie(m, "$prefix-$j")?.let { out.add(it) }
        }
        return out
    }

    fun rows(root: JSONObject): List<MovieRow> {
        val rowsJ = root.optJSONArray("rows") ?: return emptyList()
        val out = ArrayList<MovieRow>()
        for (i in 0 until rowsJ.length()) {
            val r = rowsJ.optJSONObject(i) ?: continue
            val items = items(r.optJSONArray("items"), "r$i")
            if (items.isNotEmpty()) out.add(MovieRow(r.str("title") ?: "Phim", items))
        }
        return out
    }
}

// ============================================================
//  Nguồn 1: Base URL API (định dạng TV Nhà)
//    GET {base}/home            -> { "rows": [ { "title", "items": [movie] } ] }
//    GET {base}/search?q=...    -> { "items": [movie] }
//    GET {base}/movie/{id}      -> movie (kèm description, genres, url | episodes)
// ============================================================

class ApiSource(private val base: String) : MovieSource {
    override val name = "Base URL"

    private fun get(path: String) = JSONObject(Http.getText(base + path))

    override fun home() = MovieJson.rows(get("/home"))

    override fun search(query: String): List<Movie> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        return MovieJson.items(get("/search?q=" + java.net.URLEncoder.encode(q, "UTF-8")).optJSONArray("items"), "s")
    }

    override fun detail(id: String): MovieDetail {
        val m = get("/movie/" + java.net.URLEncoder.encode(id, "UTF-8").replace("+", "%20"))
        val movie = MovieJson.movie(m, id) ?: throw IOException("Dữ liệu phim không hợp lệ")
        return MovieJson.detail(m, movie)
    }
}

// ============================================================
//  Nguồn 2: danh mục tĩnh — một file .json chứa toàn bộ phim
// ============================================================

class JsonCatalogSource(private val url: String) : MovieSource {
    override val name = "Danh mục JSON"

    private class Catalog(val rows: List<MovieRow>, val details: Map<String, MovieDetail>)

    private companion object {
        @Volatile var cacheUrl: String? = null
        @Volatile var cache: Catalog? = null
        @Volatile var cacheTime = 0L
        const val MAX_AGE = 30 * 60 * 1000L
    }

    private fun catalog(): Catalog {
        val c = cache
        if (c != null && cacheUrl == url && System.currentTimeMillis() - cacheTime < MAX_AGE) return c
        val root = JSONObject(Http.getText(url))
        val details = LinkedHashMap<String, MovieDetail>()
        val rowsJ = root.optJSONArray("rows") ?: JSONArray()
        for (i in 0 until rowsJ.length()) {
            val arr = rowsJ.optJSONObject(i)?.optJSONArray("items") ?: continue
            for (j in 0 until arr.length()) {
                val m = arr.optJSONObject(j) ?: continue
                val movie = MovieJson.movie(m, "r$i-$j") ?: continue
                if (movie.id !in details) details[movie.id] = MovieJson.detail(m, movie)
            }
        }
        val parsed = Catalog(MovieJson.rows(root), details)
        cache = parsed; cacheUrl = url; cacheTime = System.currentTimeMillis()
        return parsed
    }

    override fun home() = catalog().rows

    override fun search(query: String): List<Movie> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        return catalog().details.values.map { it.movie }.filter { it.title.contains(q, ignoreCase = true) }
    }

    override fun detail(id: String) = catalog().details[id] ?: throw IOException("Không tìm thấy phim")
}
