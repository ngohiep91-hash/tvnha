package com.tvnha.app

import android.annotation.SuppressLint
import android.app.Activity
import android.content.pm.ActivityInfo
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.TextView

/**
 * Trình phát web cho nguồn chỉ có iframe (BingeAPI, NguonC).
 * NguonC: mở thẳng trang nhúng (kèm Referer) rồi điều khiển thẻ <video> trong trang bằng script chèn vào.
 * Trang bọc chứa iframe toàn màn hình và nói chuyện với trình phát qua postMessage
 * (https://bingeapi.com/docs/#postmessage), để remote tivi điều khiển được:
 *   OK / Play-Pause: dừng · phát      ◀ ▶: tua 10 giây      ▲ ▼ / CH+ CH-: chuyển tập
 * Danh sách tập lấy từ PlaySession như trình phát thường; hết tập tự sang tập kế.
 */
class EmbedPlayerActivity : Activity() {
    private lateinit var web: WebView
    private lateinit var root: FrameLayout
    private lateinit var osd: TextView
    private val handler = Handler(Looper.getMainLooper())
    /** Mã bí mật chỉ trang của app biết: đối tượng TVNha lộ ra cả iframe bên ngoài, iframe không đọc được mã này. */
    private val token = java.util.UUID.randomUUID().toString()
    private val hideOsd = Runnable { osd.visibility = View.GONE }
    private var isTv = true
    private var customView: View? = null
    private var customCallback: WebChromeClient.CustomViewCallback? = null
    private lateinit var loader: Loader
    /** Đang mở thẳng trang nhúng (NguonC) thay vì trang bọc iframe của BingeAPI. */
    private var direct = false

    @SuppressLint("SetJavaScriptEnabled", "AddJavascriptInterface")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        isTv = Device.isTv(this)
        if (!isTv) {
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            Device.immersive(this, true)
        }
        if (PlaySession.list.isEmpty()) { finish(); return }

        root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        web = WebView(this).apply {
            setBackgroundColor(Color.BLACK)
            isFocusable = true
            isFocusableInTouchMode = true
        }
        osd = TextView(this).apply {
            setBackgroundResource(R.drawable.osd_bg)
            setTextColor(Color.WHITE)
            textSize = 16f
            val p = (12 * resources.displayMetrics.density).toInt()
            setPadding(p * 2, p, p * 2, p)
            visibility = View.GONE
        }
        root.addView(web, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        val m = (24 * resources.displayMetrics.density).toInt()
        root.addView(osd, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { gravity = android.view.Gravity.TOP or android.view.Gravity.START; setMargins(m, m, m, m) })
        loader = Loader(Loader.spinner(root), timeoutMs = 30_000)
        setContentView(root)

        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false
            allowFileAccess = false
            allowContentAccess = false
        }
        web.addJavascriptInterface(Bridge(), "TVNha")
        // Chỉ cho đi trong khung; không mở trang khác (quảng cáo, liên kết ngoài)
        web.webViewClient = object : WebViewClient() {
            // NguonC: trang nhúng có thể tự tải lại (bước xác minh) trong cùng tên miền -> cho phép
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) =
                request.isForMainFrame && !(direct && NguoncSource.isEmbed(request.url.toString()))

