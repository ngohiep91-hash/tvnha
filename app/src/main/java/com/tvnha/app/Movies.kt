package com.tvnha.app

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.Future
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

// ============================================================
//  MỤC PHIM
//  Giao diện (MoviesActivity, MovieDetailActivity) chỉ làm việc
//  với các kiểu dữ liệu + interface dưới đây, không biết nguồn.
// ============================================================

data class Movie(
    val id: String,
    val title: String,
    val poster: String?,     // ảnh dọc 2:3
    val backdrop: String?,   // ảnh ngang 16:9
    val year: Int?,
    val badge: String?,      // nhãn nhỏ góc poster, vd "FHD", "Tập 12"
    val summary: String?,    // dòng mô tả ngắn cho banner
    val posterFallback: String? = null,    // ảnh gốc, chỉ tải khi bản thu nhỏ lỗi
    val backdropFallback: String? = null,
    /** Khoá TMDB để lọc trùng giữa các nguồn ("m:123" phim lẻ, "tv:456:2023" phim bộ + năm); null = không rõ. */
    val tmdbKey: String? = null,
)

/** [key] != null: hàng này tải thêm được bằng CatalogSource.page(key, trang). */
data class MovieRow(val title: String, val items: List<Movie>, val key: String? = null)

enum class EpType {
    /** Link .m3u8 phát thẳng bằng ExoPlayer. */
    HLS,
    /** Link trang nhúng của VSMOV: lúc bấm xem mới đọc ra link .m3u8 (xem [VsmovResolver]). */
    VSMOV,
    /** Trình phát web (BingeAPI) mở trong WebView. */
    WEB,
}

data class Episode(
    val name: String,
    val url: String,
    val type: EpType = EpType.HLS,
    val referer: String? = null,
    val userAgent: String? = null,
)

/** Một nguồn phát (vd "Vietsub", "Thuyết minh") với danh sách tập riêng. */
data class EpisodeServer(val name: String, val episodes: List<Episode>)

data class MovieDetail(
    val movie: Movie,
    val description: String,
    val meta: List<String>,
    val servers: List<EpisodeServer>,
    /** Hàng "Phim tương tự": (khoá hàng dùng với page(), tên thể loại); null = không rõ thể loại. */
    val related: Pair<String, String>? = null,
    /** Mã IMDb ("tt0119643") và mùa (phim bộ) để tìm phụ đề OpenSubtitles. */
    val imdb: String? = null,
    val season: Int? = null,
)

enum class BrowseKind(val path: String, val label: String) { GENRE("the-loai", "Thể loại"), COUNTRY("quoc-gia", "Quốc gia") }

/** Loại phim: đường dẫn danh sách KKPhim + giá trị trường "type" trong dữ liệu. */
enum class MovieType(val label: String, val list: String, val api: String) {
    SINGLE("Phim lẻ", "phim-le", "single"),
    SERIES("Phim bộ", "phim-bo", "series"),
    CARTOON("Hoạt hình", "hoat-hinh", "hoathinh"),
    TV("TV Shows", "tv-shows", "tvshows"),
}

enum class SearchLang(val label: String, val slug: String) {
    VIETSUB("Vietsub", "vietsub"), DUB("Thuyết minh", "thuyet-minh"), VOICE("Lồng tiếng", "long-tieng"),
}

enum class SearchSort(val label: String, val field: String?, val dir: String?) {
    UPDATED("Mới cập nhật", null, null),
    ADDED("Mới thêm vào", "_id", "desc"),
    YEAR_DESC("Năm: mới → cũ", "year", "desc"),
    YEAR_ASC("Năm: cũ → mới", "year", "asc"),
}

/** Một trang kết quả tìm kiếm; [total] = tổng số phim nếu biết chính xác. */
class SearchPage(val items: List<Movie>, val total: Int?)

/**
 * Điều kiện tìm phim. Thể loại / quốc gia lưu dạng (slug, tên hiển thị).
 * [key] biến thành khoá hàng để tải thêm trang qua CatalogSource.page().
 */
data class SearchFilter(
    val keyword: String = "",
    val type: MovieType? = null,
    val category: Pair<String, String>? = null,
    val country: Pair<String, String>? = null,
    val year: Int? = null,
    val lang: SearchLang? = null,
    val sort: SearchSort = SearchSort.UPDATED,
) {
    val isEmpty get() = keyword.isBlank() && type == null && category == null && country == null && year == null && lang == null
    val hasFilters get() = type != null || category != null || country != null || year != null || lang != null || sort != SearchSort.UPDATED
    /** Chỉ từ khoá (+ năm): nguồn không có bộ lọc vẫn tìm được. */
    val basic get() = type == null && category == null && country == null && lang == null && sort == SearchSort.UPDATED

    fun describe(): String = listOfNotNull(
        keyword.trim().takeIf { it.isNotEmpty() }?.let { "\"$it\"" },
        type?.label, category?.second, country?.second, year?.toString(), lang?.label,
        sort.takeIf { it != SearchSort.UPDATED }?.label,
    ).joinToString(" · ")

    fun key(): String {
        fun e(v: String) = java.net.URLEncoder.encode(v, "UTF-8")
        val parts = listOfNotNull(
            "k=" + e(keyword.trim()),
            type?.let { "t=${it.name}" },
            category?.let { "c=" + e(it.first) + "," + e(it.second) },
            country?.let { "n=" + e(it.first) + "," + e(it.second) },
            year?.let { "y=$it" },
            lang?.let { "l=${it.name}" },
            "s=${sort.name}",
        )
        return KEY + parts.joinToString("&")
    }

    companion object {
        const val KEY = "tim?"

        fun parse(key: String): SearchFilter {
            fun d(v: String) = java.net.URLDecoder.decode(v, "UTF-8")
            val m = key.removePrefix(KEY).split('&').filter { '=' in it }
                .associate { it.substringBefore('=') to it.substringAfter('=') }
            fun pair(v: String?) = v?.let { d(it.substringBefore(',')) to d(it.substringAfter(',')) }
            return SearchFilter(
                keyword = d(m["k"].orEmpty()),
                type = m["t"]?.let { t -> MovieType.values().firstOrNull { it.name == t } },
                category = pair(m["c"]),
                country = pair(m["n"]),
                year = m["y"]?.toIntOrNull(),
                lang = m["l"]?.let { l -> SearchLang.values().firstOrNull { it.name == l } },
                sort = m["s"]?.let { x -> SearchSort.values().firstOrNull { it.name == x } } ?: SearchSort.UPDATED,
            )
        }
    }
}

