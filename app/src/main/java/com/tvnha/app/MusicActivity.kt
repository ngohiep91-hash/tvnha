package com.tvnha.app

import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView

/**
 * YouTube Music cho tivi: music.youtube.com không có bản cho TV (bản máy tính phải dùng chuột),
 * nên dựng màn riêng điều khiển bằng remote — cột danh mục bên trái, lưới bìa vuông bên phải,
 * nền ngả theo màu bìa bài đang chọn (nối liền với màn [NowPlaying]).
 * Dữ liệu qua NewPipeExtractor ([Yt.searchMusic]); bấm bài thì phát bằng trình phát của app (chỉ tiếng,
 * kèm ảnh bìa), các bài sau trong danh sách thành hàng chờ.
 */
class MusicActivity : TvActivity() {
    /** Chủ đề: (tên trên nút, từ khoá tìm). YouTube Charts không hỗ trợ Việt Nam nên dùng tìm kiếm. */
    private val topics = listOf(
        "Nhạc trẻ" to "nhạc trẻ mới nhất", "V-Pop hot" to "vpop hit", "Bolero" to "bolero trữ tình",
        "Rap Việt" to "rap việt", "Nhạc Hoa" to "nhạc hoa lời việt", "US-UK" to "us uk top hits",
        "K-Pop" to "kpop hits", "Lofi" to "lofi chill việt", "Remix" to "nhạc remix", "Thiếu nhi" to "nhạc thiếu nhi",
    )

