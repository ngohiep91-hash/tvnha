package com.tvnha.app

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

object Http {
    const val UA = "Mozilla/5.0 (Linux; Android 11; TV) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Safari/537.36"

    /** Mở kết nối, tự theo chuyển hướng kể cả http -> https. */
    /** [cache] = cho phép dùng bộ nhớ đệm trên đĩa (chỉ bật cho ảnh; JSON / playlist luôn lấy mới). */
    private fun open(urlStr: String, cache: Boolean = false, gzip: Boolean = false): HttpURLConnection {
        var url = URL(urlStr)
        repeat(6) {
            val c = url.openConnection() as HttpURLConnection
            c.instanceFollowRedirects = false
            c.useCaches = cache
            c.connectTimeout = 15_000
            c.readTimeout = 20_000
            c.setRequestProperty("User-Agent", UA)
            // Tự xin nén gzip thì Android không tự giải nén nữa -> stream() giải nén
            if (gzip) c.setRequestProperty("Accept-Encoding", "gzip")
            val code = c.responseCode
            if (code in 300..399) {
                val loc = c.getHeaderField("Location") ?: throw IOException("Chuyển hướng không hợp lệ")
                c.disconnect()
                url = URL(url, loc)
                return@repeat
            }
            if (code !in 200..299) {
                c.disconnect()
                throw IOException("HTTP $code")
            }
            return c
        }
        throw IOException("Quá nhiều chuyển hướng")
    }

    /** Trang bật chống bot (403/503) thì tự thử lại bằng WebView ẩn ([WebFetch]). */
    fun getText(url: String): String {
        if (WebFetch.needs(url)) return WebFetch.get(url)
        val c = try { open(url) } catch (e: IOException) {
            if (!WebFetch.isBlocked(e)) throw e
            return try { WebFetch.get(url) } catch (_: IOException) { throw e }
        }
        try { return c.inputStream.bufferedReader(Charsets.UTF_8).readText() } finally { c.disconnect() }
    }

    fun getBytes(url: String): ByteArray {
        val c = open(url, cache = true)
        try { return c.inputStream.readBytes() } finally { c.disconnect() }
    }

    /**
     * Đọc dần nội dung [url] (không giữ cả file trong bộ nhớ) — dùng cho file lớn như lịch phát sóng.
     * Tự giải nén khi máy chủ gửi gzip hoặc file là .gz.
     */
    fun <T> stream(url: String, block: (java.io.InputStream) -> T): T {
        val c = open(url, gzip = true)
        try {
            var input: java.io.InputStream = java.io.BufferedInputStream(c.inputStream, 64 * 1024)
            input.mark(2)
            val gz = input.read() == 0x1f && input.read() == 0x8b
            input.reset()
            if (gz || c.contentEncoding.equals("gzip", true)) input = java.util.zip.GZIPInputStream(input, 64 * 1024)
            return input.use(block)
        } finally { c.disconnect() }
    }
}
