package com.tvnha.app

import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/**
 * Kênh IPTV không xem được thì ẩn khỏi danh sách: thử nhanh từng link ở nền sau khi tải danh sách,
 * và ghi lại kênh phát lỗi trong trình phát. Chỉ ẩn 30 phút rồi thử lại (danh sách bóng đá có trận chưa tới giờ
 * nên link chưa chạy — ẩn cả ngày thì tới giờ đá vẫn không thấy); nút Tải lại xoá hết để thử lại ngay.
 */
object DeadChannels {
    private lateinit var sp: SharedPreferences
    private val pool = Executors.newFixedThreadPool(16)
    /** Điều phối riêng một luồng: chờ kết quả trong [pool] mà không chiếm luồng của nó (khỏi kẹt). */
    private val runner = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private const val TTL = 30 * 60_000L
    /** Link đã thử là xem được (chỉ trong lần chạy app này, khỏi thử lại mỗi lần mở). */
    private val alive = java.util.Collections.synchronizedSet(HashSet<String>())

    fun init(c: Context) {
        sp = c.getSharedPreferences("dead_channels", Context.MODE_PRIVATE)
        // Dọn đánh dấu đã quá hạn
        val now = System.currentTimeMillis()
        val old = sp.all.filterValues { (it as? Long)?.let { t -> now - t >= TTL } ?: true }.keys
        if (old.isNotEmpty()) sp.edit().apply { old.forEach { remove(it) } }.apply()
    }

    /** Trận chưa tới giờ thì link chưa chạy: không thử, không ẩn. */
    private fun waiting(ch: Channel) = ch.match?.upcoming(System.currentTimeMillis()) == true

    fun isDead(ch: Channel) = !waiting(ch) && System.currentTimeMillis() - sp.getLong(ch.url, 0L) < TTL

    fun mark(ch: Channel) {
        if (waiting(ch)) return
        alive.remove(ch.url); sp.edit().putLong(ch.url, System.currentTimeMillis()).apply()
    }

    /** Bỏ đánh dấu các kênh này (bấm Tải lại): thử lại từ đầu. */
    fun clear(list: List<Channel>) {
        val e = sp.edit()
        list.forEach { alive.remove(it.url); e.remove(it.url) }
        e.apply()
    }

    /** Link có phản hồi không: 200 và có dữ liệu (playlist .m3u8 hay luồng TS đều được). */
    private fun reachable(ch: Channel): Boolean = try {
        val c = URL(ch.url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 6_000
            c.readTimeout = 6_000
            c.useCaches = false
            c.instanceFollowRedirects = true
            c.setRequestProperty("User-Agent", ch.userAgent ?: Http.UA)
            ch.referer?.let { c.setRequestProperty("Referer", it) }
            c.responseCode in 200..299 && c.inputStream.use { it.read(ByteArray(512)) } > 0
        } finally { c.disconnect() }
    } catch (_: Exception) { false }

    /**
     * Thử các kênh chưa thử (song song, ~6 giây mỗi kênh). Mỗi đợt có kênh mới chết thì gọi [onChanged]
     * trên luồng giao diện. Link không phải http(s) (vd udp://) bỏ qua, không ẩn.
     */
    fun probe(list: List<Channel>, onChanged: () -> Unit) {
        val todo = list.filter { it.url.startsWith("http") && it.url !in alive && !waiting(it) && !isDead(it) }.distinctBy { it.url }
        if (todo.isEmpty()) return
        // Từng đợt 128 kênh: danh sách lớn (Free-TV ~2200 kênh, mất vài phút) ẩn dần kênh chết, khỏi chờ hết
        runner.execute {
            todo.chunked(128).forEach { batch ->
                val dead = batch.map { ch -> pool.submit<Boolean> { reachable(ch) } to ch }
                    .filter { (f, ch) -> val ok = try { f.get() } catch (_: Exception) { false }; if (ok) alive.add(ch.url); !ok }
                    .map { it.second }
                if (dead.isNotEmpty()) {
                    val e = sp.edit()
                    val now = System.currentTimeMillis()
                    dead.forEach { e.putLong(it.url, now) }
                    e.apply()
                    main.post(onChanged)
                }
            }
        }
    }
}