// ============================================================
//  Phần dùng chung cho các API kiểu "OPhim" (KKPhim, VSMOV):
//  cùng dạng JSON cho phim, danh sách tập, thể loại, quốc gia.
//  Các hàm chạy ở luồng nền, được phép chặn và ném lỗi.
// ============================================================

abstract class OphimLikeSource {
    abstract val id: String
    abstract val name: String
    protected abstract fun pageUrl(key: String, page: Int): String
    protected abstract fun searchUrl(q: String): String
    protected abstract fun detailUrl(slug: String): String
    /** Đọc danh sách phim từ một phản hồi danh sách / tìm kiếm. */
    protected abstract fun parseList(root: JSONObject): List<Movie>
    /** Một tập trong server_data -> Episode (null = bỏ qua). */
    protected abstract fun episode(e: JSONObject, index: Int): Episode?
    /** API đặt ảnh dọc ở trường nào (mỗi nguồn một kiểu). */
    protected open val portraitField = "poster_url"
    protected open val landscapeField = "thumb_url"
    /** Cho nguồn đổi link ảnh sang bản nhỏ hơn (mặc định giữ nguyên). */
    protected open fun shrink(url: String?, portrait: Boolean): String? = url

    protected fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")

    protected fun JSONObject.str(k: String): String? =
        if (has(k) && !isNull(k)) optString(k).trim().ifEmpty { null } else null

    protected fun img(path: String?, cdn: String?): String? = when {
        path.isNullOrBlank() -> null
        path.startsWith("http") -> path
        cdn == null -> null
        else -> cdn.trimEnd('/') + "/" + path.trimStart('/')
    }

    /** "Hoàn Tất (16/16)" -> "Full 16/16"; "Full" -> chất lượng (FHD…). */
    private fun badge(m: JSONObject): String? {
        val ep = m.str("episode_current")
        return when {
            ep == null || ep.equals("Full", true) -> m.str("quality")
            ep.startsWith("Hoàn Tất", true) -> "Full " + ep.substring(8).replace("(", "").replace(")", "").trim()
            else -> ep
        }
    }

    /**
     * Khoá lọc trùng giữa các nguồn: "m:123" (phim lẻ) / "tv:456:2023" (phim bộ + năm).
     * Phim bộ dùng năm thay số mùa vì VSMOV thường không ghi mùa; các mùa khác năm nên không bị gộp nhầm.
     */
    private fun tmdbKey(m: JSONObject): String? {
        val t = m.optJSONObject("tmdb") ?: return null
        val id = t.optString("id").trim().takeIf { it.isNotEmpty() && it.all(Char::isDigit) } ?: return null
        return when (t.optString("type")) {
            "movie" -> "m:$id"
            "tv" -> m.optInt("year").takeIf { it > 0 }?.let { "tv:$id:$it" }
            else -> null
        }
    }

    protected fun movie(m: JSONObject, cdn: String?): Movie? {
        val slug = m.str("slug") ?: return null
        val title = m.str("name") ?: return null
        val p = img(m.str(portraitField), cdn)
        val b = img(m.str(landscapeField), cdn)
        val ps = shrink(p, true)
        val bs = shrink(b, false)
        return Movie(
            id = slug, title = title,
            poster = ps, backdrop = bs,
            posterFallback = p.takeIf { it != ps }, backdropFallback = b.takeIf { it != bs },
            year = m.optInt("year").takeIf { it > 0 },
            badge = badge(m),
            summary = listOfNotNull(m.str("origin_name"), m.str("lang"), m.str("quality")).joinToString("  ·  ").ifEmpty { null },
            tmdbKey = tmdbKey(m),
        )
    }

    protected fun items(arr: org.json.JSONArray?, cdn: String?): List<Movie> {
        if (arr == null) return emptyList()
        val hide = Prefs.hideAdult
        return (0 until arr.length()).mapNotNull { i ->
            val m = arr.optJSONObject(i) ?: return@mapNotNull null
            if (hide && AdultFilter.isAdult(m)) null else movie(m, cdn)
        }
    }

    /** Trang tiếp theo của một hàng (trang đầu là 1). Trả rỗng = hết. */
    fun page(key: String, page: Int) = parseList(JSONObject(Http.getText(pageUrl(key, page))))

    /**
     * Mặc định (nguồn không có bộ lọc): chỉ tìm theo từ khoá, lọc năm ngay trên máy.
     * Có bộ lọc khác -> null (bỏ qua nguồn này).
     */
    open fun searchPage(f: SearchFilter, page: Int): SearchPage? {
        val q = f.keyword.trim()
        if (!f.basic || q.isEmpty()) return null
        val root = JSONObject(Http.getText(searchUrl(q) + "&page=$page"))
        var list = parseList(root)
        f.year?.let { y -> list = list.filter { it.year == y } }
        return SearchPage(list, if (f.year == null) total(root) else null)
    }

    /** Tổng số phim từ phần phân trang (KKPhim: data.params.pagination, VSMOV: pagination). */
    protected fun total(root: JSONObject): Int? {
        val r = root.optJSONObject("data") ?: root
        val p = r.optJSONObject("params")?.optJSONObject("pagination") ?: r.optJSONObject("pagination") ?: return null
        return p.optInt("totalItems", -1).takeIf { it >= 0 }
    }

    protected abstract fun browseUrl(kind: BrowseKind): String
    private val browseCache = HashMap<BrowseKind, List<Pair<String, String>>>()

    /** Nước hay xem đưa lên đầu (VSMOV có gần 200 quốc gia). */
    private val topCountries = listOf("viet-nam", "han-quoc", "trung-quoc", "nhat-ban", "thai-lan", "au-my", "my", "anh",
        "dai-loan", "hong-kong", "an-do", "phap")

