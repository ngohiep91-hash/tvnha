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

    /** Một hàng đang hiển thị; tự tải thêm trang khi lướt gần cuối. */
    private class LiveRow(
        val title: String, val key: String?, val items: ArrayList<Movie>,
        /** Hàng riêng của người dùng (Xem tiếp / Danh sách của tôi), lấy trên máy, không tải thêm. */
        val local: Boolean = false,
        /** Tiến độ xem theo mã phim (hàng Xem tiếp). */
        val progress: Map<String, Float> = emptyMap(),
    ) {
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

    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
        idle.reset()
        // Nút Search / micro trên remote: mở hộp tìm và nghe giọng nói luôn
        if (event.keyCode == android.view.KeyEvent.KEYCODE_SEARCH) {
            if (event.action == android.view.KeyEvent.ACTION_UP) askSearch(voice = MovieSearchDialog.voiceAvailable(this))
            return true
        }
        return super.dispatchKeyEvent(event)
    }
    override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean { idle.reset(); return super.dispatchTouchEvent(ev) }
    override fun onResume() {
        super.onResume()
        idle.start()
        // Đổi cài đặt "Ẩn phim 18+" -> tải lại danh sách
        if (loadedHideAdult != null && loadedHideAdult != Prefs.hideAdult) { load(); return }
        MovieSession.hiddenId?.let { id -> MovieSession.hiddenId = null; removeMovie(id) }
        // Vừa xem phim / lưu phim ở trang chi tiết -> cập nhật hàng Xem tiếp, Danh sách của tôi
        if (homeRows.isNotEmpty() && MovieLibrary.signature() != librarySig) refreshLocal()
    }

    private var librarySig = ""

    /** Hai hàng riêng của người dùng, đứng đầu trang Phim. */
    private fun localRows(): List<LiveRow> {
        librarySig = MovieLibrary.signature()
        val out = ArrayList<LiveRow>()
        val recent = MovieLibrary.recent()
        if (recent.isNotEmpty()) out.add(LiveRow("Xem tiếp", null,
            recent.mapTo(ArrayList()) { r -> r.movie.copy(badge = r.episode.ifBlank { null }) },
            local = true, progress = recent.associate { it.movie.id to it.progress }))
        val favs = MovieLibrary.favorites()
        if (favs.isNotEmpty()) out.add(LiveRow("Danh sách của tôi", null, ArrayList(favs), local = true))
        return out
    }

    /** Dựng lại hai hàng riêng, giữ ô đang chọn (theo phim) nếu đang ở danh sách chính. */
    private fun refreshLocal() {
        val onHome = rows === homeRows
        val spot = if (onHome) focusedSpot() else null
        homeRows = localRows() + homeRows.filter { !it.local }
        if (!onHome) return
        rows = homeRows
        rowAdapter.notifyDataSetChanged()
        if (rows.isEmpty()) { showEmpty("Không có phim nào."); return }
        val (title, id, oldRow, oldItem) = spot ?: return
        var r = rows.indexOfFirst { it.title == title }
        val i = if (r >= 0) rows[r].items.indexOfFirst { it.id == id }.takeIf { it >= 0 } ?: oldItem else 0
        if (r < 0) r = oldRow
        r = r.coerceIn(0, rows.size - 1)
        focusAt(r, i.coerceIn(0, (rows[r].items.size - 1).coerceAtLeast(0)))
    }

    private data class Spot(val title: String, val id: String, val row: Int, val item: Int)

    /** Ô poster đang được chọn: hàng nào, phim nào. */
    private fun focusedSpot(): Spot? {
        val f = currentFocus ?: return null
        val rowVh = rowsRv.findContainingViewHolder(f) as? RowAdapter.VH ?: return null
        val itemPos = rowVh.list.findContainingViewHolder(f)?.bindingAdapterPosition ?: return null
        val row = rows.getOrNull(rowVh.bindingAdapterPosition) ?: return null
        val m = row.items.getOrNull(itemPos) ?: return null
        return Spot(row.title, m.id, rowVh.bindingAdapterPosition, itemPos)
    }

    private fun focusAt(row: Int, item: Int) {
        rowsRv.post {
            rowsRv.scrollToPosition(row)
            rowsRv.post {
                val vh = rowsRv.findViewHolderForAdapterPosition(row) as? RowAdapter.VH ?: return@post
                vh.list.scrollToPosition(item)
                vh.list.post {
                    (vh.list.findViewHolderForAdapterPosition(item)?.itemView ?: vh.list.getChildAt(0))?.requestFocus()
                }
            }
        }
    }

    /** Giữ OK trên poster: thêm / bỏ khỏi Danh sách của tôi. */
    private fun toggleFavorite(m: Movie) {
        val added = MovieLibrary.toggleFavorite(m.copy(badge = null))
        Ui.toast(this, if (added) "Đã lưu “${m.title}” vào Danh sách của tôi" else "Đã bỏ “${m.title}” khỏi Danh sách của tôi")
        if (homeRows.isNotEmpty()) refreshLocal()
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
                homeRows = localRows() + list.map { LiveRow(it.title, it.key, ArrayList(it.items)) }
                showRows(homeRows)
            }.onFailure {
                // Mất mạng: vẫn hiện phim đang xem dở / đã lưu (ảnh có thể còn trong bộ nhớ đệm)
                val local = localRows()
                if (local.isNotEmpty()) {
                    homeRows = local
                    showRows(homeRows)
                    Ui.toast(this, "Không tải được danh sách phim mới · kiểm tra kết nối mạng", long = true)
                    return@onFailure
                }
                showEmpty("Không tải được danh sách phim.\nKiểm tra kết nối mạng rồi thử lại.\n(${it.message ?: it.javaClass.simpleName})") }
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
        AlertDialog.Builder(this, R.style.Theme_TVNha_Dialog)
            .setTitle("Duyệt phim")
            .setItems((kinds.map { it.label } + "Lọc nâng cao…").toTypedArray()) { _, i ->
                if (i < kinds.size) pickBrowse(kinds[i]) else askSearch(filters = true)
            }
            .setNegativeButton("Đóng", null)
            .show()
    }

    private fun pickBrowse(kind: BrowseKind) {
        val src = source
        Ui.toast(this, "Đang tải ${kind.label.lowercase()}…")
        Bg.run({ src.browse(kind) }) { r ->
            if (isFinishing) return@run
            r.onSuccess { list ->
                if (list.isEmpty()) return@onSuccess
                AlertDialog.Builder(this, R.style.Theme_TVNha_Dialog)
                    .setTitle(kind.label)
                    .setItems(list.map { it.second }.toTypedArray()) { _, i -> openBrowse(kind, list[i]) }
                    .setNegativeButton("Đóng", null)
                    .show()
            }.onFailure { Ui.toast(this, "Không tải được ${kind.label.lowercase()}: ${it.message}") }
        }
    }

    /** Hiện phim của một thể loại / quốc gia: một hàng, lướt tới cuối tự tải thêm. */
    private fun openBrowse(kind: BrowseKind, item: Pair<String, String>) {
        heroTitle.text = "Đang tải ${item.second}…"
        Bg.run({ source.page(item.first, 1) }) { r ->
            if (isFinishing) return@run
            r.onSuccess { found ->
                if (found.isEmpty()) {
                    Ui.toast(this, "Chưa có phim ${item.second}")
                    rows.firstOrNull()?.items?.firstOrNull()?.let { showHero(it) }
                } else showRows(listOf(LiveRow("${kind.label}: ${item.second}", item.first, ArrayList(found))))
            }.onFailure { Ui.toast(this, "Lỗi: ${it.message}") }
        }
    }

    /** Điều kiện tìm lần trước: mở lại hộp tìm vẫn giữ nguyên để chỉnh tiếp. */
    private var lastFilter = SearchFilter()

    /** Hộp tìm đang mở (nhận kết quả giọng nói). */
    private var searchDlg: MovieSearchDialog? = null

    private fun askSearch(filters: Boolean = false, voice: Boolean = false) {
        val dlg = MovieSearchDialog(this, lastFilter, filters) { doSearch(it) }
        searchDlg = dlg
        dlg.show()
        if (voice) dlg.startVoice()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode == MovieSearchDialog.REQ_VOICE) {
            val text = MovieSearchDialog.voiceResult(resultCode, data)
            if (resultCode != RESULT_OK) return   // bấm Quay lại: thôi, không báo gì
            if (text.isNullOrBlank()) Ui.toast(this, "Không nghe rõ, hãy thử nói lại")
            else searchDlg?.onVoice(text)
            return
        }
        @Suppress("DEPRECATION") super.onActivityResult(requestCode, resultCode, data)
    }

    /** Tìm nâng cao: một hàng kết quả, lướt tới cuối tự tải thêm trang. */
    private fun doSearch(f: SearchFilter) {
        lastFilter = f
        val src = source
        val what = f.describe()
        val prevTitle = heroTitle.text
        heroTitle.text = "Đang tìm $what…"
        Bg.run({ src.searchPage(f, 1) }) { r ->
            if (isFinishing || src !== source) return@run
            r.onSuccess { res ->
                val found = res?.items.orEmpty()
                if (found.isEmpty()) {
                    heroTitle.text = prevTitle
                    Ui.toast(this, "Không tìm thấy phim nào: $what", long = true)
                    askSearch(filters = f.hasFilters)   // mở lại để chỉnh từ khoá / bộ lọc
                } else {
                    val count = res?.total?.let { " · " + String.format(java.util.Locale.US, "%,d", it).replace(',', '.') + " phim" }.orEmpty()
                    showRows(listOf(LiveRow("Kết quả: $what$count", f.key(), ArrayList(found))))
                }
            }.onFailure {
                heroTitle.text = prevTitle
                Ui.toast(this, "Lỗi tìm kiếm: ${it.message}")
            }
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
            val progress: View = v.findViewById(R.id.progress)
            val fill: View = v.findViewById(R.id.progress_fill)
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
            // Xem tiếp: thanh tiến độ dưới poster (poster rộng 118dp, chừa lề 8dp hai bên)
            val p = row.progress[m.id]
            h.progress.visibility = if (p != null && p > 0.01f) View.VISIBLE else View.GONE
            if (p != null) {
                val full = (102 * resources.displayMetrics.density).toInt()
                h.fill.layoutParams = h.fill.layoutParams.apply { width = (full * p.coerceIn(0f, 1f)).toInt().coerceAtLeast(1) }
            }
            h.itemView.setOnLongClickListener { toggleFavorite(m); true }
            h.itemView.setOnFocusChangeListener { v, has ->
                if (has) Ui.unclip(v)
                val s = if (has) 1.08f else 1f
                v.animate().scaleX(s).scaleY(s).setDuration(Ui.FOCUS_MS).setInterpolator(Ui.focusEase).start()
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
