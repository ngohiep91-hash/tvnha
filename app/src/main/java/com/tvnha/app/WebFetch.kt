package com.tvnha.app

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.webkit.WebView
import android.webkit.WebViewClient
import org.json.JSONArray
import java.io.IOException
import java.net.URL
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Tải trang bằng WebView ẩn (học từ HongTV): trang phim bật lớp chống bot (Cloudflare "Just a moment…")
 * thì HttpURLConnection bị 403/503, còn WebView chạy được JavaScript kiểm tra như trình duyệt thật.
 * Chỉ dùng làm đường dự phòng trong [Http.getText]; trả về chữ JSON (nếu là API) hoặc HTML của trang.
 */
object WebFetch {
    private lateinit var app: Context
    private val main = Handler(Looper.getMainLooper())
    /** Tên miền đã phải qua WebView: lần sau đi thẳng, khỏi tốn một lượt bị chặn. */
    private val hosts = java.util.Collections.synchronizedSet(HashSet<String>())

    /** Chữ trên trang chờ kiểm tra của Cloudflare (chưa phải nội dung thật). */
    private val waiting = Regex("Just a moment|Checking your browser|Attention Required|Đang kiểm tra", RegexOption.IGNORE_CASE)

    /** Lấy nội dung: API trả JSON thì lấy chữ JSON, còn lại lấy HTML cả trang. Kết quả là chuỗi JSON (evaluateJavascript). */
    private const val READ = "(function(){var t=document.body?document.body.innerText:'';" +
        "var ct=document.contentType||'';" +
        "return [document.title||'', (ct.indexOf('json')>=0||/^\\s*[\\[{]/.test(t))?t:document.documentElement.outerHTML];})()"

    fun init(c: Context) { app = c.applicationContext }

    private fun host(url: String) = try { URL(url).host } catch (_: Exception) { null }

    fun needs(url: String) = host(url)?.let { it in hosts } == true

    /** Lỗi do bị chặn (nên thử bằng WebView), không phải lỗi thật như 404. */
    fun isBlocked(e: IOException) = e.message?.let { it.startsWith("HTTP 403") || it.startsWith("HTTP 503") } == true

    /** Chỉ gọi từ luồng nền (chờ tối đa [timeoutMs]); lỗi thì ném IOException. */
    @SuppressLint("SetJavaScriptEnabled")
    fun get(url: String, timeoutMs: Long = 25_000): String {
        if (Looper.myLooper() == Looper.getMainLooper()) throw IOException("WebFetch không chạy trên luồng giao diện")
        val done = CountDownLatch(1)
        var result: String? = null
        var web: WebView? = null
        main.post {
            val w = WebView(app)
            web = w
            w.settings.javaScriptEnabled = true
            w.settings.domStorageEnabled = true
            w.settings.allowFileAccess = false
            w.settings.allowContentAccess = false
            w.webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView, u: String?) = poll(view)

                // Đọc lại mỗi 0,8 giây tới khi qua trang chờ kiểm tra (Cloudflare tự tải lại trang)
                private fun poll(view: WebView) {
                    if (done.count == 0L) return
                    view.evaluateJavascript(READ) { raw ->
                        val arr = try { JSONArray(raw) } catch (_: Exception) { null }
                        val title = arr?.optString(0).orEmpty()
                        val body = arr?.optString(1).orEmpty()
                        if (body.isNotBlank() && !waiting.containsMatchIn(title)) { result = body; done.countDown() }
                        else main.postDelayed({ poll(view) }, 800)
                    }
                }
            }
            w.loadUrl(url)
        }
        done.await(timeoutMs, TimeUnit.MILLISECONDS)
        main.post { web?.apply { stopLoading(); destroy() } }
        val body = result ?: throw IOException("Trang chặn tải tự động (đã thử bằng trình duyệt ẩn)")
        host(url)?.let { hosts.add(it) }
        return body
    }
}