    private lateinit var nav: LinearLayout
    private lateinit var heading: TextView
    /** Dòng nhỏ dưới tiêu đề: số bài / đang tải / lỗi. */
    private lateinit var info: TextView
    private lateinit var backdrop: ImageView
    private val topicChips = ArrayList<View>()
    private var selected: View? = null
    private lateinit var grid: RecyclerView
    private lateinit var loader: Loader
    private var songs: List<Yt.Song> = emptyList()
    /** Đánh số lượt tải: bấm chủ đề khác khi lượt trước chưa xong thì bỏ kết quả cũ. */
    private var gen = 0

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = FrameLayout(this).apply { setBackgroundColor(getColor(R.color.pv_bg)) }
        backdrop = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP; alpha = 0f
            setColorFilter(0xFF808080.toInt(), android.graphics.PorterDuff.Mode.MULTIPLY) // bìa trắng không làm nền sáng lấn chữ
        }
        root.addView(backdrop, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        nav = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(27), 0, dp(27)) }
        heading = TextView(this).apply {
            setTextColor(Color.WHITE); textSize = 30f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
        }
        info = TextView(this).apply { setTextColor(getColor(R.color.mu_fg2)); textSize = 15f }
        grid = RecyclerView(this).apply {
            layoutManager = GridLayoutManager(this@MusicActivity, SPAN)
            adapter = SongAdapter()
            clipToPadding = false
            // Đệm hai bên để thẻ phóng to lúc chọn không bị cắt viền
            setPadding(dp(8), dp(14), dp(8), dp(27))
            itemAnimator = null
            isFocusable = false
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(27), 0, 0)
            val lp = { LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(16) } }
            addView(heading, lp())
            addView(info, lp())
            addView(grid, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        }
        root.addView(LinearLayout(this).apply {
            setPadding(dp(32), 0, dp(32), 0)
            addView(ScrollView(this@MusicActivity).apply { isVerticalScrollBarEnabled = false; isFocusable = false; addView(nav) },
                LinearLayout.LayoutParams(dp(200), ViewGroup.LayoutParams.MATCH_PARENT))
            addView(content, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply { marginStart = dp(16) })
        })
        loader = Loader(Loader.spinner(root), timeoutMs = 20_000)
        setContentView(root)

        buildNav()
        open(0)
        topicChips[0].let { it.post { it.requestFocus() } } // chờ dựng xong, không thì dấu chọn rơi về nút đầu tiên
    }

    private fun chip(label: String, icon: Int = 0, onClick: () -> Unit) = TextView(this).apply {
        text = label
        if (icon != 0) {
            val d = getDrawable(icon)!!.mutate()
            d.setBounds(0, 0, dp(20), dp(20))
            @Suppress("DEPRECATION")
            d.setTintList(resources.getColorStateList(R.color.mu_tab_fg))
            setCompoundDrawablesRelative(d, null, null, null)
            compoundDrawablePadding = dp(10)
        }
        textSize = 16f
        setTypeface(typeface, android.graphics.Typeface.BOLD)
        @Suppress("DEPRECATION")
        setTextColor(resources.getColorStateList(R.color.mu_tab_fg))
        setBackgroundResource(R.drawable.pv_tab_bg)
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(16), 0, dp(16), 0)
        isFocusable = true; isClickable = true
        setOnClickListener { onClick() }
    }

    private fun chipLp() = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(40)).apply { bottomMargin = dp(2) }

    private fun startVoiceSearch() = MovieSearchDialog.listen(this, "Nói tên bài hát hoặc ca sĩ")

    /** Nút tìm kiếm / micro trên remote (nếu máy chuyển cho app): tìm bằng giọng nói, như màn YouTube. */
    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        // ◀ ở cột đầu của lưới: về đúng mục đang mở, không nhảy sang mục ngang hàng
        if (e.keyCode == KeyEvent.KEYCODE_DPAD_LEFT && e.action == KeyEvent.ACTION_DOWN) {
            val pos = grid.focusedChild?.let { grid.getChildAdapterPosition(it) } ?: RecyclerView.NO_POSITION
            if (pos >= 0 && pos % SPAN == 0 && selected?.requestFocus() == true) return true
        }
        if (e.keyCode != KeyEvent.KEYCODE_SEARCH && e.keyCode != KeyEvent.KEYCODE_VOICE_ASSIST) return super.dispatchKeyEvent(e)
        if (e.action == KeyEvent.ACTION_UP) startVoiceSearch()
        return true
    }

    private fun buildNav() {
        if (MovieSearchDialog.voiceAvailable(this)) nav.addView(chip("Nói tên bài", R.drawable.ic_mic) { startVoiceSearch() }, chipLp())
        nav.addView(chip("Tìm nhạc", R.drawable.ic_search) { askSearch() }, chipLp())
        fun group(label: String) = nav.addView(TextView(this).apply {
            text = label; textSize = 13f; setTextColor(getColor(R.color.mu_fg2)); setPadding(dp(16), dp(16), 0, dp(6))
        })
        fun section(label: String, show: () -> Unit): View {
            lateinit var c: View
            c = chip(label) { select(c); show() }
            nav.addView(c, chipLp())
            return c
        }
        group("Của bạn")
        section("Dành cho bạn") {
            val seeds = (MusicLibrary.favorites + MusicLibrary.recent).filter { Yt.isMusic(it.url) }.distinctBy { it.url }.shuffled().take(3)
            if (seeds.isEmpty()) showSaved("Dành cho bạn") { emptyList() }
            else load("Dành cho bạn") { Yt.forYou(seeds) }
        }
        section("Yêu thích") { showSaved("Yêu thích") { MusicLibrary.favorites } }
        section("Nghe gần đây") { showSaved("Nghe gần đây") { MusicLibrary.recent } }
        section("Đã tải") { showSaved("Đã tải") { MusicLibrary.downloads } }
        section("Radio") { load("Radio Việt Nam", "đài") { Radio.vietnam() } }
        group("Khám phá")
        topics.forEachIndexed { i, (label, _) -> topicChips += section(label) { open(i) } }
    }

    private fun select(v: View?) { selected?.isSelected = false; v?.isSelected = true; selected = v }

    /** Danh sách lưu trên máy đang xem (null = đang xem kết quả từ mạng), để làm mới khi quay lại từ trình phát. */
    private var saved: (() -> Unit)? = null

    private fun showSaved(title: String, read: () -> List<Yt.Song>) {
        gen++ // bỏ lượt tải mạng đang chờ
        loader.set(false)
        saved = {
            val list = read()
            heading.text = title
            info.text = if (list.isEmpty()) "Chưa có bài nào. Nghe vài bài, hoặc giữ OK ở một bài để thêm hay tải về." else "${list.size} mục"
            grid.alpha = 1f
            if (list != songs) show(list)
        }
        saved?.invoke()
        grid.scrollToPosition(0)
    }

    override fun onResume() {
        super.onResume()
        saved?.invoke()
    }

    private fun open(i: Int) {
        select(topicChips[i])
        load(topics[i].first) { Yt.searchMusic(topics[i].second) }
    }

    private fun show(list: List<Yt.Song>) {
        // Lưới trống không được giữ dấu chọn, không thì remote như bị treo
        if (list.isEmpty()) {
            if (grid.hasFocus()) (selected ?: nav.getChildAt(0)).requestFocus()
            backdrop.removeCallbacks(tint)
            backdrop.animate().alpha(0f).setDuration(150).start()
        }
        songs = list
        grid.isFocusable = list.isNotEmpty()
        grid.adapter?.notifyDataSetChanged()
    }

    private fun load(title: String, unit: String = "bài", work: () -> List<Yt.Song>) {
        val g = ++gen
        saved = null
        heading.text = title
        info.text = "Đang tải…"
        grid.alpha = 0.35f // danh sách cũ mờ đi trong lúc chờ
        loader.set(true)
        Bg.run(work) { r ->
            if (isFinishing || g != gen) return@run
            loader.set(false)
            grid.alpha = 1f
            r.onSuccess { list ->
                show(list)
                grid.scrollToPosition(0)
                info.text = if (list.isEmpty()) "Không tìm thấy $unit nào" else "${list.size} $unit"
            }.onFailure { info.text = "Không tải được: ${it.message}" }
        }
    }

    private fun search(text: String) {
        val q = text.trim().takeIf { it.isNotEmpty() } ?: return
        select(null)
        load("Kết quả: $q") { Yt.searchMusic(q) }
    }

    private fun askSearch() {
        val input = EditText(this).apply {
            hint = "Tên bài hát hoặc ca sĩ"
            setSingleLine()
            imeOptions = EditorInfo.IME_ACTION_SEARCH
        }
        val dlg = AlertDialog.Builder(this, R.style.Theme_TVNha_Dialog)
            .setTitle("Tìm nhạc")
            .setView(FrameLayout(this).apply { setPadding(dp(20), dp(8), dp(20), 0); addView(input) })
            .setPositiveButton("Tìm") { _, _ -> search(input.text.toString()) }
            .setNegativeButton("Huỷ", null)
            .create()
        input.setOnEditorActionListener { _, _, _ -> search(input.text.toString()); dlg.dismiss(); true }
        dlg.show()
    }

    @Deprecated("Màn nghe giọng nói của máy trả kết quả về đây")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode == MovieSearchDialog.REQ_VOICE) {
            if (resultCode != RESULT_OK) return
            val text = MovieSearchDialog.voiceResult(resultCode, data)
            if (text.isNullOrBlank()) Ui.toast(this, "Không nghe rõ, hãy thử nói lại") else search(text)
            return
        }
        @Suppress("DEPRECATION") super.onActivityResult(requestCode, resultCode, data)
    }

    /** Phát bài [i]; các bài sau thành hàng chờ (hết bài tự sang bài kế). */
    private fun play(i: Int) {
        PlaySession.apply {
            movie = true; youtube = true; music = true
            movieId = null; movieTitle = songs[i].title; servers = emptyList(); imdb = null; season = null
            list = songs.map { s -> Channel(s.title, s.url, s.thumb, group = s.artist, null, null) }
            index = i
        }
        startActivity(Intent(this, PlayerActivity::class.java))
    }

    private fun duration(sec: Long) = if (sec <= 0) "" else "%d:%02d".format(sec / 60, sec % 60)

    private var tintSource: ImageView? = null
    private val tint = Runnable {
        val bmp = (tintSource?.drawable as? android.graphics.drawable.BitmapDrawable)?.bitmap ?: return@Runnable
        backdrop.animate().alpha(0f).setDuration(150).withEndAction {
            backdrop.setImageBitmap(NowPlaying.blur(bmp))
            backdrop.animate().alpha(0.4f).setDuration(350).start()
        }.start()
    }

    /** Nền ngả theo bìa đang chọn; chờ dừng lại một chút để lướt nhanh không bị nháy. */
    private fun tintFrom(cover: ImageView) {
        tintSource = cover
        backdrop.removeCallbacks(tint)
        backdrop.postDelayed(tint, 300)
    }

    private companion object { const val SPAN = 4 }

    private inner class SongAdapter : RecyclerView.Adapter<SongAdapter.VH>() {
        inner class VH(v: View) : RecyclerView.ViewHolder(v) {
            val frame: View = v.findViewById(R.id.frame)
            val poster: ImageView = v.findViewById(R.id.poster)
            val badge: TextView = v.findViewById(R.id.badge)
            val title: TextView = v.findViewById(R.id.title)
            val meta: TextView = v.findViewById(R.id.meta)
        }

        override fun onCreateViewHolder(p: ViewGroup, t: Int): VH {
            val vh = VH(LayoutInflater.from(p.context).inflate(R.layout.item_song_card, p, false))
            vh.frame.apply { outlineProvider = android.view.ViewOutlineProvider.BACKGROUND; clipToOutline = true }
            // Bìa vuông theo bề ngang cột
            vh.frame.layoutParams.height = (p.width - p.paddingLeft - p.paddingRight) / SPAN - dp(16)
            vh.itemView.setOnFocusChangeListener { v, has ->
                if (has) Ui.unclip(v)
                val s = if (has) 1.06f else 1f
                v.animate().scaleX(s).scaleY(s).setDuration(Ui.FOCUS_MS).setInterpolator(Ui.focusEase).start()
                vh.title.ellipsize = if (has) android.text.TextUtils.TruncateAt.MARQUEE else android.text.TextUtils.TruncateAt.END
                vh.title.isSelected = has
                if (has) tintFrom(vh.poster)
            }
            vh.itemView.setOnClickListener { vh.bindingAdapterPosition.takeIf { it >= 0 }?.let { play(it) } }
            // Giữ OK (hoặc chạm giữ): yêu thích / tải về
            vh.itemView.setOnLongClickListener {
                val s = songs.getOrNull(vh.bindingAdapterPosition) ?: return@setOnLongClickListener false
                val items = MusicLibrary.actions(s).toMutableList()
                if (Yt.isMusic(s.url)) {
                    items.add("Bài tương tự" to { select(null); load("Tương tự “${s.title}”") { Yt.similar(s.url) } })
                    if (s.artist.isNotBlank()) items.add("Bài của ${s.artist}" to { search(s.artist) })
                }
                AlertDialog.Builder(this@MusicActivity, R.style.Theme_TVNha_Dialog).setTitle(s.title)
                    .setItems(items.map { it.first }.toTypedArray()) { _, w -> items[w].second(); saved?.invoke() }.show()
                true
            }
            return vh
        }

        override fun getItemCount() = songs.size

        override fun onBindViewHolder(h: VH, pos: Int) {
            val s = songs[pos]
            h.title.text = s.title
            h.meta.text = s.artist
            h.badge.text = duration(s.seconds)
            h.badge.visibility = if (s.seconds > 0) View.VISIBLE else View.GONE
            ImageLoader.load(h.poster, s.thumb, 400)
        }
    }
}
