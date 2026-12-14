package com.tvnha.app

import android.content.Context
import android.content.SharedPreferences

/**
 * Lịch sử xem phim (lưu trên máy):
 *  - vị trí đang xem + thời lượng của từng tập (theo link tập),
 *  - tập đã xem hết,
 *  - tập xem gần nhất của từng phim (nguồn + vị trí tập) để trang chi tiết hiện "Xem tiếp".
 */
object WatchHistory {
    private const val MAX_ENTRIES = 1500

    private lateinit var sp: SharedPreferences

    fun init(c: Context) {
        sp = c.getSharedPreferences("resume", Context.MODE_PRIVATE)
    }

    data class Last(val server: String, val index: Int)

    fun position(url: String): Long = sp.getLong(url, 0L)
    fun duration(url: String): Long = sp.getLong("d|$url", 0L)
    fun isWatched(url: String): Boolean = sp.getBoolean("w|$url", false)

    /** Ghi vị trí đang xem; gần hết (còn < 1 phút) thì coi như đã xem xong. */
    fun save(url: String, pos: Long, dur: Long) {
        trim()
        val e = sp.edit()
        if (dur > 0) e.putLong("d|$url", dur)
        when {
            dur > 0 && pos > dur - 60_000 -> { e.remove(url); e.putBoolean("w|$url", true) }
            pos < 30_000 -> e.remove(url)
            else -> e.putLong(url, pos)
        }
        e.apply()
    }

    fun markWatched(url: String) {
        sp.edit().remove(url).putBoolean("w|$url", true).apply()
    }

    /** Xem lại từ đầu: bỏ vị trí đã lưu. */
    fun clearPosition(url: String) {
        sp.edit().remove(url).apply()
    }

    fun last(movieId: String): Last? {
        val raw = sp.getString("l|$movieId", null) ?: return null
        val server = raw.substringBeforeLast('|')
        val index = raw.substringAfterLast('|').toIntOrNull() ?: return null
        return Last(server, index)
    }

    fun setLast(movieId: String, server: String, index: Int) {
        sp.edit().putString("l|$movieId", "$server|$index").apply()
    }

    /**
     * Giữ dung lượng nhỏ: quá nhiều mục thì xoá dấu "đã xem" + thời lượng (hai loại tăng mãi theo số tập),
     * giữ vị trí đang xem dở và tập gần nhất của từng phim.
     */
    private fun trim() {
        val all = sp.all
        if (all.size < MAX_ENTRIES) return
        val e = sp.edit()
        all.keys.filter { it.startsWith("w|") || it.startsWith("d|") }.forEach { e.remove(it) }
        e.apply()
    }
}
