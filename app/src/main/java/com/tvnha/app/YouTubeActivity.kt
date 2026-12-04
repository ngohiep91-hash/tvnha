package com.tvnha.app

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Bundle
import android.os.SystemClock
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature

/**
 * Mở giao diện YouTube dành cho TV (youtube.com/tv) — điều khiển được bằng remote,
 * kèm script chặn quảng cáo / ẩn Shorts / SponsorBlock chèn trước khi trang chạy.
 */
class YouTubeActivity : Activity() {
    private lateinit var web: WebView
    private lateinit var blackout: View
    private var script = ""
    private var docStartInjected = false
    private var backLongHandled = false

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContentView(R.layout.activity_youtube)
        web = findViewById(R.id.web)
        blackout = findViewById(R.id.blackout)

        web.setBackgroundColor(Color.BLACK)
        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            @Suppress("DEPRECATION")
            databaseEnabled = true
            mediaPlaybackRequiresUserGesture = false
            useWideViewPort = true
            loadWithOverviewMode = true
            userAgentString = Prefs.ytUserAgent
        }
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true)

        script = buildScript()
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            WebViewCompat.addDocumentStartJavaScript(web, script, setOf("https://www.youtube.com", "https://youtube.com"))
            docStartInjected = true
        }

        web.webViewClient = object : WebViewClient() {
            override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                if (!docStartInjected) view.evaluateJavascript(script, null)
            }
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = false
        }
        web.webChromeClient = object : WebChromeClient() {
            // YouTube TV cần DRM (Widevine) để phát; WebView mặc định từ chối nên báo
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
        }
        web.requestFocus()
        web.loadUrl("https://www.youtube.com/tv")

        if (!Prefs.ytHintShown) {
            Prefs.ytHintShown = true
            Toast.makeText(this, "Giữ nút Quay lại để mở menu (chỉ nghe, tải lại, thoát)", Toast.LENGTH_LONG).show()
        }
    }

    private fun buildScript(): String {
        val cfg = "window.__TVNHA__={adBlock:${Prefs.adBlock},hideShorts:${Prefs.hideShorts},sponsorBlock:${Prefs.sponsorBlock},hq:${Prefs.highQuality}};"
        val body = assets.open("yt_inject.js").bufferedReader().use { it.readText() }
        return cfg + "\n" + body
    }

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        // Đang ở chế độ chỉ nghe: bấm gì cũng bật lại hình
        if (blackout.visibility == View.VISIBLE) {
            if (e.action == KeyEvent.ACTION_UP) blackout.visibility = View.GONE
            return true
        }
        when (e.keyCode) {
            KeyEvent.KEYCODE_BACK -> {
                if (e.action == KeyEvent.ACTION_DOWN) {
                    if (e.repeatCount == 0) backLongHandled = false
                    else if (!backLongHandled && e.eventTime - e.downTime > 600) {
                        backLongHandled = true
                        showMenu()
                    }
                } else if (e.action == KeyEvent.ACTION_UP && !backLongHandled) {
                    sendEscape()
                }
                return true
            }
            KeyEvent.KEYCODE_MENU -> {
                if (e.action == KeyEvent.ACTION_UP) showMenu()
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
        val items = arrayOf("Chỉ nghe (tắt hình)", "Tải lại", "Về trang chủ YouTube", "Thoát YouTube")
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setItems(items) { _, which ->
                when (which) {
                    0 -> blackout.visibility = View.VISIBLE
                    1 -> web.reload()
                    2 -> web.loadUrl("https://www.youtube.com/tv")
                    3 -> finish()
                }
            }
            .show()
    }

    override fun onPause() { super.onPause(); web.onPause() }
    override fun onResume() { super.onResume(); web.onResume() }
    override fun onDestroy() {
        web.stopLoading()
        web.destroy()
        super.onDestroy()
    }
}
