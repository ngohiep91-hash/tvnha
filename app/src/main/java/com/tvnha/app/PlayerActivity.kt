package com.tvnha.app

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
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.ui.PlayerView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView

@OptIn(UnstableApi::class)
class PlayerActivity : TvActivity() {
    private companion object { const val SLEEP_END_OF_SONG = -1L }

    private lateinit var player: ExoPlayer
    private lateinit var view: PlayerView
    private lateinit var osd: TextView
    private lateinit var error: TextView
    private lateinit var loader: Loader
    private val handler = Handler(Looper.getMainLooper())
    private val hideOsd = Runnable { osd.visibility = View.GONE }
    private var retried = false
    /** Nguồn đã lỗi ở tập này (tự đổi nguồn không quay lại); xoá khi phát được hoặc đổi tập. */
    private val failedServers = HashSet<String>()
    /** Tập đang phát + link thật, để nạp lại khi thêm phụ đề. */
    private var curCh: Channel? = null
    private var curUrl = ""
    /** Luồng tiếng riêng phải ghép với [curUrl] (YouTube không có HLS); null = đã có tiếng. */
    private var curAudio: String? = null
    /** Phụ đề tải từ OpenSubtitles cho tập đang xem (null = không dùng). */
    private var subUri: Uri? = null
    private var okLongHandled = false
    /** Lúc bắt đầu giữ OK thanh điều khiển đang ẩn (lần bấm đầu sẽ mở nó ra). */
    private var okFromHidden = false
    private var playGen = 0
    /** Màn đang phát nhạc (bìa + lời chạy); null = đang xem video. */
    private var now: NowPlaying? = null
    /** Bài đang phát (null = chưa lấy được link); radio có seconds = 0. */
    private var curSong: Yt.Song? = null
    /** Thứ tự gốc của danh sách khi đang trộn bài (null = không trộn). */
    private var unshuffled: List<Channel>? = null
    private var equalizer: android.media.audiofx.Equalizer? = null
    /** Rời màn hình giữa bài (link bài -> chỗ dừng): quay lại thì nghe tiếp. */
    private var songPaused: Pair<String, Long>? = null
    /** Số bài lỗi liên tiếp đã tự bỏ qua; đủ 3 thì dừng (nhiều khả năng do mất mạng). */
    private var skipped = 0
    /** Bài kế đã được lấy sẵn link. */
    private var prepared = ""
    /** Hẹn giờ tắt: thời điểm (ms, đồng hồ máy); 0 = không hẹn, [SLEEP_END_OF_SONG] = hết bài này. */
    private var sleepAt = 0L
    private var isTv = true
    private lateinit var gestures: GestureDetector

    // Phim bộ: "Bỏ qua giới thiệu" đầu tập, thẻ đếm ngược sang tập kế cuối tập
    private lateinit var skipBtn: TextView
    private lateinit var nextCard: View
    private lateinit var nextName: TextView
    private lateinit var nextNow: TextView
    private var skipUsed = false
    private var nextCancelled = false
    /** Handler riêng: switchChannel() xoá hết việc của [handler], không được xoá vòng kiểm tra này. */
    private val ticker = Handler(Looper.getMainLooper())
    // IPTV: bảng danh sách kênh đè lên video
    private lateinit var chPanel: View
    private lateinit var chList: RecyclerView
    private lateinit var chBtn: View
    private val chAdapter = ChannelListAdapter()
    /** Dùng cờ thay vì visibility: lúc đang chạy hiệu ứng đóng, bảng vẫn VISIBLE nhưng phím phải về trình phát. */
    private var panelOpen = false
    /** Chạm ra ngoài để đóng bảng: nuốt nốt cả cử chạm đó (không cho thành vuốt đổi kênh). */
    private var swallowTouch = false
    private val hidePanel = Runnable { closeChannels() }
    private val isLive get() = !PlaySession.movie

    private val tick = object : Runnable {
        override fun run() {
            updateOverlays()
            now?.update(player.currentPosition, player.duration)
            if (PlaySession.music) {
                prepareNext()
                if (sleepAt > 0 && System.currentTimeMillis() >= sleepAt) { finish(); return }
            }
            // Nhạc: nhịp dày hơn để lời đổi câu kịp tiếng hát
            ticker.postDelayed(this, if (now != null) 150 else 500)
        }
    }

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
        loader = Loader(findViewById(R.id.loading))
        skipBtn = findViewById(R.id.skip_intro)
        nextCard = findViewById(R.id.next_card)
        nextName = findViewById(R.id.next_name)
        nextNow = findViewById(R.id.next_now)
        skipBtn.setOnClickListener { skipIntro() }
        nextNow.setOnClickListener { playNextNow() }
        findViewById<View>(R.id.next_cancel).setOnClickListener { cancelNext() }
        // Màn cảm ứng: chạm thẳng vào nút, không cần dòng hướng dẫn remote
        if (!isTv) findViewById<View>(R.id.next_hint).visibility = View.GONE

        chPanel = findViewById(R.id.ch_panel)
        chList = findViewById(R.id.ch_list)
        chBtn = findViewById(R.id.ch_btn)
        chList.layoutManager = LinearLayoutManager(this)
        chList.adapter = chAdapter
        findViewById<TextView>(R.id.ch_hint).text =
            if (isTv) "▲ ▼ chọn kênh · OK để xem · ◀ hoặc Quay lại để đóng" else "Chạm vào kênh để xem · chạm ra ngoài để đóng"
        chBtn.setOnClickListener { openChannels() }