    /** Thể loại hoặc quốc gia -> (khoá hàng dùng với page(), tên). */
    fun browse(kind: BrowseKind): List<Pair<String, String>> {
        val all = synchronized(browseCache) { browseCache[kind] } ?: run {
            val root = JSONObject(Http.getText(browseUrl(kind)))
            val arr = root.optJSONObject("data")?.optJSONArray("items") ?: root.optJSONArray("items")
            val list = (0 until (arr?.length() ?: 0)).mapNotNull { i ->
                val o = arr!!.optJSONObject(i) ?: return@mapNotNull null
                val slug = o.str("slug") ?: return@mapNotNull null
                "${kind.path}/$slug" to (o.str("name") ?: slug)
            }
            synchronized(browseCache) { browseCache[kind] = list }
            list
        }
        var out = all
        // Đang ẩn phim 18+ thì không hiện thể loại 18+
        if (kind == BrowseKind.GENRE && Prefs.hideAdult) out = out.filter { !it.first.endsWith("/phim-18") }
        if (kind == BrowseKind.COUNTRY) {
            fun rank(k: String) = topCountries.indexOf(k.substringAfter('/')).let { if (it < 0) Int.MAX_VALUE else it }
            out = out.sortedWith(compareBy({ rank(it.first) }, { it.second }))
        }
        return out
    }

    /** Kết quả thô của trang chi tiết ở nguồn này. */
    class Raw(val json: JSONObject, val movie: Movie, val servers: List<EpisodeServer>)

    /** Chi tiết phim theo slug ở nguồn này; null nếu nguồn không có phim đó. */
    fun raw(slug: String): Raw? {
        val root = try { JSONObject(Http.getText(detailUrl(slug))) } catch (e: IOException) {
            if (e.message?.startsWith("HTTP 404") == true) return null else throw e
        }
        val m = root.optJSONObject("movie") ?: return null
        val movie = movie(m, null) ?: return null
        val servers = ArrayList<EpisodeServer>()
        val eps = root.optJSONArray("episodes")
        if (eps != null) for (i in 0 until eps.length()) {
            val s = eps.optJSONObject(i) ?: continue
            val data = s.optJSONArray("server_data") ?: continue
            val list = (0 until data.length()).mapNotNull { j -> data.optJSONObject(j)?.let { episode(it, j) } }
            if (list.isNotEmpty()) servers.add(EpisodeServer(cleanServer(s.str("server_name"), i), list))
        }
        return Raw(m, movie, servers)
    }

    /** Slug khác nhau giữa các nguồn: tìm theo tên gốc rồi khớp đúng mã TMDB. */
    fun findSlug(query: String, tmdbId: String): String? {
        val root = JSONObject(Http.getText(searchUrl(query)))
        val arr = root.optJSONObject("data")?.optJSONArray("items") ?: root.optJSONArray("items") ?: return null
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            if (o.optJSONObject("tmdb")?.optString("id") == tmdbId) return o.str("slug")
        }
        return null
    }

    fun meta(m: JSONObject, movie: Movie): List<String> {
        fun names(k: String): List<String> {
            val a = m.optJSONArray(k) ?: return emptyList()
            return (0 until a.length()).mapNotNull { a.optJSONObject(it)?.str("name") }
        }
        return listOfNotNull(
            movie.year?.toString(), m.str("episode_current"), m.str("time"), m.str("quality"), m.str("lang"),
        ) + names("country").take(1) + names("category").take(3)
    }

    fun description(m: JSONObject) = stripHtml(m.str("content").orEmpty())

    /** Thể loại đầu tiên của phim -> khoá hàng "the-loai/{slug}" để gợi ý phim tương tự. */
    fun related(m: JSONObject): Pair<String, String>? {
        val c = m.optJSONArray("category")?.optJSONObject(0) ?: return null
        val slug = c.str("slug") ?: return null
        return "the-loai/$slug" to (c.str("name") ?: slug)
    }

    /** "#Hà Nội (Vietsub)" -> "Vietsub"; "Vietsub\r\n   #1" -> "Vietsub #1". */
    private fun cleanServer(raw: String?, i: Int): String {
        val s = raw?.replace(Regex("\\s+"), " ")?.trim() ?: return "Nguồn ${i + 1}"
        return Regex("\\(([^)]+)\\)").find(s)?.groupValues?.get(1)?.trim() ?: s.trimStart('#').trim().ifEmpty { "Nguồn ${i + 1}" }
    }

    @Suppress("DEPRECATION")
    private fun stripHtml(s: String): String {
        if (s.isBlank()) return ""
        val sp = if (android.os.Build.VERSION.SDK_INT >= 24) android.text.Html.fromHtml(s, android.text.Html.FROM_HTML_MODE_LEGACY)
        else android.text.Html.fromHtml(s)
        return sp.toString().replace(Regex("\\s+"), " ").trim()
    }
}

// ============================================================
//  KKPhim — https://kkphim.com/api-document
//    GET /v1/api/danh-sach/{loại}?page=&limit=   -> data.items
//    GET /v1/api/tim-kiem?keyword=&limit=          -> data.items
//    GET /phim/{slug}                              -> movie + episodes (có link_m3u8)
//  Ảnh trong /v1/api là đường dẫn tương đối, ghép với data.APP_DOMAIN_CDN_IMAGE.
// ============================================================

object KKPhimSource : OphimLikeSource() {
    override val id = "kkphim"
    override val name = "KKPhim"

    private const val API = "https://phimapi.com"
    private const val CDN = "https://phimimg.com"

    // Khoá hàng dạng "danh-sach/phim-bo", "the-loai/hanh-dong", "quoc-gia/han-quoc"
    override fun pageUrl(key: String, page: Int) =
        "$API/v1/api/${key.substringBefore('/')}/${enc(key.substringAfter('/'))}?page=$page&limit=24"
    override fun browseUrl(kind: BrowseKind) = "$API/${kind.path}"
    override fun searchUrl(q: String) = "$API/v1/api/tim-kiem?keyword=${enc(q)}&limit=60"
    override fun detailUrl(slug: String) = "$API/phim/${enc(slug).replace("+", "%20")}"

