package com.tvnha.app

import android.app.Activity
import android.content.pm.ActivityInfo
import android.view.GestureDetector
import android.view.MotionEvent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.widget.TextView
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView

@OptIn(UnstableApi::class)
class PlayerActivity : Activity() {
    private lateinit var player: ExoPlayer
    private lateinit var view: PlayerView
    private lateinit var osd: TextView
    private lateinit var error: TextView
    private val handler = Handler(Looper.getMainLooper())
    private val hideOsd = Runnable { osd.visibility = View.GONE }
    private var retried = false
    private var isTv = true
    private lateinit var gestures: GestureDetector

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        isTv = Device.isTv(this)
        if (!isTv) {
            // Điện thoại: xem ngang, toàn màn hình
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            Device.immersive(this, true)
        }
        setContentView(R.layout.activity_player)
        // Vuốt lên / xuống để đổi kênh (màn cảm ứng)
        gestures = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onFling(e1: MotionEvent?, e2: MotionEvent, vx: Float, vy: Float): Boolean {
                if (PlaySession.list.size < 2 || Math.abs(vy) < 900 || Math.abs(vy) < Math.abs(vx) * 1.5f) return false
                switchChannel(if (vy < 0) 1 else -1)
                return true
            }
        })
        view = findViewById(R.id.player)
        osd = findViewById(R.id.osd)
        error = findViewById(R.id.error)

        player = ExoPlayer.Builder(this).build()
        view.player = player
        player.addListener(object : Player.Listener {
            override fun onPlayerError(e: PlaybackException) {
                if (!retried) {
                    retried = true
                    handler.postDelayed({ play(PlaySession.index) }, 1500)
                } else {
                    error.text = "Không phát được kênh này\n${e.errorCodeName}\n\n▲ ▼ để chuyển kênh"
                    error.visibility = View.VISIBLE
                }
            }

            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_READY) error.visibility = View.GONE
            }
        })
        play(PlaySession.index)
        if (!isTv && PlaySession.list.size > 1) showOsd(osd.text.toString() + "\nVuốt lên / xuống để đổi kênh")
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (::gestures.isInitialized && gestures.onTouchEvent(ev)) return true
        return super.dispatchTouchEvent(ev)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && !isTv) Device.immersive(this, true)
    }

    private fun play(i: Int) {
        val list = PlaySession.list
        if (list.isEmpty()) { finish(); return }
        val idx = ((i % list.size) + list.size) % list.size
        PlaySession.index = idx
        val ch = list[idx]
        error.visibility = View.GONE

        val headers = HashMap<String, String>()
        ch.referer?.let { ref ->
            headers["Referer"] = ref
            val u = Uri.parse(ref)
            if (u.scheme != null && u.host != null) headers["Origin"] = "${u.scheme}://${u.host}"
        }
        val http = DefaultHttpDataSource.Factory()
            .setUserAgent(ch.userAgent ?: Http.UA)
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(15_000)
            .setReadTimeoutMs(15_000)
            .setDefaultRequestProperties(headers)

        val item = MediaItem.Builder().setUri(ch.url).apply {
            if (ch.url.contains(".m3u8", true) || ch.name.contains("[hls]", true)) setMimeType(MimeTypes.APPLICATION_M3U8)
        }.build()
        player.setMediaSource(DefaultMediaSourceFactory(http).createMediaSource(item))
        player.prepare()
        player.playWhenReady = true
        showOsd("${idx + 1}/${list.size}   ${ch.name}")
    }

    private fun switchChannel(delta: Int) {
        retried = false
        handler.removeCallbacksAndMessages(null)
        play(PlaySession.index + delta)
    }

    private fun showOsd(text: String) {
        osd.text = text
        osd.visibility = View.VISIBLE
        handler.removeCallbacks(hideOsd)
        handler.postDelayed(hideOsd, 4000)
    }

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        if (e.action == KeyEvent.ACTION_DOWN) {
            val controls = view.isControllerFullyVisible
            when (e.keyCode) {
                KeyEvent.KEYCODE_CHANNEL_UP -> { switchChannel(-1); return true }
                KeyEvent.KEYCODE_CHANNEL_DOWN -> { switchChannel(1); return true }
                KeyEvent.KEYCODE_DPAD_UP -> if (!controls) { switchChannel(-1); return true }
                KeyEvent.KEYCODE_DPAD_DOWN -> if (!controls) { switchChannel(1); return true }
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> if (!controls) {
                    view.showController()
                    showOsd("${PlaySession.index + 1}/${PlaySession.list.size}   ${PlaySession.list[PlaySession.index].name}")
                    return true
                }
            }
        }
        return super.dispatchKeyEvent(e)
    }

    override fun onStart() {
        super.onStart()
        if (::player.isInitialized && player.playbackState == Player.STATE_IDLE) play(PlaySession.index)
    }

    override fun onStop() {
        super.onStop()
        player.stop()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        player.release()
        super.onDestroy()
    }
}