        player = ExoPlayer.Builder(this).apply {
            // Kênh trực tiếp: có 1 giây dữ liệu là phát (mặc định 2,5 giây), chuyển kênh lên hình nhanh hơn;
            // bộ đệm tối đa giữ mặc định để mạng chập chờn không giật
            if (isLive) setLoadControl(DefaultLoadControl.Builder().setBufferDurationsMs(
                DefaultLoadControl.DEFAULT_MIN_BUFFER_MS, DefaultLoadControl.DEFAULT_MAX_BUFFER_MS, 1_000, 2_000).build())
        }.build()
        // Phim: thanh điều khiển có nút ⏮ ⏭ để đổi tập
        view.player = if (PlaySession.movie) EpisodePlayer(player) else player
        // Nhạc: lớp phủ nằm dưới thanh điều khiển của PlayerView
        if (PlaySession.music) {
            now = NowPlaying(this).also { view.overlayFrameLayout?.addView(it) }
            applySound()
        }
        // IPTV trên tivi: không cần dừng / tua / chuyển tiếp — chỉ ▲ ▼ đổi kênh, OK / ◀ mở danh sách kênh
        if (isTv && isLive) view.useController = false
        // Màn cảm ứng, IPTV: nút "Danh sách kênh" hiện / ẩn cùng thanh điều khiển
        if (!isTv && isLive && PlaySession.list.size > 1) {
            view.setControllerVisibilityListener(PlayerView.ControllerVisibilityListener { v ->
                chBtn.visibility = if (v == View.VISIBLE && !panelOpen) View.VISIBLE else View.GONE
            })
        }
        if (!isTv && PlaySession.movie) {
            val menuBtn = findViewById<View>(R.id.menu_btn)
            menuBtn.setOnClickListener { showMenu() }
            view.setControllerVisibilityListener(PlayerView.ControllerVisibilityListener { v -> menuBtn.visibility = v })
        }
        error.setOnClickListener {
            val alt = altServer()
            if (alt != null) tryServer(alt) else if (isLive) openChannels()
        }
        player.addListener(object : Player.Listener {
            override fun onPlayerError(e: PlaybackException) {
                if (!retried) {
                    retried = true
                    handler.postDelayed({ play(PlaySession.index) }, 1500)
                } else {
                    // Phim: tự chuyển sang nguồn khác có cùng tập (mỗi nguồn thử một lần)
                    if (PlaySession.movie) {
                        val cur = PlaySession.servers.getOrNull(PlaySession.server)?.name
                        cur?.let { failedServers.add(it) }
                        altServer()?.let { alt ->
                            Ui.toast(this@PlayerActivity, "Nguồn “$cur” lỗi, đang chuyển sang “${PlaySession.servers[alt].name}”…")
                            tryServer(alt)
                            return
                        }
                    }
                    if (skipSong()) return
                    loader.set(false)
                    // IPTV: kênh lỗi thì tạm ẩn khỏi danh sách (30 phút)
                    if (!PlaySession.movie) PlaySession.list.getOrNull(PlaySession.index)?.let { DeadChannels.mark(it) }
                    error.text = if (PlaySession.music) "Không phát được “${PlaySession.list.getOrNull(PlaySession.index)?.name}”\nCó thể mạng đang chậm hoặc nguồn đang lỗi.\n\nDùng nút ⏮ ⏭ để nghe mục khác\n(mã lỗi ${e.errorCode})"
                    else if (PlaySession.movie) movieError(e.errorCode)
                    else {
                        val how = if (isTv) "Bấm ▲ ▼ để chuyển kênh khác, hoặc OK để mở danh sách kênh"
                        else "Vuốt lên / xuống để chuyển kênh khác,\nhoặc chạm vào đây để mở danh sách kênh"
                        val m = PlaySession.list.getOrNull(PlaySession.index)?.match
                        val t = System.currentTimeMillis()
                        if (m?.upcoming(t) == true) "Trận này chưa bắt đầu\n${m.title}\n${m.whenText(t)}\n\n$how"
                        else "Kênh này hiện không xem được\nCó thể kênh đã ngừng phát hoặc mạng đang chậm.\n\n$how\n(mã lỗi ${e.errorCode})"
                    }
                    error.visibility = View.VISIBLE
                    if (isTv) error.requestFocus()
                }
            }

            /** Radio: nhiều đài gửi kèm tên bài đang phát. */
            override fun onMediaMetadataChanged(m: androidx.media3.common.MediaMetadata) {
                if (PlaySession.music && curSong?.seconds == 0L) m.title?.toString()?.takeIf { it.isNotBlank() }?.let { now?.artist(it) }
            }

            override fun onPlaybackStateChanged(state: Int) {
                // Vòng xoay: hiện khi đang chờ dữ liệu, ẩn khi có hình hoặc hết phim
                when (state) {
                    Player.STATE_BUFFERING -> loader.set(true)
                    Player.STATE_READY, Player.STATE_ENDED -> loader.set(false)
                }
                if (state == Player.STATE_READY) { error.visibility = View.GONE; failedServers.clear() }
                if (state == Player.STATE_READY && isLive) { handler.removeCallbacks(markRecent); handler.postDelayed(markRecent, 10_000) }
                if (PlaySession.music) {
                    // Radio nghe hàng giờ: lần rớt mạng nào cũng được tự nối lại
                    val radio = curSong?.seconds == 0L
                    if (state == Player.STATE_READY) skipped = 0
                    if (state == Player.STATE_READY && radio) retried = false
                    if (state == Player.STATE_ENDED) when {
                        sleepAt == SLEEP_END_OF_SONG -> finish()
                        radio -> handler.postDelayed({ play(PlaySession.index) }, 1500)
                        MusicLibrary.repeat == 2 -> player.seekTo(0)
                        PlaySession.index < PlaySession.list.size - 1 || MusicLibrary.repeat == 1 -> switchChannel(1)
                    }
                    return
                }
                // Phim bộ: hết tập thì tự sang tập kế
                if (state == Player.STATE_ENDED && PlaySession.movie) {
                    PlaySession.list.getOrNull(PlaySession.index)?.let { WatchHistory.markWatched(it.url) }
                    when {
                        // Đã bấm Huỷ ở thẻ "Tập tiếp theo": dừng lại, hiện thanh điều khiển
                        PlaySession.index < PlaySession.list.size - 1 && nextCancelled -> { hideOverlays(); view.showController() }
                        PlaySession.index < PlaySession.list.size - 1 -> switchChannel(1)
                        // Hết tập cuối: bỏ phim khỏi hàng "Xem tiếp"
                        else -> PlaySession.movieId?.let { MovieLibrary.finish(it) }
                    }
                }
            }
        })
        play(PlaySession.index)
        if (PlaySession.list.size > 1) showOsd(osd.text.toString() + "\n" + when {
            PlaySession.youtube -> "Hết video tự phát video gợi ý · nút ⏭ để chuyển"
            PlaySession.movie -> "Đổi tập: nút ⏮ ⏭ trên thanh điều khiển"
            isTv -> "▲ ▼ chuyển kênh  ·  OK mở danh sách kênh"
            else -> "Vuốt lên / xuống để chuyển kênh  ·  chạm màn hình để mở danh sách"
        })
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (swallowTouch) {
            if (ev.actionMasked == MotionEvent.ACTION_UP || ev.actionMasked == MotionEvent.ACTION_CANCEL) swallowTouch = false
            return true
        }
        if (panelOpen) {
            if (ev.actionMasked == MotionEvent.ACTION_DOWN) {
                val r = android.graphics.Rect()
                chPanel.getGlobalVisibleRect(r)
                if (!r.contains(ev.rawX.toInt(), ev.rawY.toInt())) { closeChannels(); swallowTouch = true; return true }
                bumpPanel()
            }
            // Đang mở bảng: vuốt là cuộn danh sách, không đổi kênh
            return super.dispatchTouchEvent(ev)
        }
        if (::gestures.isInitialized && gestures.onTouchEvent(ev)) return true
        return super.dispatchTouchEvent(ev)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && !isTv) Device.immersive(this, true)
    }

    /** Xem được 10 giây mới tính là đã xem, lướt ngang các kênh thì không. */
    private val markRecent = Runnable { if (isLive && player.isPlaying) PlaySession.list.getOrNull(PlaySession.index)?.let { Prefs.addRecentChannel(it.url) } }

    private fun play(i: Int) {
        val list = PlaySession.list
        if (list.isEmpty()) { finish(); return }
        val idx = ((i % list.size) + list.size) % list.size
        PlaySession.index = idx
        val ch = list[idx]
        error.visibility = View.GONE
        skipUsed = false
        nextCancelled = false
        subUri = null
        hideOverlays()
        val gen = ++playGen
        PlaySession.movieId?.let { id ->
            if (PlaySession.movie) PlaySession.servers.getOrNull(PlaySession.server)?.let { WatchHistory.setLast(id, it.name, idx) }
        }

        if (PlaySession.music) {
            curSong = null
            now?.song(ch.name, ch.group)
            showMusicInfo()
            MusicLibrary.local(ch.url)?.let { (song, file) ->
                start(ch, Uri.fromFile(file).toString(), idx, list.size)
                songStarted(song, gen)
                return
            }
        }

        // Tập VSMOV: lần đầu phát thẳng link .m3u8; lỗi (lần thử lại) mới đọc link ký trong trang nhúng
        if (VsmovResolver.handles(ch.url) && !retried) {
            start(ch, VsmovResolver.direct(ch.url), idx, list.size)
            return
        }
        // YouTube: đọc link thật qua NewPipeExtractor (luồng nền) rồi phát
        if (Yt.handles(ch.url)) {
            player.stop()
            loader.set(true)
            showOsd("${idx + 1}/${list.size}   ${ch.name}\nĐang tải…")
            Bg.run({ Yt.resolve(ch.url) }) { r ->
                if (isFinishing || gen != playGen) return@run
                r.onSuccess {
                    start(ch, it.url, idx, list.size, it.audio)
                    if (PlaySession.music) songStarted(Yt.Song(ch.name, ch.group.ifBlank { it.artist }.removeSuffix(" - Topic"), it.seconds, ch.logo ?: it.thumb, ch.url), gen)
                    else (ch.logo ?: it.thumb)?.let { t -> showArtwork(t, gen) }
                }.onFailure {
                    if (skipSong()) return@onFailure
                    loader.set(false)
                    error.text = "Không mở được video YouTube này\n${it.message ?: ""}\n\n" +
                        if (list.size > 1) "Dùng nút ⏮ ⏭ để xem video khác" else "Bấm Quay lại để chọn video khác"
                    error.visibility = View.VISIBLE
                }
            }
            return
        }
        if (VsmovResolver.handles(ch.url)) {
            player.stop()
            loader.set(true)
            showOsd("${idx + 1}/${list.size}   ${ch.name}\nĐang tải…")
            Bg.run({ VsmovResolver.resolve(ch.url) }) { r ->
                if (isFinishing || gen != playGen) return@run
                start(ch, r.getOrDefault(ch.url), idx, list.size)
            }
            return
        }
        start(ch, ch.url, idx, list.size)
        if (PlaySession.music) songStarted(Yt.Song(ch.name, ch.group, 0, ch.logo, ch.url), gen)
        if (panelOpen) chAdapter.notifyDataSetChanged()
    }

    /** Đã có link phát của [song]: hiện ca sĩ, ảnh bìa, lời; ghi vào "Nghe gần đây". */
    private fun songStarted(song: Yt.Song, gen: Int) {
        curSong = song
        MusicLibrary.addRecent(song)
        now?.artist(song.artist)
        song.thumb?.let { showArtwork(it, gen) }
        if (song.seconds > 0) { loadLyrics(song, gen); extendQueue(song) }
        showMusicInfo()
    }

    /** Đang ở bài cuối danh sách: nối thêm bài tương tự để nhạc không tắt (không nối khi đang lặp). */
    private fun extendQueue(song: Yt.Song) {
        if (PlaySession.index < PlaySession.list.size - 1 || MusicLibrary.repeat != 0) return
        Bg.run({ Yt.similar(song.url) }) { r ->
            // Trong lúc chờ có thể đã đổi bài hoặc bật lặp
            if (isFinishing || curSong !== song || MusicLibrary.repeat != 0) return@run
            val more = r.getOrDefault(emptyList()).filter { s -> PlaySession.list.none { it.url == s.url } }.map { Channel(it.title, it.url, it.thumb, it.artist, null, null) }
            PlaySession.list += more
            unshuffled = unshuffled?.plus(more)
            showMusicInfo()
        }
    }

    private fun nextSong() = PlaySession.list.getOrNull(PlaySession.index + 1) ?: PlaySession.list.firstOrNull().takeIf { MusicLibrary.repeat == 1 }

    /** Còn dưới 30 giây: lấy sẵn link bài kế ([Yt.resolve] tự nhớ) để chuyển bài gần như liền mạch. */
    private fun prepareNext() {
        val left = player.duration - player.currentPosition
        if (player.playbackState != Player.STATE_READY || player.duration <= 0 || left > 30_000 || MusicLibrary.repeat == 2) return
        val url = nextSong()?.url ?: return
        if (url == prepared || !Yt.handles(url)) return
        prepared = url
        if (MusicLibrary.local(url) == null) Bg.run({ Yt.resolve(url) }) { }
    }

    /** Bài không phát được thì tự sang bài kế; false = không bỏ qua (radio, hết bài, hoặc đã lỗi 3 bài liền). */
    private fun skipSong(): Boolean {
        val ch = PlaySession.list.getOrNull(PlaySession.index)
        if (!PlaySession.music || ch == null || !Yt.isMusic(ch.url) || skipped >= 3 || PlaySession.index >= PlaySession.list.size - 1) return false
        skipped++
        Ui.toast(this, "Không phát được “${ch.name}”, chuyển bài kế")
        switchChannel(1)
        return true
    }

    /**
     * Tìm lời chạy theo bài; không có hoặc lỗi mạng thì thôi, nhạc vẫn phát bình thường.
     * Luồng riêng chứ không dùng [Bg] (chỉ 2 luồng): kho lời chậm không được làm bài kế phải chờ.
     */
    private fun loadLyrics(s: Yt.Song, gen: Int) {
        kotlin.concurrent.thread {
            val lines = runCatching { Lyrics.find(s.title, s.artist, s.seconds) }.getOrDefault(emptyList())
            runOnUiThread { if (!isFinishing && gen == playGen) now?.lyrics(lines) }
        }
    }

    /** Ảnh bìa bài hát: đưa vào màn đang phát nhạc; video chỉ có tiếng thì hiện thay màn đen. */
    private fun showArtwork(url: String, gen: Int) {
        Bg.run({ Http.getBytes(url) }) { r ->
            if (isFinishing || gen != playGen) return@run
            val bmp = r.getOrNull()?.let { android.graphics.BitmapFactory.decodeByteArray(it, 0, it.size) } ?: return@run
            now?.let { it.cover(bmp); return@run }
            view.defaultArtwork = android.graphics.drawable.BitmapDrawable(resources, bmp)
        }
    }

    /** Phát [url] (link thật) cho kênh/tập [ch]; vị trí xem tiếp vẫn nhớ theo ch.url. */
    private fun start(ch: Channel, url: String, idx: Int, total: Int, audio: String? = null) {
        curCh = ch
        curUrl = url
        curAudio = audio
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
            if (url.contains(".m3u8", true) || url.contains("/api/manifest/hls_") || ch.name.contains("[hls]", true)) setMimeType(MimeTypes.APPLICATION_M3U8)
            subUri?.let {
                setSubtitleConfigurations(listOf(MediaItem.SubtitleConfiguration.Builder(it)
                    .setMimeType(MimeTypes.APPLICATION_SUBRIP).setLanguage("vi")
                    .setSelectionFlags(C.SELECTION_FLAG_DEFAULT).build()))
            }
        }.build()
        // Bọc nguồn dữ liệu để bỏ phần ảnh PNG giả đặt trước đoạn video (VSMOV)
        // Phim: cắt thêm đoạn quảng cáo chèn trong playlist (KKPhim); IPTV giữ nguyên
        // DefaultDataSource: đọc được cả file phụ đề đã tải về máy (file://)
        // Nhạc / radio: đọc thẳng, bước soi ảnh PNG phải chờ đủ 16 KB nên radio lên tiếng chậm vài giây
        val source = DefaultDataSource.Factory(this, http)
        val data = if (PlaySession.music) source else PngTsDataSource.Factory(source).let { if (PlaySession.movie) HlsAdCut.Source.Factory(it) else it }
        val factory = DefaultMediaSourceFactory(data)
        val video = factory.createMediaSource(item)
        player.setMediaSource(audio?.let { MergingMediaSource(video, factory.createMediaSource(MediaItem.fromUri(it))) } ?: video)
        // YouTube có tới 4K VP9: giới hạn 1080p cho TV box yếu khỏi giật (vẫn chọn tay được trong menu Chất lượng)
        if (PlaySession.youtube) player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().setMaxVideoSize(1920, 1080).build()
        // Vài đài radio kèm cả hình: màn nhạc che hết nên khỏi tải
        if (PlaySession.music) player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, true).build()
        // Phim: xem tiếp từ chỗ đã dừng lần trước; nhạc: luôn từ đầu bài, trừ khi vừa rời màn hình giữa bài
        if (PlaySession.music) { songPaused?.let { (u, at) -> if (u == ch.url) player.seekTo(at) }; songPaused = null }
        else if (PlaySession.movie) WatchHistory.position(ch.url).takeIf { it > 0 }?.let { player.seekTo(it) }
        player.prepare()
        player.playWhenReady = true
        showOsd(osdText(idx, total, ch))
    }

    /** Dòng chữ khi chuyển kênh / tập; kênh IPTV có lịch thì thêm chương trình đang phát và kế tiếp. */
    private fun osdText(idx: Int, total: Int, ch: Channel): String {
        val head = "${idx + 1}/$total   ${if (PlaySession.movie) ch.name else ch.label}"
        if (PlaySession.movie) return head
        ch.match?.let { return head + "\n" + it.whenText(System.currentTimeMillis()) }
        val now = Epg.now(ch) ?: return head
        val next = Epg.next(ch)
        return head + "\nĐang phát  ${Epg.hhmm(now.start)}–${Epg.hhmm(now.stop)}  ${now.title}" +
            (next?.let { "\nTiếp theo  ${Epg.hhmm(it.start)}  ${it.title}" } ?: "")
    }

    /** Ghi lại vị trí đang xem của tập hiện tại (chỉ với phim). */
    private fun savePosition() {
        // Đang chờ lấy link (chưa phát) thì đừng ghi đè vị trí cũ bằng 0
        if (!PlaySession.movie || PlaySession.music || !::player.isInitialized || player.playbackState == Player.STATE_IDLE) return
        val url = PlaySession.list.getOrNull(PlaySession.index)?.url ?: return
        WatchHistory.save(url, player.currentPosition, player.duration.coerceAtLeast(0))
        // Tiến độ cho hàng "Xem tiếp"; xem gần hết tập cuối thì bỏ phim khỏi hàng
        val id = PlaySession.movieId ?: return
        val eps = PlaySession.servers.getOrNull(PlaySession.server)?.episodes.orEmpty()
        val ep = if (eps.size > 1) eps.getOrNull(PlaySession.index)?.name.orEmpty() else ""
        val pos = player.currentPosition
        val dur = player.duration
        val lastEp = PlaySession.index >= PlaySession.list.size - 1
        if (lastEp && dur > 0 && pos > dur - 60_000) MovieLibrary.finish(id) else MovieLibrary.progress(id, ep, pos, dur)
    }

    // ---------- Bỏ qua giới thiệu / Tập tiếp theo ----------

    private fun hasNextEp() = PlaySession.index < PlaySession.list.size - 1

    /** Gọi mỗi 0,5 giây: hiện / ẩn nút "Bỏ qua giới thiệu" và thẻ "Tập tiếp theo". */
    private fun updateOverlays() {
        val state = player.playbackState
        if (!PlaySession.movie || PlaySession.youtube || PlaySession.list.size < 2 || state == Player.STATE_IDLE || error.visibility == View.VISIBLE) {
            hideOverlays(); return
        }
        val pos = player.currentPosition
        val dur = player.duration
        // Chỉ với tập dài hơn 5 phút (tránh trailer / clip ngắn)
        val longEp = dur > 5 * 60_000
        val left = dur - pos
        val wantNext = longEp && hasNextEp() && !nextCancelled && state == Player.STATE_READY && left in 0L..20_000L
        if (wantNext) {
            val eps = PlaySession.servers.getOrNull(PlaySession.server)?.episodes
            nextName.text = eps?.getOrNull(PlaySession.index + 1)?.name ?: "Tập kế"
            nextNow.text = "▶  Xem ngay · ${(left + 999) / 1000}"
        }
        // Đầu tập (giây 5 tới phút 2): nút bỏ qua 90 giây giới thiệu
        val wantSkip = !wantNext && longEp && !skipUsed && state == Player.STATE_READY && pos in 5_000L..120_000L
        setShown(nextCard, wantNext, nextNow)
        setShown(skipBtn, wantSkip, skipBtn)
    }

    private fun setShown(v: View, on: Boolean, focus: View) {
        if (on == (v.visibility == View.VISIBLE)) return
        if (!on) { v.visibility = View.GONE; return }
        v.alpha = 0f
        v.visibility = View.VISIBLE
        v.animate().alpha(1f).setDuration(200).start()
        if (isTv && !view.isControllerFullyVisible) focus.requestFocus()
    }

    private fun hideOverlays() {
        if (!::skipBtn.isInitialized) return
        skipBtn.visibility = View.GONE
        nextCard.visibility = View.GONE
    }

    private fun skipIntro() {
        skipUsed = true
        skipBtn.visibility = View.GONE
        val dur = player.duration
        val to = player.currentPosition + 90_000
        player.seekTo(if (dur > 0) minOf(to, dur - 5_000) else to)
    }

    private fun playNextNow() {
        hideOverlays()
        if (hasNextEp()) {
            PlaySession.list.getOrNull(PlaySession.index)?.let { WatchHistory.markWatched(it.url) }
            switchChannel(1)
        }
    }

    private fun cancelNext() {
        nextCancelled = true
        nextCard.visibility = View.GONE
    }

    // ---------- Menu: Chất lượng / Tốc độ / Phụ đề ----------

    private fun dialog() = android.app.AlertDialog.Builder(this, R.style.Theme_TVNha_Dialog)
    private fun mark(on: Boolean) = if (on) "✓   " else "     "

    private fun showMenu() {
        if (!::player.isInitialized) return
        if (PlaySession.music) { showMusicMenu(); return }
        val items = ArrayList<Pair<String, () -> Unit>>()
        items.add("Chất lượng: ${qualityLabel()}" to ::chooseQuality)
        if (PlaySession.movie) {
            items.add("Tốc độ: ${speedLabel(player.playbackParameters.speed)}" to ::chooseSpeed)
            if (PlaySession.imdb != null) items.add("Phụ đề tiếng Việt: ${if (subUri != null) "Đang bật" else "Tắt"}" to ::chooseSubtitle)
        }
        dialog().setItems(items.map { it.first }.toTypedArray()) { _, w -> items[w].second() }.show()
    }

    // ---------- Nhạc: yêu thích / tải về / trộn / lặp / âm thanh ----------

    private val repeatNames = listOf("Tắt", "Cả danh sách", "Một bài")

    private fun showMusicMenu() {
        val items = ArrayList<Pair<String, () -> Unit>>()
        curSong?.let { items.addAll(MusicLibrary.actions(it)) }
        if (curSong?.seconds != 0L) {
            if (PlaySession.list.size > 2) items.add("Trộn bài: ${if (unshuffled != null) "Bật" else "Tắt"}" to ::toggleShuffle)
            items.add("Lặp lại: ${repeatNames[MusicLibrary.repeat]}" to {
                choose("Lặp lại", repeatNames, MusicLibrary.repeat) { MusicLibrary.repeat = it }
            })
            items.add("Tốc độ: ${speedLabel(player.playbackParameters.speed)}" to ::chooseSpeed)
        }
        items.add("Hẹn giờ tắt: ${sleepLabel() ?: "Tắt"}" to ::chooseSleep)
        items.add("Âm thanh: ${SoundPreset.ALL[MusicLibrary.sound].name}" to {
            choose("Âm thanh", SoundPreset.ALL.map { it.name }, MusicLibrary.sound) { MusicLibrary.sound = it; applySound(true) }
        })
        dialog().setItems(items.map { it.first }.toTypedArray()) { _, w -> items[w].second(); showMusicInfo() }.show()
    }

    private fun sleepLabel() = when (sleepAt) { 0L -> null; SLEEP_END_OF_SONG -> "hết bài này"; else -> "lúc ${Epg.hhmm(sleepAt)}" }

    private fun chooseSleep() {
        val minutes = listOf(15, 30, 45, 60, 90)
        val names = listOf("Tắt") + minutes.map { "Sau $it phút" } + if (curSong?.seconds != 0L) listOf("Hết bài này") else emptyList()
        choose("Hẹn giờ tắt nhạc", names, if (sleepAt == 0L) 0 else if (sleepAt == SLEEP_END_OF_SONG) names.size - 1 else -1) { i ->
            sleepAt = when (i) {
                0 -> 0L
                in 1..minutes.size -> System.currentTimeMillis() + minutes[i - 1] * 60_000L
                else -> SLEEP_END_OF_SONG
            }
        }
    }

    private fun choose(title: String, names: List<String>, cur: Int, pick: (Int) -> Unit) {
        dialog().setTitle(title).setItems(names.mapIndexed { i, n -> mark(i == cur) + n }.toTypedArray()) { _, w -> pick(w); showMusicInfo() }.show()
    }

    /** Trộn các bài khác quanh bài đang phát; tắt thì trả lại thứ tự gốc. Bài đang phát không bị ngắt. */
    private fun toggleShuffle() {
        val cur = PlaySession.list[PlaySession.index]
        val original = unshuffled
        if (original == null) {
            unshuffled = PlaySession.list
            PlaySession.list = listOf(cur) + (PlaySession.list - cur).shuffled()
        } else {
            unshuffled = null
            PlaySession.list = original
        }
        PlaySession.index = PlaySession.list.indexOf(cur)
    }

    private fun showMusicInfo() {
        now?.info(nextSong()?.name.takeIf { MusicLibrary.repeat != 2 }, listOfNotNull(
            "♥".takeIf { curSong?.let(MusicLibrary::isFavorite) == true },
            "Trộn bài".takeIf { unshuffled != null },
            when (MusicLibrary.repeat) { 1 -> "Lặp danh sách"; 2 -> "Lặp một bài"; else -> null },
            sleepLabel()?.let { "Tắt $it" },
            "Giữ OK: tuỳ chọn".takeIf { isTv },
        ).joinToString("  ·  "))
    }

    /** Vài TV box không có bộ chỉnh âm: để nguyên tiếng gốc, chỉ báo khi người dùng vừa tự chọn. */
    private fun applySound(byUser: Boolean = false) {
        val preset = SoundPreset.ALL[MusicLibrary.sound]
        try {
            val eq = equalizer ?: android.media.audiofx.Equalizer(0, player.audioSessionId).also { equalizer = it }
            val (min, max) = eq.bandLevelRange
            for (b in 0 until eq.numberOfBands) {
                val hz = eq.getCenterFreq(b.toShort()) / 1000
                eq.setBandLevel(b.toShort(), preset.level(hz).coerceIn(min.toInt(), max.toInt()).toShort())
            }
            eq.enabled = MusicLibrary.sound != 0
        } catch (_: RuntimeException) {
            if (byUser) Ui.toast(this, "Máy này không hỗ trợ chỉnh âm thanh")
        }
    }

    private fun speedLabel(x: Float) = if (x == 1f) "Bình thường" else "${x}x".replace(".0x", "x")

    /** Các mức chất lượng (theo chiều cao) mà luồng đang phát có, cao trước. */
    private fun videoTracks(): List<Pair<Int, TrackSelectionOverride>> =
        player.currentTracks.groups.filter { it.type == C.TRACK_TYPE_VIDEO }.flatMap { g ->
            (0 until g.length).filter { g.isTrackSupported(it) && g.getTrackFormat(it).height > 0 }
                .map { g.getTrackFormat(it).height to TrackSelectionOverride(g.mediaTrackGroup, it) }
        }.sortedByDescending { it.first }.distinctBy { it.first }

    private fun isAutoQuality() = player.trackSelectionParameters.overrides.keys.none { it.type == C.TRACK_TYPE_VIDEO }

    private fun qualityLabel(): String {
        val h = player.videoFormat?.height?.takeIf { it > 0 }?.let { "${it}p" }
        return if (isAutoQuality()) listOfNotNull("Tự động", h).joinToString(" · ") else h ?: "—"
    }

    private fun chooseQuality() {
        val tracks = videoTracks()
        if (tracks.size < 2) {
            Ui.toast(this, "Nguồn này chỉ có một mức chất lượng" + (tracks.firstOrNull()?.let { " (${it.first}p)" } ?: ""))
            return
        }
        val auto = isAutoQuality()
        val cur = player.videoFormat?.height
        val labels = listOf(mark(auto) + "Tự động (theo tốc độ mạng)") + tracks.map { mark(!auto && it.first == cur) + "${it.first}p" }
        dialog().setTitle("Chất lượng").setItems(labels.toTypedArray()) { _, w ->
            val b = player.trackSelectionParameters.buildUpon().clearOverridesOfType(C.TRACK_TYPE_VIDEO)
            if (w > 0) b.setOverrideForType(tracks[w - 1].second)
            player.trackSelectionParameters = b.build()
        }.show()
    }

    private fun chooseSpeed() {
        val speeds = listOf(0.75f, 1f, 1.25f, 1.5f, 2f)
        val cur = player.playbackParameters.speed
        dialog().setTitle("Tốc độ phát").setItems(speeds.map { mark(it == cur) + speedLabel(it) }.toTypedArray()) { _, w ->
            player.setPlaybackSpeed(speeds[w])
        }.show()
    }

    private fun chooseSubtitle() {
        val imdb = PlaySession.imdb ?: return
        val season = PlaySession.season
        val epName = PlaySession.servers.getOrNull(PlaySession.server)?.episodes?.getOrNull(PlaySession.index)?.name.orEmpty()
        val ep = if (season != null) epNumber(epName) ?: (PlaySession.index + 1) else null
        val gen = playGen
        Ui.toast(this, "Đang tìm phụ đề tiếng Việt…")
        Bg.run({ Subtitles.search(imdb, season, ep) }) { r ->
            if (isFinishing || gen != playGen) return@run
            val subs = r.getOrElse { Ui.toast(this, "Không tải được danh sách phụ đề: ${it.message}"); return@run }
            val on = subUri != null
            if (subs.isEmpty() && !on) {
                Ui.toast(this, "OpenSubtitles chưa có phụ đề tiếng Việt cho ${if (ep != null) "tập này" else "phim này"}", long = true)
                return@run
            }
            val labels = (if (on) listOf("Tắt phụ đề") else emptyList()) + subs.map { it.name }
            dialog().setTitle("Phụ đề tiếng Việt · OpenSubtitles").setItems(labels.toTypedArray()) { _, w ->
                if (on && w == 0) { applySub(null); return@setItems }
                val sub = subs[w - if (on) 1 else 0]
                Bg.run({ Subtitles.download(sub, cacheDir) }) { f ->
                    if (isFinishing || gen != playGen) return@run
                    f.onSuccess { applySub(Uri.fromFile(it)); Ui.toast(this, "Đã bật phụ đề (lệch giờ thì thử bản khác)") }
                        .onFailure { Ui.toast(this, "Không tải được phụ đề: ${it.message}") }
                }
            }.show()
        }
    }

    /** Nạp lại tập đang xem kèm (hoặc bỏ) phụ đề, giữ nguyên chỗ đang xem. */
    private fun applySub(uri: Uri?) {
        val ch = curCh ?: return
        val pos = player.currentPosition
        subUri = uri
        start(ch, curUrl, PlaySession.index, PlaySession.list.size, curAudio)
        player.seekTo(pos)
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
            i != PlaySession.server && PlaySession.servers[i].name !in failedServers && PlaySession.servers[i].episodes.let { eps ->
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
        private fun canGoNext() = PlaySession.index < PlaySession.list.size - 1 ||
            (PlaySession.music && MusicLibrary.repeat == 1 && PlaySession.list.size > 1)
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

    private fun switchChannel(delta: Int) = switchTo(PlaySession.index + delta)

    private fun switchTo(i: Int) {
        savePosition()
        retried = false
        failedServers.clear()
        handler.removeCallbacksAndMessages(null)
        play(i)
    }

    // ---------- IPTV: bảng danh sách kênh ----------

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun openChannels() {
        if (!isLive || PlaySession.list.size < 2) return
        view.hideController()
        chBtn.visibility = View.GONE
        osd.visibility = View.GONE
        findViewById<TextView>(R.id.ch_title).text =
            PlaySession.listName.ifBlank { "Danh sách kênh" } + "  ·  ${PlaySession.list.size} kênh"
        chAdapter.notifyDataSetChanged()
        if (!panelOpen) {
            panelOpen = true
            chPanel.animate().cancel()
            chPanel.visibility = View.VISIBLE
            chPanel.translationX = -resources.getDimension(R.dimen.ch_panel_w)
            chPanel.alpha = 0f
            chPanel.animate().translationX(0f).alpha(1f).setDuration(220).setInterpolator(Ui.focusEase).start()
        }
        val i = PlaySession.index
        (chList.layoutManager as LinearLayoutManager).scrollToPositionWithOffset(i, dp(110))
        focusRow(i, 0)
        bumpPanel()
    }

    /** Chọn sẵn kênh đang xem (đợi danh sách vẽ xong). */
    private fun focusRow(i: Int, tries: Int) {
        chList.post {
            if (!panelOpen) return@post
            val v = chList.findViewHolderForAdapterPosition(i)?.itemView
            if (v != null) { if (isTv) v.requestFocus() } else if (tries < 5) focusRow(i, tries + 1)
        }
    }

    /** Không bấm gì 15 giây thì tự đóng bảng. */
    private fun bumpPanel() {
        chPanel.removeCallbacks(hidePanel)
        chPanel.postDelayed(hidePanel, 15_000)
    }

    private fun closeChannels() {
        chPanel.removeCallbacks(hidePanel)
        if (!panelOpen) return
        panelOpen = false
        chPanel.animate().cancel()
        chPanel.animate().translationX(-resources.getDimension(R.dimen.ch_panel_w)).alpha(0f).setDuration(160)
            .withEndAction { if (!panelOpen) chPanel.visibility = View.GONE }.start()
        currentFocus?.clearFocus()
    }

    private inner class ChannelListAdapter : RecyclerView.Adapter<ChannelListAdapter.VH>() {
        inner class VH(v: View) : RecyclerView.ViewHolder(v) {
            val num: TextView = v.findViewById(R.id.num)
            val logo: android.widget.ImageView = v.findViewById(R.id.logo)
            val name: TextView = v.findViewById(R.id.name)
            val live: View = v.findViewById(R.id.live)
            val now: TextView = v.findViewById(R.id.now)
            val progress: android.widget.ProgressBar = v.findViewById(R.id.progress)
        }

        override fun onCreateViewHolder(p: android.view.ViewGroup, t: Int): VH {
            val v = android.view.LayoutInflater.from(p.context).inflate(R.layout.item_channel_mini, p, false)
            v.setOnFocusChangeListener { _, has -> if (has) bumpPanel() }
            return VH(v)
        }

        override fun getItemCount() = if (isLive) PlaySession.list.size else 0

        override fun onBindViewHolder(h: VH, pos: Int) {
            val ch = PlaySession.list[pos]
            val playing = pos == PlaySession.index
            h.num.text = (pos + 1).toString()
            h.name.text = ch.label
            h.itemView.isActivated = playing
            h.live.visibility = if (playing) View.VISIBLE else View.GONE
            ImageLoader.load(h.logo, ch.logo)
            val now = Epg.now(ch)
            h.name.maxLines = if (now == null) 2 else 1
            if (now == null) {
                h.now.text = ch.match?.whenText(System.currentTimeMillis())
                h.now.visibility = if (ch.match != null) View.VISIBLE else View.GONE
                h.progress.visibility = View.GONE
            } else {
                h.now.text = "${Epg.hhmm(now.start)}  ${now.title}"
                h.now.visibility = View.VISIBLE
                h.progress.progress = Epg.progress(now)
                h.progress.visibility = View.VISIBLE
            }
            h.itemView.setOnClickListener {
                val p = h.bindingAdapterPosition
                if (p == RecyclerView.NO_POSITION) return@setOnClickListener
                closeChannels()
                if (p != PlaySession.index) switchTo(p)
            }
        }
    }

    private fun showOsd(text: String) {
        // Màn nhạc đã có sẵn tên bài, bài kế
        if (now != null) return
        osd.text = text
        osd.visibility = View.VISIBLE
        handler.removeCallbacks(hideOsd)
        handler.postDelayed(hideOsd, 4000)
    }

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        // Bảng danh sách kênh đang mở: ▲ ▼ OK do danh sách xử lý; ▶ / Quay lại để đóng
        if (panelOpen) {
            if (e.action == KeyEvent.ACTION_DOWN) {
                bumpPanel()
                when (e.keyCode) {
                    KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_DPAD_RIGHT -> { closeChannels(); return true }
                    KeyEvent.KEYCODE_DPAD_LEFT -> return true
                }
                // Chưa ô nào được chọn (danh sách chưa kịp vẽ): bấm phím nào cũng chọn kênh đang xem trước
                if (currentFocus == null || chPanel.findFocus() == null) { focusRow(PlaySession.index, 0); return true }
            }
            return super.dispatchKeyEvent(e)
        }
        if (e.action == KeyEvent.ACTION_DOWN) {
            val controls = view.isControllerFullyVisible
            val ok = e.keyCode == KeyEvent.KEYCODE_DPAD_CENTER || e.keyCode == KeyEvent.KEYCODE_ENTER
            // Thẻ "Tập tiếp theo": OK = xem ngay, Quay lại = huỷ (ở lại tập này)
            if (!controls && nextCard.visibility == View.VISIBLE) {
                if (ok) { playNextNow(); return true }
                if (e.keyCode == KeyEvent.KEYCODE_BACK) { cancelNext(); return true }
            }
            // Nút "Bỏ qua giới thiệu" đang hiện: OK = bỏ qua
            if (!controls && ok && skipBtn.visibility == View.VISIBLE) { skipIntro(); return true }
            // Menu Chất lượng / Tốc độ / Phụ đề: phím Menu, hoặc giữ OK khi đang ẩn thanh điều khiển
            if (e.keyCode == KeyEvent.KEYCODE_MENU) { showMenu(); return true }
            if (ok && e.repeatCount == 0) { okLongHandled = false; okFromHidden = !controls }
            if (ok && e.repeatCount > 0) {
                if (!okLongHandled && okFromHidden) { okLongHandled = true; view.hideController(); showMenu() }
                return true
            }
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
                // IPTV: ◀ mở danh sách kênh
                KeyEvent.KEYCODE_DPAD_LEFT -> if (!controls && isLive && PlaySession.list.size > 1) { openChannels(); return true }
                KeyEvent.KEYCODE_INFO -> { showOsd(osdText(PlaySession.index, PlaySession.list.size, PlaySession.list[PlaySession.index])); return true }
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> if (error.visibility == View.VISIBLE) {
                    altServer()?.let { tryServer(it); return true }
                    if (isLive && PlaySession.list.size > 1) { openChannels(); return true }
                } else if (!controls && isLive && PlaySession.list.size > 1) {
                    // IPTV: OK mở danh sách kênh (kênh trực tiếp không cần tua)
                    openChannels(); return true
                } else if (!controls) {
                    view.showController()
                    showOsd(osdText(PlaySession.index, PlaySession.list.size, PlaySession.list[PlaySession.index]))
                    return true
                }
            }
        }
        return super.dispatchKeyEvent(e)
    }

    override fun onStart() {
        super.onStart()
        ticker.removeCallbacks(tick)
        ticker.post(tick)
        if (::player.isInitialized && player.playbackState == Player.STATE_IDLE) play(PlaySession.index)
    }

    override fun onStop() {
        super.onStop()
        ticker.removeCallbacks(tick)
        savePosition()
        val song = curSong
        if (PlaySession.music && song != null && song.seconds > 0) songPaused = song.url to player.currentPosition
        player.stop()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        ticker.removeCallbacksAndMessages(null)
        equalizer?.release()
        player.release()
        super.onDestroy()
    }
}
