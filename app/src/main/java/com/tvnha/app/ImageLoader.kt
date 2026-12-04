package com.tvnha.app

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.widget.ImageView
import java.util.concurrent.Executors

/** Bộ tải logo siêu nhẹ: cache RAM + giảm kích thước ảnh. */
object ImageLoader {
    private val cache = object : LruCache<String, Bitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    private val failed = HashSet<String>()
    private val exec = Executors.newFixedThreadPool(3)
    private val main = Handler(Looper.getMainLooper())

    /** [fallback]: link dự phòng, chỉ tải khi [url] lỗi (vd ảnh gốc khi bản thu nhỏ không có). */
    fun load(iv: ImageView, url: String?, target: Int = 160, fallback: String? = null) {
        iv.tag = url
        iv.setImageDrawable(null)
        if (url.isNullOrBlank()) return
        val key = "$target|$url"
        cache.get(key)?.let { iv.setImageBitmap(it); iv.drawable?.alpha = 255; return }
        if (synchronized(failed) { url in failed }) return
        exec.execute {
            // Poster đã bị lướt qua (ô đã gắn ảnh khác) thì bỏ, khỏi tải phí mạng
            if (iv.tag != url) return@execute
            val bmp = fetch(url, target) ?: fallback?.let { fetch(it, target) }
            if (bmp == null) {
                synchronized(failed) { failed.add(url) }
                return@execute
            }
            cache.put(key, bmp)
            main.post {
                if (iv.tag == url) {
                    // Logo tải xong thì hiện mờ dần lên
                    iv.setImageBitmap(bmp)
                    iv.drawable?.alpha = 0
                    android.animation.ValueAnimator.ofInt(0, 255).apply {
                        duration = 250
                        addUpdateListener { a -> if (iv.tag == url) iv.drawable?.alpha = a.animatedValue as Int }
                        start()
                    }
                }
            }
        }
    }

    private fun fetch(url: String, target: Int): Bitmap? =
        try { decode(Http.getBytes(url), target) } catch (_: Throwable) { null }

    private fun decode(bytes: ByteArray, target: Int): Bitmap? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
        var sample = 1
        while (o.outWidth / (sample * 2) >= target && o.outHeight / (sample * 2) >= target / 2) sample *= 2
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
    }
}
