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
    /** Link tải lỗi -> lúc lỗi; chỉ bỏ qua trong [RETRY_MS] (lỗi có thể do mạng chưa kết nối). */
    private val failed = HashMap<String, Long>()
    private const val RETRY_MS = 2 * 60 * 1000L
    private fun isFailed(url: String) = synchronized(failed) {
        failed[url]?.let { System.currentTimeMillis() - it < RETRY_MS } == true
    }
    private fun markFailed(url: String) = synchronized(failed) { failed[url] = System.currentTimeMillis() }
    private val exec = Executors.newFixedThreadPool(3)
    private val main = Handler(Looper.getMainLooper())

    /** [fallback]: link dự phòng, chỉ tải khi [url] lỗi (vd ảnh gốc khi bản thu nhỏ không có). */
    fun load(iv: ImageView, url: String?, target: Int = 160, fallback: String? = null) {
        iv.tag = url
        iv.setImageDrawable(null)
        if (url.isNullOrBlank()) return
        val key = "$target|$url"
        cache.get(key)?.let { iv.setImageBitmap(it); iv.drawable?.alpha = 255; return }
        if (isFailed(url)) return
        exec.execute {
            // Poster đã bị lướt qua (ô đã gắn ảnh khác) thì bỏ, khỏi tải phí mạng
            if (iv.tag != url) return@execute
            val bmp = fetch(url, target) ?: fallback?.let { fetch(it, target) }
            if (bmp == null) {
                markFailed(url)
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

    private val prefetching = HashSet<String>()

    /** Tải sẵn ảnh vào bộ nhớ đệm (vd ảnh banner kế tiếp) để lúc hiện không phải chờ. */
    fun prefetch(url: String?, target: Int, fallback: String? = null) {
        if (url.isNullOrBlank()) return
        val key = "$target|$url"
        if (cache.get(key) != null || isFailed(url)) return
        if (!synchronized(prefetching) { prefetching.add(key) }) return
        exec.execute {
            try {
                val bmp = fetch(url, target) ?: fallback?.let { fetch(it, target) }
                if (bmp == null) markFailed(url) else cache.put(key, bmp)
            } finally {
                synchronized(prefetching) { prefetching.remove(key) }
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