    override fun parseList(root: JSONObject): List<Movie> {
        val data = root.optJSONObject("data") ?: return emptyList()
        return items(data.optJSONArray("items"), data.str("APP_DOMAIN_CDN_IMAGE") ?: CDN)
    }

    /**
     * Tìm nâng cao — KKPhim lọc được đủ: thể loại, quốc gia, năm, ngôn ngữ, sắp xếp.
     * Loại phim: không có từ khoá thì dùng danh sách theo loại (lọc ở máy chủ);
     * có từ khoá thì lọc theo trường "type" ngay trên máy.
     */
    override fun searchPage(f: SearchFilter, page: Int): SearchPage {
        val q = f.keyword.trim()
        val type = f.type
        val p = StringBuilder()
        f.category?.let { p.append("&category=").append(enc(it.first)) }
        f.country?.let { p.append("&country=").append(enc(it.first)) }
        f.year?.let { p.append("&year=").append(it) }
        f.lang?.let { p.append("&sort_lang=").append(it.slug) }
        f.sort.field?.let { p.append("&sort_field=").append(it).append("&sort_type=").append(f.sort.dir) }
        val byList = q.isEmpty() && type != null
        val url = if (byList) "$API/v1/api/danh-sach/${type!!.list}?page=$page&limit=36$p"
        else "$API/v1/api/tim-kiem?keyword=${enc(q)}&page=$page&limit=${if (type != null) 64 else 36}$p"
        val root = JSONObject(Http.getText(url))
        val data = root.optJSONObject("data") ?: return SearchPage(emptyList(), 0)
        var arr = data.optJSONArray("items")
        val localType = type != null && !byList
        if (localType && arr != null) {
            val src = arr
            arr = org.json.JSONArray().also { out ->
                for (i in 0 until src.length()) src.optJSONObject(i)?.takeIf { it.optString("type") == type!!.api }?.let { out.put(it) }
            }
        }
        return SearchPage(items(arr, data.str("APP_DOMAIN_CDN_IMAGE") ?: CDN), if (localType) null else total(root))
    }

    override fun episode(e: JSONObject, index: Int): Episode? {
        val url = e.str("link_m3u8") ?: return null
        return Episode(e.str("name") ?: "Tập ${index + 1}", url)
    }
}

// ============================================================
//  VSMOV — https://vsmov.com/api-document
//    GET /api/danh-sach/{loại}?page=       -> items (20 phim/trang)
//    GET /api/the-loai/{thể loại}?page=    -> items
//    GET /api/tim-kiem?keyword=&limit=     -> items
//    GET /api/phim/{slug}                  -> movie + episodes (chỉ có link_embed)
//  Ảnh: poster_url là ảnh NGANG, thumb_url là ảnh DỌC (ngược với KKPhim).
// ============================================================

object VsmovSource : OphimLikeSource() {
    override val id = "vsmov"
    override val name = "VSMOV"

    private const val API = "https://vsmov.com/api"

    override val portraitField = "thumb_url"
    override val landscapeField = "poster_url"

    // Ảnh VSMOV lấy từ TMDB nhưng là bản gốc rất nặng (poster ~400 KB, ảnh nền 4K ~900 KB).
    // Tên file là mã ảnh TMDB (27 ký tự) -> lấy bản đã thu nhỏ từ CDN của TMDB (~60 KB).
    private val tmdbName = Regex("(?:^|/)(?:poster_|thumb_|backdrop_)?([A-Za-z0-9]{27})\\.(?:jpe?g|png|webp)$")

    override fun shrink(url: String?, portrait: Boolean): String? {
        val id = url?.let { tmdbName.find(it)?.groupValues?.get(1) } ?: return url
        return "https://image.tmdb.org/t/p/${if (portrait) "w342" else "w780"}/$id.jpg"
    }

    // Khoá hàng đã gồm đường dẫn ("danh-sach/phim-bo"), chỉ mã hoá phần tên
    override fun pageUrl(key: String, page: Int) =
        "$API/${key.substringBefore('/')}/${enc(key.substringAfter('/'))}?page=$page"
    override fun searchUrl(q: String) = "$API/tim-kiem?keyword=${enc(q)}&limit=60"
    override fun browseUrl(kind: BrowseKind) = "$API/${kind.path}"
    override fun detailUrl(slug: String) = "$API/phim/${enc(slug).replace("+", "%20")}"

    override fun parseList(root: JSONObject): List<Movie> = items(root.optJSONArray("items"), root.str("pathImage"))

    override fun episode(e: JSONObject, index: Int): Episode? {
        val name = e.str("name")?.let { if (it.all(Char::isDigit)) "Tập $it" else it } ?: "Tập ${index + 1}"
        e.str("link_m3u8")?.let { return Episode(name, it) }
        val embed = e.str("link_embed") ?: return null
        return Episode(name, embed, if (VsmovResolver.handles(embed)) EpType.VSMOV else EpType.WEB)
    }
}

/**
 * Trang nhúng VSMOV (https://vN.streamvsmov.com/video/{mã}) không cho link .m3u8 trong API.
 * Link thật: signedMasterUrl trong trang (nếu bật ký URL, có hạn dùng) hoặc {host}/stream/{mã}/master.m3u8.
 * Gọi lúc bấm xem (luồng nền) để link ký luôn còn hạn.
 */
object VsmovResolver {
    private val embedRe = Regex("^(https?://[^/]*streamvsmov\\.com)/video/([\\w-]+)")

    fun handles(url: String) = embedRe.containsMatchIn(url)

    /** Link thẳng, không cần tải trang (VSMOV đang tắt ký URL) — giống auraflix, phát ngay được. */
    fun direct(embed: String): String {
        val m = embedRe.find(embed) ?: return embed
        return "${m.groupValues[1]}/stream/${m.groupValues[2]}/master.m3u8"
    }

