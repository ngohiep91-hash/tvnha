package com.tvnha.app

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView

/**
 * YouTube Music cho tivi: music.youtube.com không có bản cho TV (bản máy tính phải dùng chuột),
 * nên dựng màn riêng điều khiển bằng remote — hàng chủ đề / tìm kiếm ở trên, lưới bài hát bên dưới.
 * Dữ liệu qua NewPipeExtractor ([Yt.searchMusic]); bấm bài thì phát bằng trình phát của app (chỉ tiếng,
 * kèm ảnh bìa), các bài sau trong danh sách thành hàng chờ.
 */
class MusicActivity : Activity() {
    /** Chủ đề: (tên trên nút, từ khoá tìm). YouTube Charts không hỗ trợ Việt Nam nên dùng tìm kiếm. */
    private val topics = listOf(
        "Nhạc trẻ" to "nhạc trẻ mới nhất", "V-Pop hot" to "vpop hit", "Bolero" to "bolero trữ tình",
        "Rap Việt" to "rap việt", "Nhạc Hoa" to "nhạc hoa lời việt", "US-UK" to "us uk top hits",
        "K-Pop" to "kpop hits", "Lofi" to "lofi chill việt", "Remix" to "nhạc remix", "Thiếu nhi" to "nhạc thiếu nhi",
    )

    private lateinit var nav: LinearLayout
    private lateinit var heading: TextView
    private lateinit var grid: RecyclerView
    private lateinit var loader: Loader
    private var songs: List<Yt.Song> = emptyList()
    /** Đánh số lượt tải: bấm chủ đề khác khi lượt trước chưa xong thì bỏ kết quả cũ. */
    private var gen = 0

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = FrameLayout(this).apply { setBackgroundColor(getColor(R.color.pv_bg)) }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(42), dp(24), dp(42), 0)
        }
        col.addView(TextView(this).apply {
            text = "YouTube Music"
            setTextColor(Color.WHITE); textSize = 26f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        })
        nav = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        col.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            clipToPadding = false
            setPadding(0, dp(14), 0, dp(6))
            addView(nav)
        })
        heading = TextView(this).apply { setTextColor(getColor(R.color.pv_fg2)); textSize = 15f; setPadding(dp(4), dp(8), 0, dp(10)) }
        col.addView(heading)
        val span = ((resources.displayMetrics.widthPixels - dp(84)) / (resources.getDimensionPixelSize(R.dimen.pv_card_w) + dp(14))).coerceAtLeast(2)
        grid = RecyclerView(this).apply {
            layoutManager = GridLayoutManager(this@MusicActivity, span)
            adapter = SongAdapter()
            clipToPadding = false
            setPadding(0, dp(6), 0, dp(40))
            itemAnimator = null
        }
        col.addView(grid, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        root.addView(col)
        loader = Loader(Loader.spinner(root), timeoutMs = 20_000)
        setContentView(root)

        buildNav()
        open(0)
        topicChip(0)?.requestFocus()
    }

    private fun chip(label: String, onClick: () -> Unit) = TextView(this).apply {
        text = label
        textSize = 16f
        setTypeface(typeface, android.graphics.Typeface.BOLD)
        @Suppress("DEPRECATION")
        setTextColor(resources.getColorStateList(R.color.pv_tab_fg))
        setBackgroundResource(R.drawable.pv_tab_bg)
        gravity = Gravity.CENTER
        setPadding(dp(16), 0, dp(16), 0)
        isFocusable = true; isClickable = true
        setOnClickListener { onClick() }
    }

    private fun buildNav() {
        val lp = { LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(40)).apply { marginEnd = dp(4) } }
        if (MovieSearchDialog.voiceAvailable(this)) nav.addView(chip("🎤  Nói tên bài") {
            MovieSearchDialog.listen(this, "Nói tên bài hát hoặc ca sĩ")
        }, lp())
        nav.addView(chip("⌨  Tìm") { askSearch() }, lp())
        topics.forEachIndexed { i, (label, _) -> nav.addView(chip(label) { open(i) }, lp()) }
    }

    /** Nút chủ đề thứ [i] trong hàng (sau các nút tìm kiếm). */
    private fun topicChip(i: Int): View? = nav.getChildAt(nav.childCount - topics.size + i)

    private fun open(i: Int) {
        for (k in topics.indices) topicChip(k)?.isSelected = k == i
        load(topics[i].first, topics[i].second)
    }

    private fun load(title: String, query: String) {
        val g = ++gen
        heading.text = "$title  ·  đang tải…"
        loader.set(true)
        Bg.run({ Yt.searchMusic(query) }) { r ->
            if (isFinishing || g != gen) return@run
            loader.set(false)
            r.onSuccess { list ->
                songs = list
                grid.adapter?.notifyDataSetChanged()
                grid.scrollToPosition(0)
                heading.text = if (list.isEmpty()) "$title  ·  không tìm thấy bài nào" else "$title  ·  ${list.size} bài"
            }.onFailure { heading.text = "$title  ·  không tải được: ${it.message}" }
        }
    }

    private fun search(text: String) {
        val q = text.trim().takeIf { it.isNotEmpty() } ?: return
        for (k in topics.indices) topicChip(k)?.isSelected = false
        load("Kết quả: $q", q)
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
            movie = true; youtube = true
            movieId = null; movieTitle = songs[i].title; servers = emptyList(); imdb = null; season = null
            list = songs.map { s -> Channel(listOf(s.title, s.artist).filter { it.isNotBlank() }.joinToString(" · "), s.url, s.thumb, "", null, null) }
            index = i
        }
        startActivity(Intent(this, PlayerActivity::class.java))
    }

    private fun duration(sec: Long) = if (sec <= 0) "" else "%d:%02d".format(sec / 60, sec % 60)

    private inner class SongAdapter : RecyclerView.Adapter<SongAdapter.VH>() {
        inner class VH(v: View) : RecyclerView.ViewHolder(v) {
            val frame: View = v.findViewById(R.id.frame)
            val poster: ImageView = v.findViewById(R.id.poster)
            val badge: TextView = v.findViewById(R.id.badge)
            val title: TextView = v.findViewById(R.id.title)
            val meta: TextView = v.findViewById(R.id.meta)
        }

        override fun onCreateViewHolder(p: ViewGroup, t: Int): VH {
            val vh = VH(LayoutInflater.from(p.context).inflate(R.layout.item_movie_card, p, false))
            vh.frame.apply { outlineProvider = android.view.ViewOutlineProvider.BACKGROUND; clipToOutline = true }
            vh.meta.visibility = View.VISIBLE
            vh.itemView.setOnFocusChangeListener { v, has ->
                if (has) Ui.unclip(v)
                val s = if (has) 1.08f else 1f
                v.animate().scaleX(s).scaleY(s).setDuration(Ui.FOCUS_MS).setInterpolator(Ui.focusEase).start()
                vh.title.setTextColor(if (has) Color.WHITE else getColor(R.color.pv_fg2))
            }
            vh.itemView.setOnClickListener { vh.bindingAdapterPosition.takeIf { it >= 0 }?.let { play(it) } }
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
