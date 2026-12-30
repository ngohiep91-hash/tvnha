package com.tvnha.app

import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/** Nhạc lưu trên máy: bài yêu thích, nghe gần đây, bài đã tải về; kèm lựa chọn lặp lại + âm thanh. Gọi từ luồng giao diện. */
object MusicLibrary {
    private const val FAV = "fav"
    private const val RECENT = "recent"
    private const val DOWN = "down"
    private const val CHUNK = 1024 * 1024L

    private lateinit var app: Context
    private lateinit var sp: SharedPreferences
    private val dir get() = File(app.filesDir, "music")

    fun init(c: Context) {
        app = c.applicationContext
        sp = c.getSharedPreferences("music", Context.MODE_PRIVATE)
    }

    val favorites get() = read(FAV)
    val recent get() = read(RECENT)
    val downloads get() = read(DOWN)

    /** 0 = tắt, 1 = cả danh sách, 2 = một bài. */
    var repeat: Int
        get() = sp.getInt("repeat", 0)
        set(v) = sp.edit().putInt("repeat", v).apply()

    /** Kiểu âm thanh đang chọn trong [SoundPreset.ALL]. */
    var sound: Int
        get() = sp.getInt("sound", 0)
        set(v) = sp.edit().putInt("sound", v).apply()

    private fun read(key: String): List<Yt.Song> {
        val a = JSONArray(sp.getString(key, "[]"))
        return (0 until a.length()).map { a.getJSONObject(it) }.map { o ->
            Yt.Song(o.getString("title"), o.getString("artist"), o.getLong("seconds"), o.optString("thumb").ifEmpty { null }, o.getString("url"))
        }
    }

    private fun write(key: String, l: List<Yt.Song>) {
        val a = JSONArray()
        l.forEach {
            a.put(JSONObject().put("title", it.title).put("artist", it.artist).put("seconds", it.seconds)
                .put("thumb", it.thumb.orEmpty()).put("url", it.url))
        }
        sp.edit().putString(key, a.toString()).apply()
    }

    private fun add(key: String, s: Yt.Song, max: Int = Int.MAX_VALUE) =
        write(key, (listOf(s) + read(key).filter { it.url != s.url }).take(max))

    private fun remove(key: String, s: Yt.Song) = write(key, read(key).filter { it.url != s.url })

    fun addRecent(s: Yt.Song) = add(RECENT, s, 50)
    fun isFavorite(s: Yt.Song) = favorites.any { it.url == s.url }

    // ---------- Tải về ----------

    /** Tải lần lượt từng bài. shortcut: tắt hẳn app thì bài đang tải bị bỏ; cần tải nền lâu thì chuyển sang foreground service. */
    private val exec = Executors.newSingleThreadExecutor()
    private val busy = HashSet<String>()

    /** Đuôi .m4a chỉ là tên: bên trong có thể là Opus (WebM), trình phát tự nhận theo nội dung. */
    private fun target(url: String) = File(dir, "${Yt.videoId(url)}.m4a")

    /** Bài đã tải (kèm file) theo link; null = chưa tải. */
    fun local(url: String): Pair<Yt.Song, File>? {
        if (!Yt.isMusic(url)) return null
        val f = target(url).takeIf { it.exists() } ?: return null
        return downloads.firstOrNull { it.url == url }?.let { it to f }
    }

    private fun download(s: Yt.Song) {
        if (!busy.add(s.url)) return
        Ui.toast(app, "Đang tải “${s.title}”…")
        exec.execute {
            val r = runCatching {
                val src = Yt.resolve(s.url).url
                if ("mime=audio" !in src) throw IOException("YouTube đang không cho tải bài này, hãy thử lại sau")
                dir.mkdirs()
                val part = File(dir, "${Yt.videoId(s.url)}.part")
                try {
                    fetch(src, part)
                    if (!part.renameTo(target(s.url))) throw IOException("không ghi được file")
                } finally { part.delete() }
            }
            Handler(Looper.getMainLooper()).post {
                busy.remove(s.url)
                r.onSuccess { add(DOWN, s); Ui.toast(app, "Đã tải xong “${s.title}”") }
                    .onFailure { Ui.toast(app, "Không tải được “${s.title}”: ${it.message}") }
            }
        }
    }

