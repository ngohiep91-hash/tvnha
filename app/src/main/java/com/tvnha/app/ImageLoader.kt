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
    private val cache = object : LruCache<String, Bitmap>(8 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    private val failed = HashSet<String>()
    private val exec = Executors.newFixedThreadPool(3)
    private val main = Handler(Looper.getMainLooper())

    fun load(iv: ImageView, url: String?) {
        iv.tag = url
        iv.setImageDrawable(null)
        if (url.isNullOrBlank()) return
        cache.get(url)?.let { iv.setImageBitmap(it); return }
        if (synchronized(failed) { url in failed }) return
        exec.execute {
            val bmp = try { decode(Http.getBytes(url), 160) } catch (_: Throwable) { null }
            if (bmp == null) {
                synchronized(failed) { failed.add(url) }
                return@execute
            }
            cache.put(url, bmp)
            main.post { if (iv.tag == url) iv.setImageBitmap(bmp) }
        }
    }

    private fun decode(bytes: ByteArray, target: Int): Bitmap? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
        var sample = 1
        while (o.outWidth / (sample * 2) >= target && o.outHeight / (sample * 2) >= target / 2) sample *= 2
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
    }
}