    fun resolve(embed: String): String {
        if (!handles(embed)) return embed
        val fallback = direct(embed)
        val html = try { Http.getText(embed) } catch (_: Exception) { return fallback }
        val signedOn = Regex("enableSignedUrl:\\s*true").containsMatchIn(html)
        val signed = Regex("signedMasterUrl:\\s*\"([^\"]+)\"").find(html)?.groupValues?.get(1)
        if (signedOn && signed != null) {
            // Chuỗi trong JS có thể có "\/" hoặc "&"
            return try { org.json.JSONTokener("\"$signed\"").nextValue() as String } catch (_: Exception) { signed.replace("\\/", "/") }
        }
        return fallback
    }
}

/**
 * BingeAPI — https://bingeapi.com/docs/
 * Chỉ là trình phát nhúng (iframe) theo mã TMDB, không có danh mục/tìm kiếm,
 * nên được thêm làm một nguồn phát phụ cho phim đã có mã TMDB.
 *   /embed/movie/{tmdb}            phim lẻ
 *   /embed/tv/{tmdb}/{mùa}/{tập}   phim bộ
 */
/**
 * NguonC — https://phim.nguonc.com/api (như auraflix dùng). Chỉ làm nguồn phát phụ:
 * danh sách phim chậm (~3 giây, 10 phim/trang) nên không trộn vào trang chính.
 * Tập chỉ có trang nhúng (embed*.streamc.xyz, cần Referer) -> phát bằng trình phát web.
 */
object NguoncSource {
    private const val API = "https://phim.nguonc.com/api"
    const val REFERER = "https://phim.nguonc.com/"

    fun isEmbed(url: String) = Regex("^https?://[^/]*streamc\\.xyz/").containsMatchIn(url)

    /** Nguồn phát của phim có mã TMDB [tmdb]: thử cùng slug, không có thì tìm theo tên gốc + năm. */
    fun servers(slug: String, origin: String, year: Int?, tmdb: String): List<EpisodeServer> {
        fun detail(sl: String): JSONObject? = try {
            JSONObject(Http.getText("$API/film/${URLEncoder.encode(sl, "UTF-8").replace("+", "%20")}")).optJSONObject("movie")
        } catch (_: Exception) { null }
        fun matches(m: JSONObject?) = m != null && m.optJSONObject("tmdb")?.optString("id") == tmdb
        val m = detail(slug).takeIf(::matches) ?: run {
            val res = JSONObject(Http.getText("$API/films/search?keyword=${URLEncoder.encode(origin, "UTF-8")}"))
            val items = res.optJSONArray("items") ?: return emptyList()
            (0 until items.length()).asSequence().mapNotNull { items.optJSONObject(it) }
                .filter { it.optString("original_name").equals(origin, true) && (year == null || it.optInt("year") == year) }
                .take(3).mapNotNull { detail(it.optString("slug")) }.firstOrNull(::matches)
        } ?: return emptyList()
        val eps = m.optJSONArray("episodes") ?: return emptyList()
        return (0 until eps.length()).mapNotNull { i ->
            val sv = eps.optJSONObject(i) ?: return@mapNotNull null
            val items = sv.optJSONArray("items") ?: return@mapNotNull null
            val list = (0 until items.length()).mapNotNull { j ->
                val e = items.optJSONObject(j) ?: return@mapNotNull null
                val url = e.optString("embed").takeIf { it.startsWith("http") } ?: return@mapNotNull null
                val n = e.optString("name").ifBlank { "${j + 1}" }
                Episode(if (n.all(Char::isDigit)) "Tập $n" else n, url, EpType.WEB, referer = REFERER)
            }
            val name = sv.optString("server_name").replace(Regex("\\s+"), " ").trim().ifEmpty { "Nguồn ${i + 1}" }
            if (list.isEmpty()) null else EpisodeServer("NguonC · $name", list)
        }
    }
}

/**
 * RoPhim — https://rophim10.tv (cách làm học từ HongTV). Chỉ làm nguồn phát phụ: không có API danh sách phim,
 * nhưng có API tìm kiếm + danh sách tập. Link tập là trang nhúng ".../embed/{máy}/{mã tập}?ts=&sig=";
 * bản .m3u8 sạch quảng cáo (chất lượng cao hơn KKPhim) nằm ở b.cdnx1.tech/playlists/vs_{mã tập}/clean.m3u8.
 * shortcut: tên miền RoPhim hay đổi (rophim10 -> rophim11…), sửa BASE khi nguồn này hết chạy.
 */
object RophimSource {
    private const val BASE = "https://rophim10.tv"
    private val embedId = Regex("/embed/\\d+/(\\d+)")

    fun playlist(embed: String): String? =
        embedId.find(embed)?.groupValues?.get(1)?.let { "https://b.cdnx1.tech/playlists/vs_$it/clean.m3u8" }

    private fun search(q: String): List<JSONObject> {
        val arr = JSONObject(Http.getText("$BASE/api/site/search?q=${URLEncoder.encode(q, "UTF-8")}")).optJSONArray("movies")
            ?: return emptyList()
        return (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
    }

    /**
     * Khớp phim: cùng slug với KKPhim (đa số trùng), không có thì cùng tên gốc + năm (chỉ nhận khi đúng một phim).
     * Tìm theo tên gốc trước, không thấy thì theo tên tiếng Việt (thử với 20 phim: tên tiếng Việt mới ra slug).
     */
    fun servers(slug: String, origin: String, title: String, year: Int?): List<EpisodeServer> {
        fun pick(movies: List<JSONObject>) = movies.firstOrNull { it.optString("slug") == slug }
            ?: movies.filter { it.optString("originName").equals(origin, true) && (year == null || it.optInt("publishYear") == year) }
                .singleOrNull()
        val m = pick(search(origin)) ?: title.takeIf { it != origin }?.let { pick(search(it)) } ?: return emptyList()
        val eps = JSONArray(Http.getText("$BASE/api/site/movies/${m.optInt("id")}/episodes"))
        val byServer = LinkedHashMap<String, MutableList<Episode>>()
        for (i in 0 until eps.length()) {
            val e = eps.optJSONObject(i) ?: continue
            val url = playlist(e.optString("link")) ?: continue
            val server = e.optString("server").ifBlank { "Vietsub" }
            byServer.getOrPut(server) { ArrayList() }.add(Episode(e.optString("name").ifBlank { "Tập ${i + 1}" }, url))
        }
        return byServer.map { (name, list) -> EpisodeServer("RoPhim · $name", list) }
    }
}

object BingeApi {
    private const val BASE = "https://bingeapi.st/embed"
    /** Phụ đề tiếng Việt (lấy thêm từ OpenSubtitles nếu server không có), giao diện tối, app tự lo chuyển tập. */
    private const val OPTS = "sub_lang=vie&sub_os=1&theme=dark&episodes=0&next=0&autonext=0"

