package com.tvnha.app

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.ActivityInfo
import android.net.Uri
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Bundle
import android.os.SystemClock
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature

/**
 * YouTube kèm script chặn quảng cáo / ẩn Shorts / SponsorBlock chèn trước khi trang chạy.
 * - Tivi: giao diện YouTube dành cho TV (youtube.com/tv), điều khiển bằng remote.
 * - Điện thoại: bản di động (m.youtube.com), có nút menu nổi và xem toàn màn hình.
 */
class YouTubeActivity : Activity() {
    private lateinit var web: WebView
    private lateinit var blackout: View
    private lateinit var fullscreen: FrameLayout
    private var isTv = true
    private var script = ""
    private var docStartInjected = false
    private var backLongHandled = false
    private var customView: View? = null
    private var customCallback: WebChromeClient.CustomViewCallback? = null
    private lateinit var loader: Loader

    /** Đọc sẵn một lần: shouldInterceptRequest chạy ở luồng khác, không đọc Prefs mỗi yêu cầu. */
    private val adBlock = Prefs.adBlock
    /** Số yêu cầu quảng cáo đã chặn trong lần mở này (hiện trong menu để biết bộ chặn đang chạy). */
    private val blocked = java.util.concurrent.atomic.AtomicInteger()

    /** Mở YouTube Music (music.youtube.com) thay vì YouTube. */
    private val music by lazy { intent.getBooleanExtra(EXTRA_MUSIC, false) }
    /** Video vừa không mở được bằng trình phát của app: để trình phát web của YouTube phát, đừng chặn lại. */
    private var webOnlyId: String? = null

