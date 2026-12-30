package com.tvnha.app

import android.content.Context
import android.content.SharedPreferences

object Prefs {
    const val DEFAULT_YT_UA =
        "Mozilla/5.0 (Linux armeabi-v7a; Android 9) Cobalt/22.lts.3.306369-gold (unlike Gecko) " +
            "v8/8.8.278.17-jit gles Starboard/13, SystemIntegratorName_ATV_7.0_2022/Firmware " +
            "(Brand, Model, Wired) com.google.android.youtube.tv/2.12.08"

    private lateinit var sp: SharedPreferences

    /**
     * Danh sách kênh IPTV có sẵn, kèm đợt thêm vào app ([since]): máy cài mới có đủ; máy đang dùng chỉ được
     * thêm các danh sách của đợt mới hơn, không thêm lại danh sách người dùng đã xoá.
     * iptv-org: dự án mã nguồn mở, chỉ gom kênh phát công khai, miễn phí.
     */
    private class Default(val entry: PlaylistEntry, val since: Int)

    private val DEFAULTS = listOf(
        Default(PlaylistEntry("Bóng đá", "https://thtt.pages.dev/tttt.m3u"), 1),
        Default(PlaylistEntry("Truyền hình", "https://raw.githubusercontent.com/khanh71/All-In-One-IPTV/main/http-iptv.m3u"), 1),
        Default(PlaylistEntry("Việt Nam (iptv-org)", "https://iptv-org.github.io/iptv/countries/vn.m3u"), 2),
        Default(PlaylistEntry("Thiếu nhi (iptv-org)", "https://iptv-org.github.io/iptv/categories/kids.m3u"), 3),
        Default(PlaylistEntry("Thể thao (iptv-org)", "https://iptv-org.github.io/iptv/categories/sports.m3u"), 3),
        Default(PlaylistEntry("Tin tức (iptv-org)", "https://iptv-org.github.io/iptv/categories/news.m3u"), 3),
        Default(PlaylistEntry("Âm nhạc (iptv-org)", "https://iptv-org.github.io/iptv/categories/music.m3u"), 3),
        Default(PlaylistEntry("Phim (iptv-org)", "https://iptv-org.github.io/iptv/categories/movies.m3u"), 4),
        Default(PlaylistEntry("Tài liệu (iptv-org)", "https://iptv-org.github.io/iptv/categories/documentary.m3u"), 4),
    )

    fun init(c: Context) {
        sp = c.getSharedPreferences("tvnha", Context.MODE_PRIVATE)
        addDefaultPlaylists()
    }

    /** Thêm các danh sách mặc định của đợt mới (nối vào sau danh sách hiện có, không đổi danh sách đang xem). */
    private fun addDefaultPlaylists() {
        val latest = DEFAULTS.maxOf { it.since }
        // Cờ của các bản trước: default_playlists_v1 / _v2
        val done = sp.getInt("default_playlists_ver",
            if (sp.getBoolean("default_playlists_v2", false)) 2 else if (sp.getBoolean("default_playlists_v1", false)) 1 else 0)
        if (done >= latest) return
        val current = playlists
        val add = DEFAULTS.filter { it.since > done && current.none { c -> c.url == it.entry.url } }.map { it.entry }
        if (add.isNotEmpty()) playlists = current + add
        sp.edit().putInt("default_playlists_ver", latest).apply()
    }

    var playlistUrl: String
        get() = sp.getString("playlist_url", "")!!
        set(v) = sp.edit().putString("playlist_url", v).apply()

    data class PlaylistEntry(val name: String, val url: String)

    /** Bản đã đọc của [playlists] (được gọi nhiều lần mỗi màn hình, khỏi đọc lại JSON). */
    private var playlistsCache: List<PlaylistEntry>? = null

    /** Các danh sách kênh IPTV người dùng đã thêm. */
    var playlists: List<PlaylistEntry>
        get() = playlistsCache ?: readPlaylists().also { playlistsCache = it }
        set(v) {
            playlistsCache = v.toList()
            val arr = org.json.JSONArray()
            v.forEach { arr.put(org.json.JSONObject().put("name", it.name).put("url", it.url)) }
            sp.edit().putString("playlists", arr.toString()).apply()
        }