    /**
     * Nhiều mạng ở VN chặn bingeapi.st (ngắt ngay lúc bắt tay SSL) -> nguồn hiện ra nhưng không phát được.
     * shortcut: thử kết nối 1 lần mỗi lần mở app, lỗi thì ẩn nguồn tới khi mở lại app.
     */
    private val probe = lazy {
        try {
            (java.net.URL(BASE).openConnection() as java.net.HttpURLConnection).run {
                connectTimeout = 4_000; readTimeout = 4_000; requestMethod = "HEAD"
                setRequestProperty("User-Agent", Http.UA)
                responseCode; disconnect(); true
            }
        } catch (_: Exception) { false }
    }

    fun movieUrl(tmdb: String) = "$BASE/movie/$tmdb?$OPTS"
    fun tvUrl(tmdb: String, season: Int, ep: Int) = "$BASE/tv/$tmdb/$season/$ep?$OPTS"

    /** Dựng server BingeAPI từ khối "tmdb" của phim; số tập lấy theo server đầu tiên. */
    /** Thử kết nối sẵn (luồng nền) để lúc mở phim không phải chờ. */
    fun warm() { probe.value }

    /** [wait] = false: chưa thử xong thì bỏ qua luôn, không chờ. */
    fun server(tmdb: JSONObject, ref: List<Episode>?, wait: Boolean = true): EpisodeServer? {
        val id = tmdb.optString("id").trim().takeIf { it.isNotEmpty() && it.all(Char::isDigit) } ?: return null
        if (!(if (wait) probe.value else probe.isInitialized() && probe.value)) return null
        val name = "BingeAPI · phụ đề"
        return when (tmdb.optString("type")) {
            "movie" -> EpisodeServer(name, listOf(Episode("Full", movieUrl(id), EpType.WEB)))
            "tv" -> {
                val season = tmdb.optInt("season", 1).coerceAtLeast(1)
                val count = ref?.size?.takeIf { it > 0 } ?: return null
                val eps = (0 until count).map { i ->
                    // Lấy số tập trong tên ("Tập 05" -> 5), không có thì theo thứ tự
                    val n = ref[i].name.let { Regex("\\d+").find(it)?.value?.toIntOrNull() } ?: (i + 1)
                    Episode("Tập $n", tvUrl(id, season, n), EpType.WEB)
                }
                EpisodeServer(name, eps)
            }
            else -> null
        }
    }
}

/** Phim bị ẩn vì đang bật "Ẩn phim 18+". */
class HiddenAdultException : IOException("Phim này đã được ẩn (18+).\nCó thể tắt trong Cài đặt → Phim → Ẩn phim 18+.")

/**
 * Nhận biết phim 18+ — nhẹ nhất có thể, không gọi thêm API cho từng phim:
 *  1. KKPhim có thể loại "phim-18", và mỗi phim trong danh sách đã kèm thể loại.
 *  2. VSMOV không có nhãn 18+, nhưng dùng chung mã TMDB với KKPhim -> lấy danh sách mã TMDB
 *     của thể loại "phim-18" bên KKPhim (≈80 phim, vài yêu cầu nhỏ, 1 ngày tải lại 1 lần).
 *  3. Trang chi tiết có từ khoá TMDB ("sexy", "erotic"…) -> phát hiện thêm, nhớ mã TMDB lại
 *     để lần sau ẩn khỏi danh sách.
 */
object AdultFilter {
    private const val CATEGORY = "phim-18"
    private const val MAX_AGE = 24 * 60 * 60 * 1000L
    private val KEYWORDS = setOf(
        "sexy", "sex", "erotic", "erotica", "erotic movie", "erotic thriller", "softcore", "soft porn",
        "pornography", "porn", "nudity", "nudism", "naturism", "risqué", "phim risqué", "lust", "sex with a minor",
        "adult film", "adult content", "sexploitation", "phim 18+", "18+",
    )

    @Volatile private var ids: Set<String>? = null

    private fun known(): Set<String> = ids ?: Prefs.adultTmdb.also { ids = it }

    private fun tmdbId(m: JSONObject): String? =
        m.optJSONObject("tmdb")?.optString("id")?.trim()?.takeIf { it.isNotEmpty() && it.all(Char::isDigit) }

    fun isAdult(m: JSONObject): Boolean {
        m.optJSONArray("category")?.let { a ->
            for (i in 0 until a.length()) if (a.optJSONObject(i)?.optString("slug") == CATEGORY) return true
        }
        tmdbId(m)?.let { if (it in known()) return true }
        m.optJSONArray("keywords")?.let { a ->
            for (i in 0 until a.length()) {
                val k = a.optString(i).trim().lowercase()
                if (k in KEYWORDS || k.contains("erotic") || k.contains("porn") || k.contains("softcore")) return true
            }
        }
        return false
    }

    /** Ghi nhớ mã TMDB của phim vừa phát hiện là 18+. */
    @Synchronized fun remember(m: JSONObject) {
        val id = tmdbId(m) ?: return
        val now = known()
        if (id in now) return
        val next = now + id
        ids = next
        Prefs.adultTmdb = next
    }

