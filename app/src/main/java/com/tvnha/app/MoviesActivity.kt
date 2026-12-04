package com.tvnha.app

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView

/** Trang chính mục Phim: banner theo phim đang chọn + các hàng poster. */
class MoviesActivity : Activity() {
    private lateinit var rowsRv: RecyclerView
    private lateinit var backdrop: ImageView
    private lateinit var heroTitle: TextView
    private lateinit var heroMeta: TextView
    private lateinit var heroDesc: TextView
    private lateinit var empty: View
    private lateinit var emptyText: TextView

    private var rows: List<MovieRow> = emptyList()
    private var homeRows: List<MovieRow> = emptyList()
    private var source: MovieSource? = null
    private var loadedUrl: String? = null
    private val handler = Handler(Looper.getMainLooper())
    private val rowAdapter = RowAdapter()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_movies)
        rowsRv = findViewById(R.id.rows)
        backdrop = findViewById(R.id.backdrop)
        heroTitle = findViewById(R.id.hero_title)
        heroMeta = findViewById(R.id.hero_meta)
        heroDesc = findViewById(R.id.hero_desc)
        empty = findViewById(R.id.empty)
        emptyText = findViewById(R.id.empty_text)

        rowsRv.layoutManager = LinearLayoutManager(this)
        rowsRv.adapter = rowAdapter
        findViewById<View>(R.id.btn_search).setOnClickListener { askSearch() }
        Ui.focusScale(findViewById(R.id.btn_search))
        findViewById<View>(R.id.btn_settings).setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }
    }

    override fun onResume() {
        super.onResume()
        if (loadedUrl != Prefs.movieCatalogUrl) load()
    }

    private fun load() {
        loadedUrl = Prefs.movieCatalogUrl
        val src = MovieSources.current()
        source = src
        if (src == null) {
            showEmpty("Chưa có nguồn phim.\nVào Cài đặt để nhập Base URL nguồn phim.")
            return
        }
        empty.visibility = View.GONE
        heroTitle.text = "Đang tải…"
        rowsRv.adapter = SkeletonAdapter(R.layout.item_skeleton_channel, 3)
        Bg.run({ src.home() }) { r ->
            if (isFinishing) return@run
            rowsRv.adapter = rowAdapter
            r.onSuccess { list ->
                homeRows = list
                showRows(list)
            }.onFailure { showEmpty("Không tải được dữ liệu phim.\n${it.message ?: it.javaClass.simpleName}") }
        }
    }

    private fun showRows(list: List<MovieRow>) {
        rows = list
        rowAdapter.notifyDataSetChanged()
        if (list.isEmpty()) { showEmpty("Danh mục trống."); return }
        empty.visibility = View.GONE
        showHero(list[0].items[0])
        rowsRv.alpha = 0f
        rowsRv.animate().alpha(1f).setDuration(220).start()
        rowsRv.post { rowsRv.scrollToPosition(0); focusFirstPoster() }
    }

    private fun focusFirstPoster() {
        val row = rowsRv.findViewHolderForAdapterPosition(0) as? RowAdapter.VH ?: return
        row.list.post { row.list.getChildAt(0)?.requestFocus() }
    }

    private fun showEmpty(msg: String) {
        rows = emptyList()
        rowAdapter.notifyDataSetChanged()
        heroTitle.text = ""; heroMeta.text = ""; heroDesc.text = ""
        backdrop.setImageDrawable(null)
        empty.visibility = View.VISIBLE
        emptyText.text = msg
        findViewById<View>(R.id.btn_settings).requestFocus()
    }

    /** Banner đổi theo phim đang được chọn (trễ nhẹ để lướt nhanh không bị giật). */
    private fun showHero(m: Movie) {
        heroTitle.text = m.title
        heroMeta.text = listOfNotNull(m.year?.toString(), m.badge).joinToString("  ·  ")
        heroDesc.text = m.summary.orEmpty()
        handler.removeCallbacksAndMessages(null)
        handler.postDelayed({
            ImageLoader.load(backdrop, m.backdrop ?: m.poster, 640)
        }, 250)
    }

    private fun askSearch() {
        val src = source ?: return
        val input = EditText(this).apply {
            hint = "Tên phim…"
            setSingleLine()
            imeOptions = EditorInfo.IME_ACTION_SEARCH
        }
        val dlg = AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("Tìm phim")
            .setView(input)
            .setPositiveButton("Tìm") { _, _ -> doSearch(src, input.text.toString()) }
            .setNeutralButton("Về trang chính") { _, _ -> showRows(homeRows) }
            .setNegativeButton("Đóng", null)
            .create()
        input.setOnEditorActionListener { _, _, _ -> dlg.dismiss(); doSearch(src, input.text.toString()); true }
        dlg.show()
    }

    private fun doSearch(src: MovieSource, q: String) {
        if (q.isBlank()) return
        Bg.run({ src.search(q) }) { r ->
            r.onSuccess { found ->
                if (found.isEmpty()) android.widget.Toast.makeText(this, "Không tìm thấy \"$q\"", android.widget.Toast.LENGTH_SHORT).show()
                else showRows(listOf(MovieRow("Kết quả cho \"$q\"", found)))
            }.onFailure { android.widget.Toast.makeText(this, "Lỗi tìm kiếm: ${it.message}", android.widget.Toast.LENGTH_SHORT).show() }
        }
    }

    private fun openDetail(m: Movie) {
        MovieSession.source = source
        startActivity(Intent(this, MovieDetailActivity::class.java).putExtra("id", m.id))
    }

    private inner class RowAdapter : RecyclerView.Adapter<RowAdapter.VH>() {
        private val pool = RecyclerView.RecycledViewPool()

        inner class VH(v: View) : RecyclerView.ViewHolder(v) {
            val title: TextView = v.findViewById(R.id.row_title)
            val list: RecyclerView = v.findViewById(R.id.list)
        }

        override fun onCreateViewHolder(p: ViewGroup, t: Int): VH {
            val vh = VH(LayoutInflater.from(p.context).inflate(R.layout.item_movie_row, p, false))
            vh.list.layoutManager = LinearLayoutManager(p.context, LinearLayoutManager.HORIZONTAL, false)
            vh.list.setRecycledViewPool(pool)
            return vh
        }

        override fun getItemCount() = rows.size

        override fun onBindViewHolder(h: VH, pos: Int) {
            val row = rows[pos]
            h.title.text = row.title
            h.list.adapter = PosterAdapter(row.items)
        }
    }

    private inner class PosterAdapter(val items: List<Movie>) : RecyclerView.Adapter<PosterAdapter.VH>() {
        inner class VH(v: View) : RecyclerView.ViewHolder(v) {
            val poster: ImageView = v.findViewById(R.id.poster)
            val badge: TextView = v.findViewById(R.id.badge)
            val title: TextView = v.findViewById(R.id.title)
        }

        override fun onCreateViewHolder(p: ViewGroup, t: Int): VH {
            val v = LayoutInflater.from(p.context).inflate(R.layout.item_poster, p, false)
            v.findViewById<View>(R.id.frame).apply { outlineProvider = ViewOutlineProvider.BACKGROUND; clipToOutline = true }
            return VH(v)
        }

        override fun getItemCount() = items.size

        override fun onBindViewHolder(h: VH, pos: Int) {
            val m = items[pos]
            h.title.text = m.title
            h.badge.text = m.badge.orEmpty()
            h.badge.visibility = if (m.badge.isNullOrBlank()) View.GONE else View.VISIBLE
            ImageLoader.load(h.poster, m.poster, 240)
            h.itemView.setOnFocusChangeListener { v, has ->
                val s = if (has) 1.08f else 1f
                v.animate().scaleX(s).scaleY(s).setDuration(140).start()
                h.title.setTextColor(if (has) 0xFFF2F2F2.toInt() else 0xFFC8C8CC.toInt())
                if (has) showHero(m)
            }
            h.itemView.setOnClickListener { openDetail(m) }
        }
    }
}

/** Truyền nguồn đang dùng sang trang chi tiết. */
object MovieSession {
    var source: MovieSource? = null
}
