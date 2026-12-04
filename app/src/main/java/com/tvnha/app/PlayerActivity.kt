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
    private var playGen = 0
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
                // Phim: không đổi tập bằng vuốt (dễ vuốt nhầm) — dùng nút ⏮ ⏭ trên thanh điều khiển
                if (PlaySession.movie || PlaySession.list.size < 2 || Math.abs(vy) < 900 || Math.abs(vy) < Math.abs(vx) * 1.5f) return false
                switchChannel(if (vy < 0) 1 else -1)
                return true
            }
        })
        view = findViewById(R.id.player)
        osd = findViewById(R.id.osd)
        error = findViewById(R.id.error)

        player = ExoPlayer.Builder(this).build()
        // Phim: thanh điều khiển có nút ⏮ ⏭ để đổi tập
        view.player = if (PlaySession.movie) EpisodePlayer(player) else player
        error.setOnClickListener { altServer()?.let { tryServer(it) } }
        player.addListener(object : Player.Listener {
            override fun onPlayerError(e: PlaybackException) {
                if (!retried) {
                    retried = true
                    handler.postDelayed({ play(PlaySession.index) }, 1500)
                } else {
                    error.text = if (PlaySession.movie) movieError(e.errorCode)
                    else {
                        val how = if (isTv) "Bấm ▲ ▼ để chuyển kênh khác" else "Vuốt lên / xuống để chuyển kênh khác"
                        "Kênh này hiện không xem được\nCó thể kênh đã ngừng phát hoặc mạng đang chậm.\n\n$how\n(mã lỗi ${e.errorCode})"
                    }
                    error.visibility = View.VISIBLE
                    if (isTv) error.requestFocus()
                }
            }

            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_READY) error.visibility = View.GONE
                // Phim bộ: hết tập thì tự sang tập kế
                if (state == Player.STATE_ENDED && PlaySession.movie) {
                    PlaySession.list.getOrNull(PlaySession.index)?.let { WatchHistory.markWatched(it.url) }
                    if (PlaySession.index < PlaySession.list.size - 1) switchChannel(1)
                }
            }
        })
        play(PlaySession.index)
        if (PlaySession.list.size > 1) showOsd(osd.text.toString() + "\n" + when {
            PlaySession.movie -> "Đổi tập: nút ⏮ ⏭ trên thanh điều khiển"
            isTv -> "▲ ▼ để chuyển kênh"
            else -> "Vuốt lên / xuống để chuyển kênh"
        })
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
        val gen = ++playGen
        PlaySession.movieId?.let { id ->
            if (PlaySession.movie) PlaySession.servers.getOrNull(PlaySession.server)?.let { WatchHistory.setLast(id, it.name, idx) }
        }

        // Tập VSMOV: đọc link .m3u8 thật từ trang nhúng (ở luồng nền) rồi mới phát
        if (VsmovResolver.handles(ch.url)) {
            player.stop()
            showOsd("${idx + 1}/${list.size}   ${ch.name}\nĐang tải…")
            Bg.run({ VsmovResolver.resolve(ch.url) }) { r ->
                if (isFinishing || gen != playGen) return@run
                start(ch, r.getOrDefault(ch.url), idx, list.size)
            }
            return
        }
        start(ch, ch.url, idx, list.size)
    }

    /** Phát [url] (link thật) cho kênh/tập [ch]; vị trí xem tiếp vẫn nhớ theo ch.url. */
    private fun start(ch: Channel, url: String, idx: Int, total: Int) {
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

        val item = MediaItem.Builder().setUri(url).apply {
            if (url.contains(".m3u8", true) || ch.name.contains("[hls]", true)) setMimeType(MimeTypes.APPLICATION_M3U8)
        }.build()
        // Bọc nguồn dữ liệu để bỏ phần ảnh PNG giả đặt trước đoạn video (VSMOV)
        player.setMediaSource(DefaultMediaSourceFactory(PngTsDataSource.Factory(http)).createMediaSource(item))
        // Phim: xem tiếp từ chỗ đã dừng lần trước
        if (PlaySession.movie) WatchHistory.position(ch.url).takeIf { it > 0 }?.let { player.seekTo(it) }
        player.prepare()
        player.playWhenReady = true
        showOsd("${idx + 1}/$total   ${ch.name}")
    }

    /** Ghi lại vị trí đang xem của tập hiện tại (chỉ với phim). */
    private fun savePosition() {
        // Đang chờ lấy link (chưa phát) thì đừng ghi đè vị trí cũ bằng 0
        if (!PlaySession.movie || !::player.isInitialized || player.playbackState == Player.STATE_IDLE) return
        val url = PlaySession.list.getOrNull(PlaySession.index)?.url ?: return
        WatchHistory.save(url, player.currentPosition, player.duration.coerceAtLeast(0))
    }

    // ---------- Gợi ý đổi nguồn khi tập lỗi ----------

    private fun epNumber(name: String) = Regex("\\d+").findAll(name).lastOrNull()?.value?.toIntOrNull()

    /** Nguồn khác có cùng tập đang xem (null = không có). */
    private fun altServer(): Int? {
        if (!PlaySession.movie) return null
        val cur = PlaySession.servers.getOrNull(PlaySession.server) ?: return null
        val ep = cur.episodes.getOrNull(PlaySession.index) ?: return null
        val n = epNumber(ep.name)
        return PlaySession.servers.indices.firstOrNull { i ->
            i != PlaySession.server && PlaySession.servers[i].episodes.let { eps ->
                if (n != null) eps.any { epNumber(it.name) == n } else PlaySession.index < eps.size
            }
        }
    }

    private fun movieError(code: Int): String {
        val alt = altServer()
        val cur = PlaySession.servers.getOrNull(PlaySession.server)?.name
        val head = "Tập này hiện không xem được" + (cur?.let { " ở nguồn “$it”" } ?: "") + "\nCó thể nguồn phim đang lỗi hoặc mạng đang chậm."
        val how = when {
            alt != null -> (if (isTv) "Bấm OK" else "Chạm vào đây") + " để thử nguồn “${PlaySession.servers[alt].name}”"
            PlaySession.list.size > 1 -> "Dùng nút ⏮ ⏭ để xem tập khác"
            else -> "Bấm Quay lại để chọn phim khác"
        }
        return "$head\n\n$how\n(mã lỗi $code)"
    }

    /** Chuyển sang nguồn [i], giữ đúng số tập đang xem. */
    private fun tryServer(i: Int) {
        val cur = PlaySession.servers[PlaySession.server].episodes.getOrNull(PlaySession.index) ?: return
        val n = epNumber(cur.name)
        val eps = PlaySession.servers[i].episodes
        val idx = n?.let { num -> eps.indexOfFirst { epNumber(it.name) == num } }?.takeIf { it >= 0 } ?: PlaySession.index
        PlaySession.useServer(i, idx)
        error.visibility = View.GONE
        if (PlaySession.isWebServer(i)) {
            startActivity(android.content.Intent(this, EmbedPlayerActivity::class.java))
            finish()
            return
        }
        retried = false
        play(PlaySession.index)
    }

    /** Cho thanh điều khiển hiện nút ⏮ ⏭ và bấm vào thì đổi tập. */
    private inner class EpisodePlayer(p: Player) : androidx.media3.common.ForwardingPlayer(p) {
        // Không đặt tên hasNext()/hasPrevious(): trùng hàm có sẵn của ForwardingPlayer
        private fun canGoNext() = PlaySession.index < PlaySession.list.size - 1
        private fun canGoPrev() = PlaySession.index > 0

        override fun isCommandAvailable(command: Int): Boolean = when (command) {
            Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM -> canGoNext()
            Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM -> canGoPrev()
            else -> super.isCommandAvailable(command)
        }

        override fun getAvailableCommands(): Player.Commands = super.getAvailableCommands().buildUpon()
            .addIf(Player.COMMAND_SEEK_TO_NEXT, canGoNext()).addIf(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM, canGoNext())
            .addIf(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM, canGoPrev()).build()

        override fun hasNextMediaItem() = canGoNext()
        override fun hasPreviousMediaItem() = canGoPrev()
        override fun seekToNext() { if (canGoNext()) switchChannel(1) }
        override fun seekToNextMediaItem() { if (canGoNext()) switchChannel(1) }
        override fun seekToPreviousMediaItem() { if (canGoPrev()) switchChannel(-1) }
        /** ⏮: đang xem quá 5 giây thì về đầu tập, còn không thì về tập trước. */
        override fun seekToPrevious() {
            if (currentPosition > 5_000 || !canGoPrev()) seekTo(0) else switchChannel(-1)
        }
    }

    private fun switchChannel(delta: Int) {
        savePosition()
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
                KeyEvent.KEYCODE_MEDIA_NEXT -> if (PlaySession.movie) { (view.player as? Player)?.seekToNext(); return true }
                KeyEvent.KEYCODE_MEDIA_PREVIOUS -> if (PlaySession.movie) { (view.player as? Player)?.seekToPrevious(); return true }
                // Phim: ▲ ▼ chỉ mở thanh điều khiển (tránh bấm nhầm nhảy tập); IPTV: đổi kênh
                KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> if (!controls) {
                    if (PlaySession.movie) view.showController()
                    else switchChannel(if (e.keyCode == KeyEvent.KEYCODE_DPAD_UP) -1 else 1)
                    return true
                }
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> if (error.visibility == View.VISIBLE) {
                    altServer()?.let { tryServer(it); return true }
                } else if (!controls) {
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
        savePosition()
        player.stop()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        player.release()
        super.onDestroy()
    }
}