    private fun readPlaylists(): List<PlaylistEntry> {
        val raw = sp.getString("playlists", null)
        if (raw == null) {
            // Chuyển dữ liệu từ bản cũ (chỉ 1 link)
            val old = playlistUrl
            return if (old.isBlank()) emptyList() else listOf(PlaylistEntry("Danh sách của tôi", old))
        }
        return try {
            val arr = org.json.JSONArray(raw)
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                PlaylistEntry(o.optString("name"), o.optString("url"))
            }.filter { it.url.isNotBlank() }
        } catch (_: Exception) { emptyList() }
    }

    var activePlaylist: Int
        get() = sp.getInt("active_playlist", 0)
        set(v) = sp.edit().putInt("active_playlist", v).apply()

    /** Danh sách đang dùng (null = chưa thêm danh sách nào). */
    val activeEntry: PlaylistEntry?
        get() = playlists.let { it.getOrNull(activePlaylist) ?: it.firstOrNull() }

    var adBlock: Boolean
        get() = sp.getBoolean("ad_block", true)
        set(v) = sp.edit().putBoolean("ad_block", v).apply()

    var hideShorts: Boolean
        get() = sp.getBoolean("hide_shorts", true)
        set(v) = sp.edit().putBoolean("hide_shorts", v).apply()

    var sponsorBlock: Boolean
        get() = sp.getBoolean("sponsor_block", false)
        set(v) = sp.edit().putBoolean("sponsor_block", v).apply()

    var highQuality: Boolean
        get() = sp.getBoolean("high_quality", false)
        set(v) = sp.edit().putBoolean("high_quality", v).apply()

    /** Số phút không thao tác trước khi bật màn hình chờ; 0 = tắt. */
    var screensaverMinutes: Int
        get() = sp.getInt("screensaver_min", 5)
        set(v) = sp.edit().putInt("screensaver_min", v).apply()

    /** Ảnh nền màn hình chờ lấy từ Bing (false = nền đen). */
    var wallpaper: Boolean
        get() = sp.getBoolean("wallpaper", true)
        set(v) = sp.edit().putBoolean("wallpaper", v).apply()

    var weatherEnabled: Boolean
        get() = sp.getBoolean("weather", true)
        set(v) = sp.edit().putBoolean("weather", v).apply()

    /** Ẩn phim 18+ trong mục Phim (mặc định bật). */
    var hideAdult: Boolean
        get() = sp.getBoolean("hide_adult", true)
        set(v) = sp.edit().putBoolean("hide_adult", v).apply()

    /** Từ khoá tìm phim gần đây (mới nhất trước, tối đa 10). */
    var searchHistory: List<String>
        get() = sp.getString("search_history", "")!!.split('\n').filter { it.isNotBlank() }
        set(v) = sp.edit().putString("search_history", v.take(10).joinToString("\n")).apply()

    fun addSearch(q: String) {
        val k = q.trim().replace('\n', ' ')
        if (k.isEmpty()) return
        searchHistory = listOf(k) + searchHistory.filter { !it.equals(k, ignoreCase = true) }
    }

    /** Bản băm mã PIN để tắt "Ẩn phim 18+" (rỗng = chưa đặt). */
    var adultPinHash: String
        get() = sp.getString("adult_pin", "")!!
        set(v) = sp.edit().putString("adult_pin", v).apply()

    /** Nhập sai PIN nhiều lần: khoá tới thời điểm này (ms). */
    var adultPinLockUntil: Long
        get() = sp.getLong("adult_pin_lock", 0L)
        set(v) = sp.edit().putLong("adult_pin_lock", v).apply()

    /** Mã TMDB của phim 18+ đã biết (danh sách KKPhim + phim tự phát hiện). */
    var adultTmdb: Set<String>
        get() = HashSet(sp.getStringSet("adult_tmdb", emptySet())!!)
        set(v) = sp.edit().putStringSet("adult_tmdb", HashSet(v)).apply()

    /** Lần cuối tải danh sách phim 18+ từ KKPhim (ms). */
    var adultTmdbTime: Long
        get() = sp.getLong("adult_tmdb_time", 0L)
        set(v) = sp.edit().putLong("adult_tmdb_time", v).apply()


    var ytUserAgent: String
        get() = sp.getString("yt_ua", null)?.takeIf { it.isNotBlank() } ?: DEFAULT_YT_UA
        set(v) = sp.edit().putString("yt_ua", v).apply()

    var ytHintShown: Boolean
        get() = sp.getBoolean("yt_hint", false)
        set(v) = sp.edit().putBoolean("yt_hint", v).apply()

    /** Link các kênh IPTV vừa xem, mới nhất trước. */
    val recentChannels: List<String> get() = sp.getString("recent_channels", "")!!.split('\n').filter { it.isNotEmpty() }

    fun addRecentChannel(url: String) =
        sp.edit().putString("recent_channels", (listOf(url) + recentChannels.filter { it != url }).take(30).joinToString("\n")).apply()

    var favorites: Set<String>
        get() = sp.getStringSet("favs", emptySet())!!.toSet()
        set(v) = sp.edit().putStringSet("favs", v).apply()
}
