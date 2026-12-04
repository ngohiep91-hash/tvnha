package com.tvnha.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import org.json.JSONObject
import java.io.File

data class Wallpaper(val bitmap: Bitmap, val caption: String, val credit: String)

/**
 * Ảnh nền màn hình chờ: ảnh Bing mỗi ngày (8 ảnh gần nhất, 1920x1080 ~ 330 KB/ảnh).
 * - Lưu tối đa 3 ảnh trên máy, ảnh cũ tự xoá.
 * - Danh sách ảnh tải lại sau 6 giờ; mất mạng thì dùng ảnh đã lưu.
 */
object WallpaperRepo {
    private class Item(val url: String, val caption: String, val credit: String)

    private const val LIST_AGE = 6 * 60 * 60 * 1000L
    private const val MAX_FILES = 3
    @Volatile private var list: List<Item> = emptyList()
    @Volatile private var listAt = 0L
    private var index = 0

    /** Lấy ảnh kế tiếp (cb trên luồng giao diện; null = không có ảnh nào). */
    fun next(ctx: Context, maxWidth: Int, cb: (Wallpaper?) -> Unit) {
        val app = ctx.applicationContext
        Bg.run({ load(app, maxWidth) }) { r -> cb(r.getOrNull()) }
    }

    private fun dir(c: Context) = File(c.cacheDir, "wallpapers").apply { mkdirs() }

    private fun refreshList() {
        if (list.isNotEmpty() && System.currentTimeMillis() - listAt < LIST_AGE) return
        val j = JSONObject(Http.getText("https://www.bing.com/HPImageArchive.aspx?format=js&idx=0&n=8&mkt=vi-VN"))
        val arr = j.getJSONArray("images")
        val out = ArrayList<Item>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val base = o.optString("urlbase")
            if (base.isBlank()) continue
            val full = o.optString("copyright")
            // "Mô tả (© Tác giả)" -> tách mô tả và tác giả
            val caption = full.substringBefore(" (©").trim()
            val credit = full.substringAfter("(", "").removeSuffix(")").trim()
            out.add(Item("https://www.bing.com${base}_1920x1080.jpg", caption, credit))
        }
        if (out.isNotEmpty()) { list = out; listAt = System.currentTimeMillis() }
    }

    private fun load(c: Context, maxWidth: Int): Wallpaper? {
        try { refreshList() } catch (_: Exception) { }
        val items = list
        if (items.isNotEmpty()) {
            // Thử lần lượt từ ảnh kế tiếp; ảnh nào tải lỗi thì bỏ qua
            repeat(items.size) {
                val item = items[index % items.size]
                index++
                val f = File(dir(c), item.url.hashCode().toUInt().toString() + ".jpg")
                try {
                    if (!f.exists()) {
                        val bytes = Http.getBytes(item.url)
                        f.writeBytes(bytes)
                        trim(c)
                    }
                    f.setLastModified(System.currentTimeMillis())
                    decode(f, maxWidth)?.let { return Wallpaper(it, item.caption, item.credit) }
                } catch (_: Exception) { }
            }
        }
        // Mất mạng: dùng ảnh đã lưu (không có mô tả)
        val cached = dir(c).listFiles()?.filter { it.extension == "jpg" }.orEmpty()
        if (cached.isEmpty()) return null
        val f = cached[(index++) % cached.size]
        return decode(f, maxWidth)?.let { Wallpaper(it, "", "") }
    }

    /** Giữ tối đa MAX_FILES ảnh mới dùng gần nhất. */
    private fun trim(c: Context) {
        val files = dir(c).listFiles()?.sortedByDescending { it.lastModified() } ?: return
        files.drop(MAX_FILES).forEach { it.delete() }
    }

    /** Giải mã vừa đủ chiều ngang màn hình, dùng RGB_565 cho nhẹ RAM. */
    private fun decode(f: File, maxWidth: Int): Bitmap? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.path, o)
        if (o.outWidth <= 0) { f.delete(); return null }
        var sample = 1
        while (o.outWidth / (sample * 2) >= maxWidth) sample *= 2
        return BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.RGB_565
        })
    }
}