            override fun onPageFinished(view: WebView, url: String?) { if (direct) js(videoControl()) }
        }
        web.webChromeClient = object : WebChromeClient() {
            // Bỏ ô xám có nút ▶ mà WebView vẽ khi video chưa chạy (thay bằng vòng xoay của app)
            override fun getDefaultVideoPoster(): android.graphics.Bitmap = Loader.blankPoster

            override fun onShowCustomView(view: View, callback: CustomViewCallback) {
                if (customView != null) { callback.onCustomViewHidden(); return }
                customView = view
                customCallback = callback
                root.addView(view, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            }
            override fun onHideCustomView() = exitFullscreen()
        }
        load(PlaySession.index)
    }

    private fun exitFullscreen() {
        val v = customView ?: return
        root.removeView(v)
        customView = null
        customCallback?.onCustomViewHidden()
        customCallback = null
    }

    private fun load(i: Int) {
        val list = PlaySession.list
        val idx = ((i % list.size) + list.size) % list.size
        PlaySession.index = idx
        val ch = list[idx]
        // Ghi tập xem gần nhất (vị trí trong tập do trình phát web tự nhớ)
        PlaySession.movieId?.let { id -> PlaySession.servers.getOrNull(PlaySession.server)?.let { WatchHistory.setLast(id, it.name, idx) } }
        loader.set(true)
        direct = NguoncSource.isEmbed(ch.url)
        if (direct) web.loadUrl(ch.url, mapOf("Referer" to (ch.referer ?: NguoncSource.REFERER)))
        else web.loadDataWithBaseURL("https://tvnha.app/player", page(ch.url), "text/html", "utf-8", null)
        web.requestFocus()
        val hint = if (isTv) "OK: dừng/phát · ◀ ▶ tua · ▲ ▼ đổi tập" else ""
        showOsd(listOf("${idx + 1}/${list.size}   ${ch.name}", hint).filter { it.isNotEmpty() }.joinToString("\n"))
    }

    private fun page(src: String): String {
        val safe = src.replace("&", "&amp;").replace("\"", "&quot;").replace("<", "&lt;")
        return """<!doctype html><html><head><meta name="viewport" content="width=device-width,initial-scale=1">
<style>html,body{margin:0;height:100%;background:#000;overflow:hidden}iframe{border:0;width:100%;height:100%;display:block}</style></head>
<body><iframe id="f" src="$safe" allow="autoplay; fullscreen; picture-in-picture; encrypted-media" allowfullscreen></iframe>
<script>
var t=0,r=0,k='$token';
function send(c,v){var f=document.getElementById('f');if(f&&f.contentWindow)f.contentWindow.postMessage({source:'bingeapi_player_command',command:c,value:v},'*');}
function seekBy(s){t=Math.max(0,t+s);send('seek',t);}
window.addEventListener('message',function(e){var d=e.data;if(!d||d.source!=='bingeapi_player')return;
 if(!r&&(d.event==='time'||d.event==='play'||d.event==='playing')){r=1;TVNha.ready(k);}
 if(d.event==='time'||d.event==='seek')t=Number(d.info)||t;
 else if(d.event==='ended')TVNha.ended(k);
 else if(d.event==='error')TVNha.error(k,String(d.info||''));});
</script></body></html>"""
    }

    /**
     * Cho trang nhúng NguonC: send()/seekBy() giống trang bọc BingeAPI nhưng tác động thẳng lên <video>;
     * báo ready / ended / error về app. Mã [token] chỉ nằm trong closure, script của trang không đọc được.
     */
    private fun videoControl() = """(function(){if(window.__tvnhaCtl)return;window.__tvnhaCtl=1;var k='$token',h=null;
function v(){return document.querySelector('video');}
window.send=function(c){var e=v();if(!e)return;if(c==='toggle'){if(e.paused)e.play();else e.pause();}else if(c==='play')e.play();else if(c==='pause')e.pause();};
window.seekBy=function(s){var e=v();if(e&&isFinite(e.currentTime))e.currentTime=Math.max(0,e.currentTime+s);};
setInterval(function(){var e=v();if(!e||e===h)return;h=e;
e.addEventListener('playing',function(){TVNha.ready(k);});e.addEventListener('ended',function(){TVNha.ended(k);});
e.addEventListener('error',function(){TVNha.error(k,'');});
if(!e.paused)TVNha.ready(k);else{var p=e.play();if(p&&p.catch)p.catch(function(){});}},500);})();"""

    private fun js(code: String) = web.evaluateJavascript(code, null)

    private fun switchEpisode(delta: Int) {
        if (PlaySession.list.size < 2) return
        load(PlaySession.index + delta)
    }

    private fun showOsd(text: String) {
        osd.text = text
        osd.visibility = View.VISIBLE
        handler.removeCallbacks(hideOsd)
        handler.postDelayed(hideOsd, 4000)
    }

    private inner class Bridge {
        // Được gọi từ luồng của WebView -> chuyển về luồng giao diện
        @JavascriptInterface
        fun ready(k: String) {
            if (k != token) return
            handler.post { if (!isFinishing) loader.set(false) }
        }

        @JavascriptInterface
        fun ended(k: String) {
            if (k != token) return
            handler.post {
                if (!isFinishing && PlaySession.index < PlaySession.list.size - 1) switchEpisode(1)
            }
        }

        @JavascriptInterface
        fun error(k: String, msg: String) {
            if (k != token) return
            handler.post {
                if (!isFinishing) {
                    loader.set(false)
                    val how = if (PlaySession.list.size > 1 && isTv) "\nBấm ▲ ▼ để chuyển tập khác" else ""
                    showOsd("${if (direct) "NguonC" else "BingeAPI"} chưa phát được tập này${if (msg.isNotBlank()) " ($msg)" else ""}$how")
                }
            }
        }
    }

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        if (customView == null && e.action == KeyEvent.ACTION_DOWN) {
            when (e.keyCode) {
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER,
                KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> { js("send('toggle')"); return true }
                KeyEvent.KEYCODE_MEDIA_PLAY -> { js("send('play')"); return true }
                KeyEvent.KEYCODE_MEDIA_PAUSE -> { js("send('pause')"); return true }
                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_MEDIA_REWIND -> { js("seekBy(-10)"); return true }
                KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> { js("seekBy(10)"); return true }
                KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_CHANNEL_UP -> { switchEpisode(-1); return true }
                KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_CHANNEL_DOWN -> { switchEpisode(1); return true }
            }
        }
        if (customView != null && e.action == KeyEvent.ACTION_UP && e.keyCode == KeyEvent.KEYCODE_BACK) {
            exitFullscreen(); return true
        }
        return super.dispatchKeyEvent(e)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && !isTv) Device.immersive(this, true)
    }

    override fun onPause() {
        super.onPause()
        if (::web.isInitialized) { js("send('pause')"); web.onPause() }
    }

    override fun onResume() {
        super.onResume()
        if (::web.isInitialized) web.onResume()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        if (::web.isInitialized) {
            (web.parent as? ViewGroup)?.removeView(web)
            web.destroy()
        }
        super.onDestroy()
    }
}