    /** Tải lại danh sách mã TMDB phim 18+ từ KKPhim nếu đã quá 1 ngày (chạy ở luồng nền). */
    @Synchronized fun refreshIfStale() {
        if (System.currentTimeMillis() - Prefs.adultTmdbTime < MAX_AGE) return
        try {
            val found = HashSet<String>()
            var page = 1
            var pages = 1
            while (page <= pages && page <= 10) {
                val data = JSONObject(Http.getText("https://phimapi.com/v1/api/the-loai/$CATEGORY?page=$page&limit=64"))
                    .optJSONObject("data") ?: break
                val arr = data.optJSONArray("items") ?: break
                for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { tmdbId(it) }?.let { found.add(it) }
                pages = data.optJSONObject("params")?.optJSONObject("pagination")?.optInt("totalPages", 1) ?: 1
                page++
            }
            if (found.isEmpty()) return
            val next = known() + found   // giữ cả phim tự phát hiện trước đó
            ids = next
            Prefs.adultTmdb = next
            Prefs.adultTmdbTime = System.currentTimeMillis()
        } catch (_: Exception) {
            // Mất mạng: dùng danh sách đã lưu, lần sau thử lại
        }
    }
}

// ============================================================
//  Kho phim gộp: trộn KKPhim + VSMOV ở trang chính, tìm kiếm, thể loại;
//  lọc trùng theo slug và mã TMDB. Mở phim -> lấy tập từ mọi nguồn,
//  người dùng chọn nguồn phát ("KKPhim · Vietsub", "VSMOV · Vietsub #1", "BingeAPI · phụ đề").
// ============================================================

object CatalogSource {
    /** Các nguồn theo thứ tự ưu tiên (thông tin phim lấy từ nguồn đầu tiên có phim). */
    private val sources: List<OphimLikeSource> = listOf(KKPhimSource, VsmovSource)
    /** Việc của từng nguồn (each). */
    private val pool = Executors.newFixedThreadPool(6)
    /** Riêng cho các hàng Trang chủ: mỗi hàng lại chờ việc trong [pool], dùng chung sẽ kẹt hết luồng. */
    private val rowPool = Executors.newFixedThreadPool(6)

    /**
     * Khoá hàng: "danh-sach/phim-bo" = cùng đường dẫn ở mọi nguồn;
     * hoặc riêng từng nguồn: "kkphim=danh-sach/hoat-hinh;vsmov=the-loai/hoat-hinh".
     */
    private val rows = listOf(
        "danh-sach/phim-moi-cap-nhat" to "Mới cập nhật",
        "danh-sach/phim-chieu-rap" to "Phim chiếu rạp",
        "danh-sach/phim-bo" to "Phim bộ",
        "danh-sach/phim-le" to "Phim lẻ",
        "kkphim=danh-sach/hoat-hinh;vsmov=the-loai/hoat-hinh" to "Hoạt hình",
        "kkphim=danh-sach/tv-shows" to "TV Shows",
    )

    private fun paths(key: String): List<Pair<OphimLikeSource, String>> =
        if ('=' !in key) sources.map { it to key }
        else key.split(';').mapNotNull { part ->
            val src = sources.firstOrNull { it.id == part.substringBefore('=') } ?: return@mapNotNull null
            src to part.substringAfter('=')
        }

    /** Chạy song song cho từng nguồn; nguồn lỗi thì bỏ qua, lỗi hết mới báo. */
    private fun <T> each(jobs: List<() -> T>): List<T> {
        val fs = jobs.map { pool.submit(Callable { it() }) }
        var err: Throwable? = null
        val out = fs.mapNotNull { f -> try { f.get(30, TimeUnit.SECONDS) } catch (e: Exception) { err = e.cause ?: e; null } }
        if (out.isEmpty() && err != null) throw err!!
        return out
    }

    /** Trộn xen kẽ các danh sách, bỏ phim trùng (cùng slug hoặc cùng mã TMDB). */
    private fun merge(lists: List<List<Movie>>): List<Movie> {
        val ids = HashSet<String>()
        val tmdb = HashSet<String>()
        val out = ArrayList<Movie>()
        val max = lists.maxOfOrNull { it.size } ?: 0
        for (i in 0 until max) for (l in lists) {
            val m = l.getOrNull(i) ?: continue
            if (m.id in ids || (m.tmdbKey != null && m.tmdbKey in tmdb)) continue
            ids.add(m.id); m.tmdbKey?.let { tmdb.add(it) }
            out.add(m)
        }
        return out
    }

    /** Thanh menu: mọi hàng trừ "Mới cập nhật" (đã có ở Trang chủ). */
    val sections get() = rows.drop(1)

    /** Trang tiếp theo của một hàng (trang đầu là 1). Trả rỗng = hết. */
    fun page(key: String, page: Int): List<Movie> =
        if (key.startsWith(SearchFilter.KEY)) searchPage(SearchFilter.parse(key), page).items
        else Tmdb.enrich(merge(each(paths(key).map { (src, path) -> { src.page(path, page) } })))

    /** Tìm ở mọi nguồn lọc được, trộn kết quả; tổng số chỉ chính xác khi có đúng một nguồn trả về. */
    fun searchPage(f: SearchFilter, page: Int): SearchPage {
        if (Prefs.hideAdult) AdultFilter.refreshIfStale()
        val res = each(sources.map { src -> { src.searchPage(f, page) } }).filterNotNull()
        return SearchPage(Tmdb.enrich(merge(res.map { it.items })), res.singleOrNull()?.total)
    }

    fun home(): List<MovieRow> {
        if (Prefs.hideAdult) AdultFilter.refreshIfStale()
        val jobs = rows.map { (key, title) -> Triple(key, title, rowPool.submit(Callable { page(key, 1) })) }
        var err: Throwable? = null
        val out = jobs.mapNotNull { (key, title, f) ->
            try { f.get(40, TimeUnit.SECONDS).takeIf { it.isNotEmpty() }?.let { MovieRow(title, it, key) } }
            catch (e: Exception) { err = e.cause ?: e; null }
        }
        if (out.isEmpty() && err != null) throw err!!
        return out
    }

