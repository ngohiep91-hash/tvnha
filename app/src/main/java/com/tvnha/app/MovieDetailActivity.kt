package com.tvnha.app

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView

/**
 * Trang chi tiết phim kiểu Prime Video: ảnh lớn, thông tin, nút Xem tiếp / Xem từ đầu / Danh sách của tôi,
 * chọn nguồn, hàng tập (thẻ ngang) và hàng Phim tương tự.
 * Tập đã xem có dấu ✓; tập đang xem dở có thanh tiến độ xanh.
 */
class MovieDetailActivity : Activity() {
    private var detail: MovieDetail? = null
    private var server = 0
    private var movieId = ""
    /** Nút chính sẽ phát: nguồn + tập. */
    private var resumeServer = 0
    private var resumeIndex = 0
    private lateinit var episodesRv: RecyclerView
    private lateinit var serversBox: LinearLayout
    private lateinit var relatedRv: RecyclerView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_movie_detail)
        episodesRv = findViewById(R.id.episodes)
        serversBox = findViewById(R.id.servers)
        relatedRv = findViewById(R.id.related)
        for (list in listOf(episodesRv, relatedRv)) {
            list.layoutManager = LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false)
            list.itemAnimator = null
        }

        val src = CatalogSource
        val id = intent.getStringExtra("id")
        if (id == null) { finish(); return }
        movieId = id

        val play = findViewById<TextView>(R.id.btn_play)
        play.visibility = View.INVISIBLE
        findViewById<View>(R.id.btn_restart).visibility = View.GONE
        findViewById<View>(R.id.loading).visibility = View.VISIBLE
        Ui.focusScale(play)
        Ui.focusScale(findViewById(R.id.btn_restart))
        Ui.focusScale(findViewById(R.id.btn_fav))

        // Có sẵn thông tin từ thẻ phim vừa bấm -> hiện ngay tên, ảnh trong lúc tải tập
        MovieSession.preview?.takeIf { it.id == id }?.let { m ->
            showInfo(m, listOfNotNull(m.year?.toString(), m.badge), m.summary.orEmpty())
        }
        // Bước nhanh (nguồn cùng slug) hiện trước; bước đủ (nguồn tìm theo tên, BingeAPI) bổ sung sau
        val load = src.load(id)
        Bg.run({ src.await(load.quick) }) { r ->
            if (isFinishing) return@run
            findViewById<View>(R.id.loading).visibility = View.GONE
            r.onSuccess { d ->
                bind(d)
                Bg.run({ src.await(load.full) }) { f ->
                    if (isFinishing) return@run
                    f.onSuccess { full -> if (full.servers.map { it.name } != detail?.servers?.map { it.name }) bindServers(full, first = false) }
                        .onFailure { if (it is HiddenAdultException) fail(it) }
                }
            }.onFailure { fail(it) }
        }
    }

    private fun fail(e: Throwable) {
        if (e is HiddenAdultException) MovieSession.hiddenId = movieId
        val msg = if (e is HiddenAdultException) e.message else "Không tải được phim: ${e.message}"
        Ui.toast(this, msg, long = true)
        finish()
    }

    private fun showInfo(m: Movie, meta: List<String>, desc: String) {
        findViewById<TextView>(R.id.title).text = m.title
        findViewById<TextView>(R.id.meta).text = meta.joinToString("  ·  ")
        findViewById<TextView>(R.id.desc).text = desc
        // Ảnh đã đặt từ bản xem trước thì không tải lại (tránh nháy)
        fun img(id: Int, url: String?, w: Int, fb: String?) {
            val iv = findViewById<ImageView>(id)
            if (iv.tag != url) ImageLoader.load(iv, url, w, fb)
        }
        img(R.id.poster, m.poster, 360, m.posterFallback)
        img(R.id.backdrop, m.backdrop ?: m.poster, 960, m.backdropFallback)
    }

    private fun bind(d: MovieDetail) {
        val m = d.movie
        showInfo(m, d.meta, d.description)
        loadRelated(d)

        // Lưu vào / bỏ khỏi Danh sách của tôi
        val fav = findViewById<TextView>(R.id.btn_fav)
        fav.visibility = View.VISIBLE
        updateFav()
        fav.setOnClickListener {
            val added = MovieLibrary.toggleFavorite(m.copy(id = movieId, badge = null))
            updateFav()
            Ui.toast(this, if (added) "Đã lưu vào Danh sách của tôi" else "Đã bỏ khỏi Danh sách của tôi")
        }

        bindServers(d, first = true)
    }

    /** Nút phát + hàng nguồn; [first] = false: bước đủ vừa thêm nguồn, giữ nguyên nguồn đang chọn và focus. */
    private fun bindServers(d: MovieDetail, first: Boolean) {
        val keep = detail?.servers?.getOrNull(server)?.name
        val chipFocused = serversBox.hasFocus()
        detail = d
        val fav = findViewById<TextView>(R.id.btn_fav)
        val play = findViewById<TextView>(R.id.btn_play)
        if (d.servers.isEmpty()) {
            fav.requestFocus()
            play.visibility = View.GONE
            findViewById<TextView>(R.id.ep_label).apply { text = "Phim này chưa có tập nào để xem"; visibility = View.VISIBLE }
            return
        }
        val wasHidden = play.visibility != View.VISIBLE
        play.visibility = View.VISIBLE
        play.setOnClickListener { playAt(resumeServer, resumeIndex) }
        // Xem từ đầu: tập đầu của nguồn đang chọn, bỏ vị trí đã lưu
        findViewById<View>(R.id.btn_restart).setOnClickListener {
            d.servers.getOrNull(server)?.episodes?.firstOrNull()?.let { WatchHistory.clearPosition(it.url) }
            playAt(server, 0)
        }
        if (first || wasHidden) play.requestFocus()

        // Nhiều nguồn (Vietsub / Thuyết minh / Lồng tiếng) -> hàng nút chọn nguồn
        serversBox.removeAllViews()
        serversBox.visibility = if (d.servers.size > 1) View.VISIBLE else View.GONE
        if (d.servers.size > 1) d.servers.forEachIndexed { i, s ->
            val chip = LayoutInflater.from(this).inflate(R.layout.item_episode, serversBox, false) as TextView
            chip.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { setMargins(0, 0, dp(8), 0) }
            chip.text = s.name
            chip.setOnClickListener { selectServer(i) }
            serversBox.addView(chip)
        }
        updateResume()
        val keepIdx = d.servers.indexOfFirst { it.name == keep }
        if (first || keepIdx < 0) selectServer(resumeServer)
        else {
            // Chỉ đổi chỉ số + dấu chọn, không dựng lại hàng tập (đang focus ở đó sẽ mất)
            server = keepIdx
            for (k in 0 until serversBox.childCount) serversBox.getChildAt(k).isSelected = k == keepIdx
            if (chipFocused) serversBox.getChildAt(keepIdx)?.requestFocus()
        }
        if (!first) return
        // Bấm "Xem ngay" trên banner trang Phim: phát luôn (chỉ một lần, quay lại thì ở trang chi tiết)
        if (intent.getBooleanExtra("play", false)) {
            intent.removeExtra("play")
            playAt(resumeServer, resumeIndex)
        }
    }

    override fun onResume() {
        super.onResume()
        // Xem xong quay lại: cập nhật "Xem tiếp" và dấu ✓
        if (detail != null) {
            updateResume()
            // Chọn lại đúng nguồn của tập đang xem (có thể vừa đổi nguồn trong trình phát)
            selectServer(resumeServer)
        }
    }

    /** Tính nút chính: Xem ngay / Xem tiếp Tập X · còn N phút / Xem Tập kế. */
    private fun updateResume() {
        val d = detail ?: return
        val play = findViewById<TextView>(R.id.btn_play)
        val restart = findViewById<View>(R.id.btn_restart)
        val last = WatchHistory.last(movieId)
        if (last == null) {
            resumeServer = 0; resumeIndex = 0
            play.text = "▶  Xem ngay"
            restart.visibility = View.GONE
            return
        }
        resumeServer = d.servers.indexOfFirst { it.name == last.server }.takeIf { it >= 0 } ?: 0
        val eps = d.servers[resumeServer].episodes
        var i = last.index.coerceIn(0, eps.size - 1)
        val single = eps.size == 1
        fun label(k: Int) = if (single) "" else " ${eps[k].name}"
        val url = eps[i].url
        val pos = WatchHistory.position(url)
        val dur = WatchHistory.duration(url)
        play.text = when {
            pos > 0 -> {
                val left = if (dur > pos) " · còn ${((dur - pos) / 60_000).coerceAtLeast(1)} phút" else ""
                "▶  Xem tiếp${label(i)}$left"
            }
            WatchHistory.isWatched(url) && i + 1 < eps.size -> { i += 1; "▶  Xem${label(i)}" }
            WatchHistory.isWatched(url) -> { i = 0; "▶  Xem lại" }
            else -> "▶  Xem tiếp${label(i)}"
        }
        resumeIndex = i
        // Đã có "Xem lại" (từ đầu) thì không cần nút Xem từ đầu
        restart.visibility = if (play.text.startsWith("▶  Xem lại") || (i == 0 && pos == 0L)) View.GONE else View.VISIBLE
    }

    private fun selectServer(i: Int) {
        val d = detail ?: return
        server = i
        for (k in 0 until serversBox.childCount) serversBox.getChildAt(k).isSelected = k == i
        val eps = d.servers[i].episodes
        val multi = eps.size > 1
        val label = findViewById<TextView>(R.id.ep_label)
        label.text = "Tập phim · ${eps.size} tập"
        label.visibility = if (multi) View.VISIBLE else View.GONE
        episodesRv.visibility = if (multi) View.VISIBLE else View.GONE
        if (multi) {
            episodesRv.adapter = EpisodeAdapter(eps)
            // Cuộn tới tập đang xem dở
            if (i == resumeServer && resumeIndex > 0) episodesRv.scrollToPosition(resumeIndex)
        }
    }

    /** Hàng "Phim tương tự": phim cùng thể loại đầu tiên, bỏ chính phim này. */
    private fun loadRelated(d: MovieDetail) {
        val (key, name) = d.related ?: return
        val src = CatalogSource
        val self = d.movie.tmdbKey
        Bg.run({ src.page(key, 1) }) { r ->
            if (isFinishing) return@run
            val list = r.getOrNull().orEmpty()
                .filter { it.id != movieId && (self == null || it.tmdbKey != self) }
                .take(24)
            if (list.isEmpty()) return@run
            findViewById<TextView>(R.id.related_label).text = "Phim tương tự · $name"
            findViewById<View>(R.id.related_head).visibility = View.VISIBLE
            findViewById<View>(R.id.related_more).apply {
                Ui.focusScale(this, 1.05f)
                setOnClickListener {
                    startActivity(Intent(this@MovieDetailActivity, MoviesActivity::class.java)
                        .putExtra(MoviesActivity.EXTRA_KEY, key).putExtra(MoviesActivity.EXTRA_TITLE, name))
                }
            }
            relatedRv.visibility = View.VISIBLE
            relatedRv.adapter = RelatedAdapter(list)
        }
    }

    private fun updateFav() {
        val saved = MovieLibrary.isFavorite(movieId)
        val short = Device.isPortrait(this)
        findViewById<TextView>(R.id.btn_fav).text = when {
            saved && short -> "✓  Đã lưu"
            saved -> "✓  Trong danh sách"
            short -> "＋  Lưu"
            else -> "＋  Danh sách của tôi"
        }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun playAt(srv: Int, i: Int) {
        val d = detail ?: return
        if (d.servers.getOrNull(srv) == null) return
        PlaySession.movieId = movieId
        PlaySession.movieTitle = d.movie.title
        PlaySession.servers = d.servers
        PlaySession.imdb = d.imdb
        PlaySession.season = d.season
        PlaySession.useServer(srv, i)
        WatchHistory.setLast(movieId, d.servers[srv].name, PlaySession.index)
        // Đưa phim lên đầu hàng "Xem tiếp" của trang Phim
        val eps = d.servers[srv].episodes
        MovieLibrary.touch(d.movie.copy(id = movieId, badge = null), if (eps.size > 1) eps[PlaySession.index].name else "")
        // BingeAPI là trình phát web -> WebView; còn lại phát bằng ExoPlayer
        val web = PlaySession.isWebServer(srv)
        startActivity(Intent(this, if (web) EmbedPlayerActivity::class.java else PlayerActivity::class.java))
    }

    /** Phóng to + chữ sáng khi chọn, giống thẻ phim ở trang Phim. */
    private fun cardFocus(v: View, frame: View, label: TextView?) {
        v.setOnFocusChangeListener { view, has ->
            if (has) Ui.unclip(view)
            val s = if (has) 1.08f else 1f
            view.pivotY = frame.height / 2f
            view.animate().scaleX(s).scaleY(s).setDuration(Ui.FOCUS_MS).setInterpolator(Ui.focusEase).start()
            label?.setTextColor(if (has) 0xFFFFFFFF.toInt() else 0xFF8197A4.toInt())
        }
    }

    private inner class EpisodeAdapter(val eps: List<Episode>) : RecyclerView.Adapter<EpisodeAdapter.VH>() {
        inner class VH(v: View) : RecyclerView.ViewHolder(v) {
            val frame: View = v.findViewById(R.id.frame)
            val image: ImageView = v.findViewById(R.id.image)
            val name: TextView = v.findViewById(R.id.name)
            val sub: TextView = v.findViewById(R.id.sub)
            val check: View = v.findViewById(R.id.check)
            val progress: View = v.findViewById(R.id.progress)
            val fill: View = v.findViewById(R.id.progress_fill)
        }

        override fun onCreateViewHolder(p: ViewGroup, t: Int): VH {
            val vh = VH(LayoutInflater.from(p.context).inflate(R.layout.item_episode_card, p, false))
            vh.frame.apply { outlineProvider = ViewOutlineProvider.BACKGROUND; clipToOutline = true }
            cardFocus(vh.itemView, vh.frame, vh.sub)
            return vh
        }

        override fun getItemCount() = eps.size

        override fun onBindViewHolder(h: VH, pos: Int) {
            val ep = eps[pos]
            val m = detail?.movie
            ImageLoader.load(h.image, m?.backdrop ?: m?.poster, 400, m?.backdropFallback)
            h.name.text = ep.name
            val watched = WatchHistory.isWatched(ep.url)
            val at = WatchHistory.position(ep.url)
            val dur = WatchHistory.duration(ep.url)
            // Tập nút "Xem tiếp" sẽ mở
            val next = server == resumeServer && pos == resumeIndex && WatchHistory.last(movieId) != null
            h.check.visibility = if (watched) View.VISIBLE else View.GONE
            h.image.alpha = if (watched) 0.3f else 0.45f
            val frac = if (at > 0 && dur > 0) (at.toFloat() / dur).coerceIn(0f, 1f) else 0f
            h.progress.visibility = if (frac > 0.01f && !watched) View.VISIBLE else View.GONE
            if (frac > 0f) h.fill.layoutParams = h.fill.layoutParams.apply {
                width = (h.frame.layoutParams.width * frac).toInt().coerceAtLeast(1)
            }
            h.sub.text = when {
                at > 0 && dur > at && !watched -> "Còn ${((dur - at) / 60_000).coerceAtLeast(1)} phút"
                next -> "Xem tiếp"
                watched -> "Đã xem"
                else -> ""
            }
            h.sub.setTextColor(if (h.itemView.isFocused) 0xFFFFFFFF.toInt() else 0xFF8197A4.toInt())
            h.itemView.setOnClickListener { playAt(server, h.bindingAdapterPosition) }
        }
    }

    /** Hàng Phim tương tự: bấm vào mở trang chi tiết của phim đó. */
    private inner class RelatedAdapter(val items: List<Movie>) : RecyclerView.Adapter<RelatedAdapter.VH>() {
        inner class VH(v: View) : RecyclerView.ViewHolder(v) {
            val frame: View = v.findViewById(R.id.frame)
            val poster: ImageView = v.findViewById(R.id.poster)
            val badge: TextView = v.findViewById(R.id.badge)
            val title: TextView = v.findViewById(R.id.title)
            val meta: TextView = v.findViewById(R.id.meta)
        }

        override fun onCreateViewHolder(p: ViewGroup, t: Int): VH {
            val vh = VH(LayoutInflater.from(p.context).inflate(R.layout.item_movie_card, p, false))
            vh.frame.apply { outlineProvider = ViewOutlineProvider.BACKGROUND; clipToOutline = true }
            cardFocus(vh.itemView, vh.frame, vh.title)
            // Tải sẵn khi dừng ở thẻ (giữ hiệu ứng focus của cardFocus)
            val focus = vh.itemView.onFocusChangeListener
            vh.itemView.setOnFocusChangeListener { v, has ->
                focus?.onFocusChange(v, has)
                if (has) items.getOrNull(vh.bindingAdapterPosition)?.let { MovieSession.prefetch(it) }
            }
            vh.meta.visibility = View.GONE
            return vh
        }

        override fun getItemCount() = items.size

        override fun onBindViewHolder(h: VH, pos: Int) {
            val m = items[pos]
            h.title.text = m.title
            h.title.setTextColor(if (h.itemView.isFocused) 0xFFFFFFFF.toInt() else 0xFF8197A4.toInt())
            h.badge.text = m.badge.orEmpty()
            h.badge.visibility = if (m.badge.isNullOrBlank()) View.GONE else View.VISIBLE
            ImageLoader.load(h.poster, m.backdrop ?: m.poster, 400, m.backdropFallback ?: m.posterFallback)
            h.itemView.setOnClickListener {
                MovieSession.preview = m
                startActivity(Intent(this@MovieDetailActivity, MovieDetailActivity::class.java).putExtra("id", m.id))
            }
        }
    }
}