    /** Tải theo từng khúc 1 MB: YouTube bóp tốc độ khi xin cả file một lần. */
    fun fetch(url: String, to: File) {
        to.outputStream().use { out ->
            var pos = 0L
            var total = Long.MAX_VALUE
            while (pos < total) {
                val c = URL(url).openConnection() as HttpURLConnection
                try {
                    c.connectTimeout = 15_000
                    c.readTimeout = 20_000
                    c.useCaches = false
                    c.setRequestProperty("User-Agent", Http.UA)
                    c.setRequestProperty("Range", "bytes=$pos-${pos + CHUNK - 1}")
                    if (c.responseCode != 206) throw IOException("HTTP ${c.responseCode}")
                    total = c.getHeaderField("Content-Range")?.substringAfterLast('/')?.toLongOrNull() ?: throw IOException("máy chủ không báo cỡ file")
                    val n = c.inputStream.use { it.copyTo(out) }
                    if (n == 0L) throw IOException("mất kết nối giữa chừng")
                    pos += n
                } finally { c.disconnect() }
            }
        }
    }

    // ---------- Mục trong menu của một bài (dùng chung cho trình phát và danh sách) ----------

    fun actions(s: Yt.Song): List<Pair<String, () -> Unit>> = buildList {
        if (isFavorite(s)) add("♥   Bỏ khỏi Yêu thích" to { remove(FAV, s) })
        else add("♡   Thêm vào Yêu thích" to { add(FAV, s) })
        when {
            !Yt.isMusic(s.url) -> Unit // Radio: phát trực tiếp, không tải được
            s.url in busy -> add("Đang tải về…" to { })
            local(s.url) != null -> add("Xoá bản đã tải" to { target(s.url).delete(); remove(DOWN, s) })
            else -> add("Tải về máy" to { download(s) })
        }
    }
}

/** Kiểu âm thanh: mức tăng/giảm (1/100 dB) cho tiếng trầm / giữa / cao, áp được cho mọi số dải của máy. */
class SoundPreset(val name: String, private val low: Int, private val mid: Int, private val high: Int) {
    fun level(hz: Int) = if (hz < 250) low else if (hz < 4000) mid else high

    companion object {
        val ALL = listOf(
            SoundPreset("Gốc", 0, 0, 0),
            SoundPreset("Tăng trầm", 600, 0, 100),
            SoundPreset("Rõ giọng hát", -200, 400, 100),
            SoundPreset("Sáng tiếng", 0, 100, 500),
            SoundPreset("Nghe đêm (giảm trầm)", -800, 100, -200),
        )
    }
}

/** Đài phát thanh Việt Nam từ radio-browser.info (danh bạ mở, không cần khoá). */
object Radio {
    fun vietnam(): List<Yt.Song> {
        val a = JSONArray(Http.getText("https://all.api.radio-browser.info/json/stations/search?countrycode=VN&hidebroken=true&order=votes&reverse=true&limit=100"))
        return (0 until a.length()).map { a.getJSONObject(it) }.mapNotNull { o ->
            val url = o.optString("url_resolved").takeIf { it.startsWith("http") } ?: return@mapNotNull null
            // Trình phát nhận HLS theo đuôi .m3u8; link HLS không có đuôi thì ghi vào sau dấu # (không gửi lên máy chủ)
            val link = if (o.optInt("hls") == 1 && ".m3u8" !in url) "$url#.m3u8" else url
            Yt.Song(o.optString("name").trim(), "Radio", 0, o.optString("favicon").ifBlank { null }, link)
        }.distinctBy { it.title.lowercase() }
    }
}