    /**
     * Chi tiết phim tải theo 2 bước (giống auraflix): [quick] = các nguồn có cùng slug, hiện ngay;
     * [full] = thêm nguồn phải tìm theo tên gốc + mã TMDB và BingeAPI, về sau thì bổ sung.
     */
    class DetailLoad(val quick: Future<MovieDetail>, val full: Future<MovieDetail>) {
        val at = System.currentTimeMillis()
        fun failed() = quick.isDone && runCatching { quick.get() }.isFailure
    }

    private class Found(
        val raws: Map<OphimLikeSource, OphimLikeSource.Raw?>,
        val primary: OphimLikeSource.Raw,
        /** Nguồn phát phụ tìm ở bước đủ (RoPhim, NguonC). */
        val extraServers: List<EpisodeServer> = emptyList(),
    )

    /** Chỉ chờ mạng (không tính toán nặng) nên cho luồng tuỳ ý; lượt tải sẵn đã được giãn ra ở giao diện. */
    private val detailExec = Executors.newCachedThreadPool()
    /** Chi tiết đã / đang tải, nhớ 30 phim gần nhất trong 10 phút (tập mới vẫn kịp cập nhật). */
    private val loads = object : LinkedHashMap<String, DetailLoad>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, DetailLoad>?) = size > 30
    }

    init { detailExec.execute { BingeApi.warm() } }

    /** Bắt đầu tải (hoặc lấy lại lượt đã tải) chi tiết phim [id]. Gọi khi focus thẻ để tải sẵn. */
    fun load(id: String): DetailLoad = synchronized(loads) {
        loads[id]?.takeIf { System.currentTimeMillis() - it.at < 10 * 60_000 && !it.failed() }?.let { return it }
        val found = detailExec.submit(Callable { find(id) })
        DetailLoad(
            detailExec.submit(Callable { build(await(found), quick = true) }),
            detailExec.submit(Callable { build(more(await(found)), quick = false) }),
        ).also { loads[id] = it }
    }

    /** Chờ kết quả, trả lỗi gốc (vd [HiddenAdultException]) thay vì lỗi bọc của Future. */
    fun <T> await(f: Future<T>): T = try { f.get() } catch (e: ExecutionException) {
        var c: Throwable = e
        while (c is ExecutionException && c.cause != null) c = c.cause!!
        throw c
    }

    /** 1. Hỏi cùng slug ở mọi nguồn (song song). */
    private fun find(id: String): Found {
        val raws = each(sources.map { src -> { src to (try { src.raw(id) } catch (_: Exception) { null }) } }).toMap()
        val primary = sources.firstNotNullOfOrNull { raws[it] } ?: throw IOException("Không tìm thấy phim")
        return Found(raws, primary)
    }

    /** 2. Nguồn chưa có (slug khác): tìm theo tên gốc + mã TMDB (song song). */
    private fun more(f: Found): Found {
        val tm = f.primary.json.optJSONObject("tmdb")?.optString("id")?.takeIf { it.isNotBlank() }
        val origin = f.primary.json.optString("origin_name").ifBlank { f.primary.movie.title }
        val year = f.primary.movie.year
        val slug = f.primary.json.optString("slug")
        // RoPhim, NguonC chạy song song với việc tìm ở các nguồn còn thiếu; NguonC và các nguồn kia cần mã TMDB để khớp
        fun job(work: () -> List<EpisodeServer>) = pool.submit(Callable { try { work() } catch (_: Exception) { emptyList() } })
        val ro = job { RophimSource.servers(slug, origin, f.primary.movie.title, year) }
        val nc = tm?.let { t -> job { NguoncSource.servers(slug, origin, year, t) } }
        val missing = if (tm == null) emptyList() else sources.filter { f.raws[it] == null }
        val extra = if (missing.isEmpty()) emptyList()
        else each(missing.map { src -> { src to (try { src.findSlug(origin, tm!!)?.let { src.raw(it) } } catch (_: Exception) { null }) } })
        fun get(fu: java.util.concurrent.Future<List<EpisodeServer>>?) = try { fu?.get(30, TimeUnit.SECONDS).orEmpty() } catch (_: Exception) { emptyList() }
        // Nguồn phát thẳng (.m3u8) đứng trước nguồn web
        return Found(f.raws + extra.toMap(), f.primary, get(ro) + get(nc))
    }

    private fun build(f: Found, quick: Boolean): MovieDetail {
        val found = f.raws
        val primary = f.primary
        // 3. Ẩn 18+: xét thông tin của mọi nguồn (KKPhim có thể loại, VSMOV có từ khoá)
        if (Prefs.hideAdult) found.values.filterNotNull().firstOrNull { AdultFilter.isAdult(it.json) }?.let {
            found.values.filterNotNull().forEach { r -> AdultFilter.remember(r.json) }
            throw HiddenAdultException()
        }
        // 4. Danh sách nguồn phát: "KKPhim · Vietsub", "VSMOV · Vietsub #1", … + BingeAPI
        val servers = ArrayList<EpisodeServer>()
        for (src in sources) found[src]?.servers?.forEach { servers.add(EpisodeServer("${src.name} · ${it.name}", it.episodes)) }
        servers.addAll(f.extraServers)
        primary.json.optJSONObject("tmdb")?.let { BingeApi.server(it, servers.firstOrNull()?.episodes, wait = !quick) }?.let { servers.add(it) }
        val desc = sources.firstNotNullOfOrNull { s -> found[s]?.let { s.description(it.json) }?.takeIf { it.isNotBlank() } }.orEmpty()
        val src0 = sources.first { found[it] === primary }
        val related = sources.firstNotNullOfOrNull { s -> found[s]?.let { s.related(it.json) } }
        val imdb = sources.firstNotNullOfOrNull { s -> found[s]?.json?.optJSONObject("imdb")?.optString("id")?.takeIf { it.startsWith("tt") } }
        val tmdb = primary.json.optJSONObject("tmdb")
        val season = if (tmdb?.optString("type") == "tv") tmdb.optInt("season", 1).coerceAtLeast(1) else null
        return MovieDetail(Tmdb.enrich(listOf(primary.movie)).first(), desc, src0.meta(primary.json, primary.movie), servers, related, imdb, season)
    }
}