    private val homeUrl get() = when {
        music -> "https://music.youtube.com"
        isTv -> "https://www.youtube.com/tv"
        else -> "https://m.youtube.com"
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        isTv = Device.isTv(this)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContentView(R.layout.activity_youtube)
        web = findViewById(R.id.web)
        blackout = findViewById(R.id.blackout)
        fullscreen = findViewById(R.id.fullscreen)
        loader = Loader(findViewById(R.id.loading), timeoutMs = 20_000)

        web.setBackgroundColor(Color.BLACK)
        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            @Suppress("DEPRECATION")
            databaseEnabled = true
            mediaPlaybackRequiresUserGesture = false
            useWideViewPort = true
            loadWithOverviewMode = true
            // Bảo mật: trang web không được đọc file / content trên máy
            allowFileAccess = false
            allowContentAccess = false
            // Tivi giả làm thiết bị TV; điện thoại dùng User-Agent mặc định của WebView
            // YouTube Music không có bản cho TV: tivi dùng bản máy tính
            if (isTv) userAgentString = if (music) DESKTOP_UA else Prefs.ytUserAgent
        }
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true)

        // Chỉ cho trang báo "đang tải / đã phát" để bật tắt vòng xoay — không lộ gì khác
        web.addJavascriptInterface(LoadBridge(), "TVNhaLoad")

        script = buildScript()
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            WebViewCompat.addDocumentStartJavaScript(web, script,
                setOf("https://www.youtube.com", "https://youtube.com", "https://m.youtube.com", "https://music.youtube.com"))
            docStartInjected = true
        }

        web.webViewClient = object : WebViewClient() {
            override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                loader.set(true)
                // WebView đời cũ: tự chèn script, nhưng CHỈ trên trang YouTube (không chạm trang đăng nhập Google)
                if (!docStartInjected && isYouTube(Uri.parse(url.orEmpty()).host)) view.evaluateJavascript(script, null)
            }

            override fun onPageFinished(view: WebView, url: String?) = loader.set(false)

            // Chặn quảng cáo / theo dõi ngay từ mạng: không tải nên trang nhẹ hơn (chạy ở luồng mạng của WebView)
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                if (!adBlock || !isAdRequest(request.url)) return null
                blocked.incrementAndGet()
                return WebResourceResponse("text/plain", "utf-8", java.io.ByteArrayInputStream(ByteArray(0)))
            }

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = handleNav(request.url)

            @Deprecated("Android 5–6 vẫn gọi hàm này")
            override fun shouldOverrideUrlLoading(view: WebView, url: String) = handleNav(Uri.parse(url))

            private fun handleNav(uri: Uri): Boolean {
                val scheme = uri.scheme.orEmpty()
                if (scheme != "http" && scheme != "https") return true   // chặn intent://, file://, ...
                if (isAllowedInApp(uri.host)) return false               // YouTube + đăng nhập Google: mở trong app
                // Link ra ngoài: mở bằng trình duyệt của máy
                try {
                    startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                } catch (_: ActivityNotFoundException) {
                    Ui.toast(this@YouTubeActivity, "Thiết bị chưa có trình duyệt để mở liên kết này")
                }
                return true
            }
        }
        web.webChromeClient = object : WebChromeClient() {
            // Bỏ ô xám có nút ▶ mà WebView vẽ khi video chưa chạy (thay bằng vòng xoay của app)
            override fun getDefaultVideoPoster(): Bitmap = Loader.blankPoster

            // YouTube cần DRM (Widevine) để phát; WebView mặc định từ chối nên báo
            // "video format is not supported". Chỉ cấp cho trang youtube.com.
            override fun onPermissionRequest(request: PermissionRequest) {
                val host = request.origin?.host.orEmpty()
                val drm = request.resources.filter { it == PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID }
                if ((host == "youtube.com" || host.endsWith(".youtube.com")) && drm.isNotEmpty()) {
                    request.grant(drm.toTypedArray())
                } else {
                    request.deny()
                }
            }

            // Nút toàn màn hình của trình phát (bản di động)
            override fun onShowCustomView(view: View, callback: CustomViewCallback) {
                if (customView != null) { callback.onCustomViewHidden(); return }
                customView = view
                customCallback = callback
                fullscreen.addView(view, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
                fullscreen.visibility = View.VISIBLE
                if (!isTv) {
                    requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                    Device.immersive(this@YouTubeActivity, true)
                }
            }

            override fun onHideCustomView() = exitFullscreen()
        }

        val menuBtn = findViewById<View>(R.id.btn_menu)
        if (isTv) {
            menuBtn.visibility = View.GONE
        } else {
            menuBtn.visibility = View.VISIBLE
            menuBtn.setOnClickListener { showMenu() }
            blackout.setOnClickListener { blackout.visibility = View.GONE }
        }

        web.requestFocus()
        web.loadUrl(homeUrl)

        if (!Prefs.ytHintShown) {
            Prefs.ytHintShown = true
            val hint = if (isTv) "Bấm Quay lại để về TV Nhà, giữ lâu để mở menu"
            else "Mẹo: chạm nút ⋮ ở góc dưới để mở menu"
            Ui.toast(this, hint, long = true)
        }
    }

    private fun hostIs(host: String?, vararg domains: String): Boolean {
        val h = host?.lowercase() ?: return false
        return domains.any { h == it || h.endsWith(".$it") }
    }

    private fun isYouTube(host: String?) = hostIs(host, "youtube.com")

    /** Tên miền được mở bên trong app: YouTube và các trang đăng nhập / xác minh của Google. */
    private fun isAllowedInApp(host: String?) =
        hostIs(host, "youtube.com", "youtu.be", "google.com", "google.com.vn", "gstatic.com", "googleusercontent.com", "googlevideo.com")

    /**
     * Yêu cầu quảng cáo / đo quảng cáo (giống danh sách của uBlock, chỉ giữ mục chắc chắn không làm hỏng YouTube):
     * máy chủ quảng cáo của Google, và các đường dẫn quảng cáo trên youtube.com.
     */
    private fun isAdRequest(u: Uri): Boolean {
        val host = u.host?.lowercase() ?: return false
        if (AD_HOSTS.any { host == it || host.endsWith(".$it") }) return true
        if (!hostIs(host, "youtube.com")) return false
        val path = u.path.orEmpty()
        return AD_PATHS.any { path.startsWith(it) }
    }

    private fun buildScript(): String {
        val cfg = "window.__TVNHA__={adBlock:${Prefs.adBlock},hideShorts:${Prefs.hideShorts}," +
            "sponsorBlock:${Prefs.sponsorBlock},hq:${Prefs.highQuality},tv:${isTv && !music},native:true};" +
            // YouTube TV tự gọi window.close() khi bấm Quay lại ở trang ngoài cùng hoặc chọn Thoát: về trang chính của app
            (if (isTv && !music) "window.close=function(){TVNhaLoad.exit()};" else "")
        val body = assets.open("yt_inject.js").bufferedReader().use { it.readText() }
        return cfg + "\n" + body
    }

    private fun exitFullscreen() {
        val v = customView ?: return
        fullscreen.removeView(v)
        fullscreen.visibility = View.GONE
        customView = null
        customCallback?.onCustomViewHidden()
        customCallback = null
        if (!isTv) {
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            Device.immersive(this, false)
        }
    }

    /** Lần Quay lại trước cũng ở trang ngoài cùng của YouTube, và từ đó chưa bấm phím nào khác. */
    private var backAtRoot = false
    /** Lúc bấm Quay lại mà trang chưa trả lời; 0 = đã trả lời. */
    private var backAsked = 0L
    /** Escape do app tự gửi (mở video) không được tính là người xem muốn thoát. */
    private var ignoreExitUntil = 0L

    /** Tivi: Quay lại đi lùi trong YouTube; ở trang ngoài cùng thì về trang chính, nhiều nhất hai lần bấm. */
    private fun tvBack() {
        val now = SystemClock.uptimeMillis()
        if (backAsked != 0L) {
            if (now - backAsked > 2000) finish()   // trang treo: đừng nhốt người xem
            return
        }
        backAsked = now
        web.evaluateJavascript("location.protocol+'//'+location.host+location.pathname+location.hash") { r ->
            backAsked = 0L
            if (isFinishing) return@evaluateJavascript
            when (backAction(r.orEmpty().trim('"'), backAtRoot)) {
                Back.EXIT -> finish()
                Back.WEB -> if (web.canGoBack()) web.goBack() else finish()
                Back.ROOT -> { backAtRoot = true; sendEscape() }
                Back.PAGE -> { backAtRoot = false; sendEscape() }
            }
        }
    }

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        if (e.keyCode != KeyEvent.KEYCODE_BACK) backAtRoot = false
        // Đang ở chế độ chỉ nghe: bấm gì cũng bật lại hình
        if (blackout.visibility == View.VISIBLE) {
            if (e.action == KeyEvent.ACTION_UP) blackout.visibility = View.GONE
            return true
        }
        when (e.keyCode) {
            KeyEvent.KEYCODE_BACK -> {
                if (!isTv) {
                    // Điện thoại: Quay lại như trình duyệt
                    if (e.action == KeyEvent.ACTION_UP) {
                        when {
                            customView != null -> exitFullscreen()
                            web.canGoBack() -> web.goBack()
                            else -> finish()
                        }
                    }
                    return true
                }
                if (e.action == KeyEvent.ACTION_DOWN) {
                    if (e.repeatCount == 0) backLongHandled = false
                    else if (!backLongHandled && e.eventTime - e.downTime > 600) {
                        backLongHandled = true
                        showMenu()
                    }
                } else if (e.action == KeyEvent.ACTION_UP && !backLongHandled) {
                    tvBack()
                }
                return true
            }
            KeyEvent.KEYCODE_MENU -> {
                if (e.action == KeyEvent.ACTION_UP) showMenu()
                return true
            }
            // Nút tìm kiếm / micro trên remote (nếu máy chuyển cho app): tìm bằng giọng nói
            KeyEvent.KEYCODE_SEARCH, KeyEvent.KEYCODE_VOICE_ASSIST -> {
                if (e.action == KeyEvent.ACTION_UP) startVoiceSearch()
                return true
            }
        }
        return super.dispatchKeyEvent(e)
    }

    /** YouTube TV dùng phím Escape làm "quay lại". */
    private fun sendEscape() {
        val t = SystemClock.uptimeMillis()
        web.dispatchKeyEvent(KeyEvent(t, t, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ESCAPE, 0))
        web.dispatchKeyEvent(KeyEvent(t, t, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ESCAPE, 0))
    }

    private fun showMenu() {
        val voice = MovieSearchDialog.voiceAvailable(this)
        val items = listOfNotNull<Pair<String, () -> Unit>>(
            "Về trang chính TV Nhà" to { finish() },
            if (voice) "🎤  Tìm bằng giọng nói" to { startVoiceSearch() } else null,
            "Chỉ nghe tiếng (tắt hình)" to { blackout.visibility = View.VISIBLE },
            "Tải lại trang" to { web.reload() },
            "Về trang đầu YouTube" to { web.loadUrl(homeUrl) },
        )
        AlertDialog.Builder(this, R.style.Theme_TVNha_Dialog)
            .apply { if (adBlock) setTitle("Đã chặn ${blocked.get()} yêu cầu quảng cáo") }
            .setItems(items.map { it.first }.toTypedArray()) { _, which -> items[which].second() }
            .show()
    }

    private fun startVoiceSearch() = MovieSearchDialog.listen(this, if (music) "Nói tên bài hát hoặc ca sĩ" else "Nói nội dung muốn tìm trên YouTube")

    @Deprecated("Dùng như trang Phim: màn nghe giọng nói của máy trả kết quả về đây")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode == MovieSearchDialog.REQ_VOICE) {
            if (resultCode != RESULT_OK) return   // bấm Quay lại: thôi
            val text = MovieSearchDialog.voiceResult(resultCode, data)?.trim()
            if (text.isNullOrEmpty()) { Ui.toast(this, "Không nghe rõ, hãy thử nói lại"); return }
            val q = Uri.encode(text)
            // Bản TV: trang tìm kiếm theo đường dẫn #/search; bản di động: trang kết quả
            web.loadUrl(if (music) "https://music.youtube.com/search?q=$q" else if (isTv) "https://www.youtube.com/tv#/search?q=$q" else "https://m.youtube.com/results?search_query=$q")
            Ui.toast(this, "Đang tìm: $text")
            return
        }
        @Suppress("DEPRECATION") super.onActivityResult(requestCode, resultCode, data)
    }

    override fun onPause() { super.onPause(); web.onPause() }
    override fun onResume() { super.onResume(); web.onResume() }
    override fun onDestroy() {
        web.stopLoading()
        web.destroy()
        super.onDestroy()
    }

    internal enum class Back { EXIT, WEB, ROOT, PAGE }

    companion object {
        /** [url]: trang đang mở; [again]: lần bấm liền trước cũng ở trang ngoài cùng. */
        internal fun backAction(url: String, again: Boolean): Back {
            if (!url.startsWith("http")) return Back.EXIT   // trang báo lỗi mạng: không có gì để lùi
            val tv = "https://www.youtube.com/tv"
            if (!url.startsWith(tv)) return Back.WEB        // trang đăng nhập Google không hiểu phím Escape
            val hash = url.removePrefix(tv).substringAfter('#', "")
            val root = hash.isEmpty() || hash == "/" || hash.startsWith("/?")
            return if (!root) Back.PAGE else if (again) Back.EXIT else Back.ROOT
        }

        const val EXTRA_MUSIC = "music"
        private const val DESKTOP_UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

        private val AD_HOSTS = listOf(
            "doubleclick.net", "googlesyndication.com", "googleadservices.com", "googletagservices.com",
            "imasdk.googleapis.com", "google-analytics.com",
        )
        private val AD_PATHS = listOf(
            "/pagead/", "/api/stats/ads", "/ptracking", "/get_midroll_info", "/pcs/activeview",
            "/youtubei/v1/player/ad_break",
        )
    }

    /**
     * Trang báo vừa mở video [id]: đọc link thật (NewPipeExtractor) rồi phát bằng trình phát của app
     * (không quảng cáo, có Chất lượng / Tốc độ); xong thì rời trang xem để video web không chạy ngầm.
     */
    private fun openNative(id: String) {
        if (!Regex("[\\w-]{11}").matches(id)) return
        // Video này đã không mở được bằng app: thả cho trình phát web (script đang giữ nó dừng)
        if (id == webOnlyId) { web.evaluateJavascript("window.__tvnhaRelease && __tvnhaRelease()", null); return }
        val url = Yt.watchUrl(id, music)
        loader.set(true)
        Bg.run({ Yt.resolve(url) }) { r ->
            if (isFinishing) return@run
            loader.set(false)
            r.onSuccess { res ->
                if (isTv && !music) { ignoreExitUntil = SystemClock.uptimeMillis() + 1500; sendEscape() } else if (web.canGoBack()) web.goBack()
                PlaySession.apply {
                    movie = true; youtube = true; music = this@YouTubeActivity.music
                    movieId = null; movieTitle = res.title; servers = emptyList(); imdb = null; season = null
                    // Video đang xem + video gợi ý: hết video tự phát tiếp (nhạc thành danh sách phát)
                    list = (listOf(res.title to url) + res.related).map { (name, u) -> Channel(name, u, null, "", null, null) }
                    index = 0
                }
                startActivity(Intent(this, PlayerActivity::class.java))
            }.onFailure {
                webOnlyId = id
                web.evaluateJavascript("window.__tvnhaRelease && __tvnhaRelease()", null)
                Ui.toast(this, "Không mở được bằng trình phát của app, phát bằng YouTube")
            }
        }
    }

    private inner class LoadBridge {
        @JavascriptInterface
        fun set(on: Boolean) = runOnUiThread { if (!isFinishing) loader.set(on) }

        @JavascriptInterface
        fun watch(id: String) = runOnUiThread { if (!isFinishing) openNative(id) }

        @JavascriptInterface
        fun exit() = runOnUiThread { if (!isFinishing && SystemClock.uptimeMillis() > ignoreExitUntil) finish() }
    }
}
