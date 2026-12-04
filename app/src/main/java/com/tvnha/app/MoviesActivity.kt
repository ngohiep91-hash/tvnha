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
import android.widget.Toast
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

    /** Một hàng đang hiển thị; tự tải thêm trang khi lướt gần cuối. */
    private class LiveRow(val title: String, val key: String?, val items: ArrayList<Movie>) {
        var page = 1
        var loading = false
        var done = key == null
    }

    private var rows: List<LiveRow> = emptyList()
    private var homeRows: List<LiveRow> = emptyList()
    /** Kho gộp mọi nguồn; nguồn phát chọn ở trang chi tiết. */
    private val source: MovieSource = MovieSources.current()
    /** Điện thoại dọc: bỏ banner lớn để hiện được nhiều poster hơn (và khỏi tải ảnh nền). */
    private var compact = false
    private val handler = Handler(Looper.getMainLooper())
    private val rowAdapter = RowAdapter()
    private val idle = IdleTimer(this)

    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean { idle.reset(); return super.dispatchKeyEvent(event) }
    override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean { idle.reset(); return super.dispatchTouchEvent(ev) }
    override fun onResume() {
        super.onResume()
        idle.start()
        // Đổi cài đặt "Ẩn phim 18+" -> tải lại danh sách
        if (loadedHideAdult != null && loadedHideAdult != Prefs.hideAdult) { load(); return }
        MovieSession.hiddenId?.let { id -> MovieSession.hiddenId = null; removeMovie(id) }
    }

    private var loadedHideAdult: Boolean? = null

    private fun removeMovie(id: String) {
        val onHome = rows === homeRows
        for (list in listOf(rows, homeRows).distinct()) for (r in list) r.items.removeAll { it.id == id }
        homeRows = homeRows.filter { it.items.isNotEmpty() }
        val left = if (onHome) homeRows else rows.filter { it.items.isNotEmpty() }
        // Kết quả tìm kiếm trống hết -> quay về danh sách chính
        if (left.isEmpty() && homeRows.isNotEmpty()) { showRows(homeRows); return }
        rows = left
        rowAdapter.notifyDataSetChanged()
    }
    override fun onPause() { super.onPause(); idle.stop() }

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
        findViewById<View>(R.id.btn_browse).setOnClickListener { askBrowse() }
        Ui.focusScale(findViewById(R.id.btn_browse))
        compact = !Device.isTv(this) && Device.isPortrait(this)
        if (compact) {
            for (id in intArrayOf(R.id.hero_title, R.id.hero_meta, R.id.hero_desc, R.id.backdrop, R.id.hero_fade))
                findViewById<View>(id).visibility = View.GONE
            findViewById<TextView>(R.id.source_label).apply { textSize = 26f; setTextColor(0xFFF2F2F2.toInt()) }
        }
        findViewById<View>(R.id.btn_retry).setOnClickListener { load() }
        load()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    private fun load() {
        loadedHideAdult = Prefs.hideAdult
        val src = source
        findViewById<TextView>(R.id.source_label).text = "Phim"
        homeRows = emptyList()
        empty.visibility = View.GONE
        heroTitle.text = "Đang tải…"
        rowsRv.adapter = SkeletonAdapter(R.layout.item_skeleton_channel, 3)
        Bg.run({ src.home() }) { r ->
            if (isFinishing || src !== source) return@run
            rowsRv.adapter = rowAdapter
            r.onSuccess { list ->
                homeRows = list.map { LiveRow(it.title, it.key, ArrayList(it.items)) }
                showRows(homeRows)
            }.onFailure { showEmpty("Không tải được danh sách phim.\nKiểm tra kết nối mạng rồi thử lại.\n(${it.message ?: it.javaClass.simpleName})") }
        }
    }

    private fun showRows(list: List<LiveRow>) {
        rows = list
        rowsRv.adapter = rowAdapter
        rowAdapter.notifyDataSetChanged()
        if (list.isEmpty() || list[0].items.isEmpty()) { showEmpty("Không có phim nào."); return }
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
        rowsRv.adapter = rowAdapter
        rowAdapter.notifyDataSetChanged()
        heroTitle.text = ""; heroMeta.text = ""; heroDesc.text = ""
        backdrop.setImageDrawable(null)
        empty.visibility = View.VISIBLE
        emptyText.text = msg
        findViewById<View>(R.id.btn_retry).requestFocus()
    }

    /** Banner đổi theo phim đang được chọn (trễ nhẹ để lướt nhanh không bị giật). */
    private fun showHero(m: Movie) {
        if (compact) return
        heroTitle.text = m.title
        heroMeta.text = listOfNotNull(m.year?.toString(), m.badge).joinToString("  ·  ")
        heroDesc.text = m.summary.orEmpty()
        handler.removeCallbacksAndMessages(null)
        handler.postDelayed({
            ImageLoader.load(backdrop, m.backdrop ?: m.poster, 640, m.backdropFallback)
        }, 250)
    }

    /** Tải trang kế tiếp của một hàng rồi chèn vào cuối. */
    private fun loadMore(row: LiveRow, adapter: PosterAdapter) {
        val key = row.key ?: return
        if (row.loading || row.done) return
        val src = source
        row.loading = true
        val next = row.page + 1
        Bg.run({ src.page(key, next) }) { r ->
            row.loading = false
            if (isFinishing || src !== source) return@run
            r.onSuccess { more ->
                val seen = row.items.mapTo(HashSet()) { it.id }
                val fresh = more.filter { it.id !in seen }
                if (more.isEmpty()) { row.done = true; return@onSuccess }
                row.page = next
                val start = row.items.size
                row.items.addAll(fresh)
                if (adapter.row === row) adapter.notifyItemRangeInserted(start, fresh.size)
            }
        }
    }

    /** Đang xem kết quả tìm kiếm / thể loại: Quay lại thì về danh sách chính. */
    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (rows !== homeRows && homeRows.isNotEmpty()) { showRows(homeRows); return }
        @Suppress("DEPRECATION") super.onBackPressed()
    }

    /** Duyệt theo Thể loại / Quốc gia (gộp mọi nguồn). */
    private fun askBrowse() {
        val kinds = BrowseKind.values()
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("Duyệt phim")
            .setItems(kinds.map { it.label }.toTypedArray()) { _, i -> pickBrowse(kinds[i]) }
            .setNegativeButton("Đóng", null)
            .show()
    }

    private fun pickBrowse(kind: BrowseKind) {
        val src = source
        Toast.makeText(this, "Đang tải ${kind.label.lowercase()}…", Toast.LENGTH_SHORT).show()
        Bg.run({ src.browse(kind) }) { r ->
            if (isFinishing) return@run
            r.onSuccess { list ->
                if (list.isEmpty()) return@onSuccess
                AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                    .setTitle(kind.label)
                    .setItems(list.map { it.second }.toTypedArray()) { _, i -> openBrowse(kind, list[i]) }
                    .setNegativeButton("Đóng", null)
                    .show()
            }.onFailure { Toast.makeText(this, "Không tải được ${kind.label.lowercase()}: ${it.message}", Toast.LENGTH_SHORT).show() }
        }
    }

    /** Hiện phim của một thể loại / quốc gia: một hàng, lướt tới cuối tự tải thêm. */
    private fun openBrowse(kind: BrowseKind, item: Pair<String, String>) {
        heroTitle.text = "Đang tải ${item.second}…"
        Bg.run({ source.page(item.first, 1) }) { r ->
            if (isFinishing) return@run
            r.onSuccess { found ->
                if (found.isEmpty()) {
                    Toast.makeText(this, "Chưa có phim ${item.second}", Toast.LENGTH_SHORT).show()
                    rows.firstOrNull()?.items?.firstOrNull()?.let { showHero(it) }
                } else showRows(listOf(LiveRow("${kind.label}: ${item.second}", item.first, ArrayList(found))))
            }.onFailure { Toast.makeText(this, "Lỗi: ${it.message}", Toast.LENGTH_SHORT).show() }
        }
    }

    private fun askSearch() {
        val input = EditText(this).apply {
            hint = "Tên phim…"
            setSingleLine()
            imeOptions = EditorInfo.IME_ACTION_SEARCH
        }
        val dlg = AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("Tìm phim")
            .setView(input)
            .setPositiveButton("Tìm") { _, _ -> doSearch(input.text.toString()) }
            .setNeutralButton("Về trang chính") { _, _ -> if (homeRows.isNotEmpty()) showRows(homeRows) else load() }
            .setNegativeButton("Đóng", null)
            .create()
        input.setOnEditorActionListener { _, _, _ -> dlg.dismiss(); doSearch(input.text.toString()); true }
        dlg.show()
    }

    private fun doSearch(q: String) {
        if (q.isBlank()) return
        val src = source
        heroTitle.text = "Đang tìm \"${q.trim()}\"…"
        Bg.run({ src.search(q) }) { r ->
            if (isFinishing || src !== source) return@run
            r.onSuccess { found ->
                if (found.isEmpty()) {
                    Toast.makeText(this, "Không tìm thấy \"$q\"", Toast.LENGTH_SHORT).show()
                    rows.firstOrNull()?.items?.firstOrNull()?.let { showHero(it) }
                } else showRows(listOf(LiveRow("Kết quả cho \"${q.trim()}\"", null, ArrayList(found))))
            }.onFailure { Toast.makeText(this, "Lỗi tìm kiếm: ${it.message}", Toast.LENGTH_SHORT).show() }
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
            h.list.adapter = PosterAdapter(row)
        }
    }

    private inner class PosterAdapter(val row: LiveRow) : RecyclerView.Adapter<PosterAdapter.VH>() {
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

        override fun getItemCount() = row.items.size

        override fun onBindViewHolder(h: VH, pos: Int) {
            val m = row.items[pos]
            h.title.text = m.title
            h.badge.text = m.badge.orEmpty()
            h.badge.visibility = if (m.badge.isNullOrBlank()) View.GONE else View.VISIBLE
            ImageLoader.load(h.poster, m.poster, 240, m.posterFallback)
            h.itemView.setOnFocusChangeListener { v, has ->
                val s = if (has) 1.08f else 1f
                v.animate().scaleX(s).scaleY(s).setDuration(140).start()
                h.title.setTextColor(if (has) 0xFFF2F2F2.toInt() else 0xFFC8C8CC.toInt())
                if (has) showHero(m)
            }
            h.itemView.setOnClickListener { openDetail(m) }
            if (pos >= row.items.size - 6) loadMore(row, this)
        }
    }
}

/** Truyền nguồn đang dùng sang trang chi tiết. */
object MovieSession {
    var source: MovieSource? = null
    /** Phim vừa bị chặn ở trang chi tiết (18+) -> trang danh sách bỏ khỏi hàng đang hiện. */
    var hiddenId: String? = null
}
