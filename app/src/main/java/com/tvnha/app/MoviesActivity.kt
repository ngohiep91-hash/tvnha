package com.tvnha.app

import android.content.Intent
import android.graphics.Rect
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView

/**
 * Trang chính mục Phim, bố cục kiểu Prime Video:
 *  - thanh menu trên cùng: Tìm kiếm · Trang chủ · Phim bộ · Phim lẻ · … · Của tôi
 *  - Trang chủ: banner lớn tự chuyển (Xem ngay / Chi tiết / ＋), bên dưới là các hàng thẻ phim ngang 16:9
 *  - Chọn một mục menu hoặc tìm kiếm: lưới thẻ phim, lướt tới cuối tự tải thêm.
 * Tất cả nằm trong một danh sách cuộn dọc; ảnh banner ở phía sau, trượt lên theo danh sách.
 */
class MoviesActivity : TvActivity() {
    private lateinit var rv: RecyclerView
    private lateinit var heroArt: View
    private lateinit var backdrop: ImageView
    private lateinit var backdropBlur: ImageView
    private lateinit var empty: View
    private lateinit var emptyText: TextView

    /** Một hàng (hoặc một lưới) phim; tự tải thêm trang khi lướt gần cuối. */
    private class LiveRow(
        val title: String, val key: String?, val items: ArrayList<Movie>,
        /** Hàng riêng của người dùng (Xem tiếp / Danh sách của tôi), lấy trên máy, không tải thêm. */
        val local: Boolean = false,
        /** Tiến độ xem theo mã phim (hàng Xem tiếp). */
        val progress: Map<String, Float> = emptyMap(),
        /** Hàng Xem tiếp: giữ OK trên thẻ thì bỏ được khỏi hàng. */
        val recent: Boolean = false,
    ) {
        var page = 1
        var loading = false
        var done = key == null
        /** Tổng số phim (kết quả tìm), để hiện dưới tiêu đề lưới. */
        var total: Int? = null
    }

    /** Mục trên thanh menu; [key] = khoá hàng của nguồn, [HOME] / [MINE] là hai mục đặc biệt. */
    private class Tab(val label: String, val key: String)

    private val source = CatalogSource
    private val tabs: List<Tab> by lazy {
        listOf(Tab("Trang chủ", HOME)) + source.sections.map { Tab(it.second, it.first) } + Tab("Của tôi", MINE)
    }
    /** Mục menu đang chọn: chỉ số trong [tabs]; -1 = đang xem kết quả tìm kiếm. */
    private var tab = 0
    private val mineTab get() = tabs.indexOfFirst { it.key == MINE }

    private var homeRows: List<LiveRow> = emptyList()
    /** Trang "Của tôi": hai hàng Xem tiếp + Danh sách của tôi (không có banner). */
    private var mine = false
    private var mineRows: List<LiveRow> = emptyList()
    /** Lưới mở từ ô "Xem tất cả" của một hàng: Quay lại thì về đúng hàng đó. */
    private class Origin(val mine: Boolean, val row: Int)
    private var origin: Origin? = null

    /** Các hàng đang hiện (Trang chủ hoặc Của tôi). */
    private fun shownRows() = if (mine) mineRows else homeRows
    /** null = Trang chủ; khác null = đang xem lưới (một mục menu / kết quả tìm). */
    private var grid: LiveRow? = null
    /** Trang chủ đang tải: phần đầu chỉ có thanh menu, bên dưới là khung chờ. */
    private var homeLoading = false
    /** Lưới đang tải trang đầu (hiện "Đang tải…" dưới tiêu đề). */
    private var gridLoading = false
    /** Đánh số mỗi lần mở lưới, bỏ kết quả về muộn của lần mở trước. */
    private var gridReq = 0

    /** Các phim xoay vòng trên banner. */
    private var featured: List<Movie> = emptyList()
    private var heroIndex = 0
    private var shownBackdrop: String? = null

    private val handler = Handler(Looper.getMainLooper())
    private val adapter = PageAdapter()
    private val idle = IdleTimer(this)
    private var header: HeaderVH? = null
    private var resumed = false

    private val density by lazy { resources.displayMetrics.density }
    private fun dp(v: Int) = (v * density).toInt()

    // ------------------------------------------------------------------ vòng đời

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_movies)
        rv = findViewById(R.id.rows)
        heroArt = findViewById(R.id.hero_art)
        backdrop = findViewById(R.id.backdrop)
        backdropBlur = findViewById(R.id.backdrop_blur)
        empty = findViewById(R.id.empty)
        emptyText = findViewById(R.id.empty_text)

        rv.itemAnimator = null
        rv.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(r: RecyclerView, dx: Int, dy: Int) = syncHeroArt()
        })
        findViewById<View>(R.id.btn_retry).apply { setOnClickListener { load() }; Ui.focusScale(this) }
        // Mở từ "Xem thêm" ở trang chi tiết: vào thẳng lưới, khỏi tải Trang chủ; Quay lại là về trang chi tiết
        val key = intent.getStringExtra(EXTRA_KEY)
        if (key != null) openKey(NO_TAB, intent.getStringExtra(EXTRA_TITLE) ?: "Phim", key) else load()
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        applyTmdb.run()
        idle.start()
        scheduleRotate()
        // Đổi cài đặt "Ẩn phim 18+" -> tải lại danh sách
        if (loadedHideAdult != null && loadedHideAdult != Prefs.hideAdult) { load(); return }
        MovieSession.hiddenId?.let { id -> MovieSession.hiddenId = null; removeMovie(id) }
        // Vừa xem phim / lưu phim ở trang chi tiết -> cập nhật hàng Xem tiếp, Danh sách của tôi
        if (homeRows.isNotEmpty() && MovieLibrary.signature() != librarySig) refreshLocal()
    }

    override fun onPause() {
        super.onPause()
        resumed = false
        idle.stop()
        handler.removeCallbacks(rotate)
        handler.removeCallbacks(applyTmdb)
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        idle.reset()
        // Nút Search / micro trên remote: mở hộp tìm và nghe giọng nói luôn
        if (event.keyCode == KeyEvent.KEYCODE_SEARCH) {
            if (event.action == KeyEvent.ACTION_UP) askSearch(voice = MovieSearchDialog.voiceAvailable(this))
            return true
        }
        // Người dùng đang bấm: tạm hoãn banner tự chuyển
        if (event.action == KeyEvent.ACTION_DOWN) scheduleRotate()
        return super.dispatchKeyEvent(event)
    }

    override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean { idle.reset(); return super.dispatchTouchEvent(ev) }

    /** Quay lại: lưới -> Trang chủ; Trang chủ đang cuộn xuống -> về đầu trang; đang ở đầu -> thoát. */
    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        val o = origin
        if (grid != null && o?.mine == true) { origin = null; showMine(focusRow = o.row); return }
        if ((grid != null || mine) && (homeRows.isNotEmpty() || homeLoading)) { origin = null; showHome(focusRow = o?.row); return }
        if (grid == null && !mine && homeRows.isNotEmpty() && !atTop()) { scrollTopAndFocusHero(); return }
        @Suppress("DEPRECATION") super.onBackPressed()
    }

    // ------------------------------------------------------------------ tải dữ liệu

    private var loadedHideAdult: Boolean? = null
    private var librarySig = ""

    private fun load() {
        loadedHideAdult = Prefs.hideAdult
        val src = source
        homeRows = emptyList()
        featured = emptyList()
        grid = null
        mine = false
        origin = null
        tab = 0
        homeLoading = true
        empty.visibility = View.GONE
        heroArt.visibility = View.GONE
        rv.setPadding(0, 0, 0, rv.paddingBottom)
        rv.layoutManager = PageLinear()
        rv.adapter = adapter
        adapter.notifyDataSetChanged()
        focusWhenReady { navView(0) }
        Bg.run({ src.home() }) { r ->
            if (isFinishing) return@run
            homeLoading = false
            r.onSuccess { list ->
                homeRows = localRows() + list.map { LiveRow(it.title, it.key, ArrayList(it.items)) }
                homeReady()
            }.onFailure {
                // Mất mạng: vẫn hiện phim đang xem dở / đã lưu (ảnh có thể còn trong bộ nhớ đệm)
                val local = localRows()
                if (local.isNotEmpty()) {
                    homeRows = local
                    homeReady()
                    Ui.toast(this, "Không tải được danh sách phim mới · kiểm tra kết nối mạng", long = true)
                    return@onFailure
                }
                val msg = "Không tải được danh sách phim.\nKiểm tra kết nối mạng rồi thử lại.\n(${it.message ?: it.javaClass.simpleName})"
                if (grid == null) showEmpty(msg) else Ui.toast(this, "Không tải được Trang chủ · kiểm tra kết nối mạng", long = true)
            }
        }
    }

    /** Trang chủ tải xong. Đang xem một mục khác (mở trong lúc chờ) thì để yên, quay lại mới thấy. */
    private fun homeReady() {
        if (grid != null) { pickFeatured(); return }
        // Người dùng đã tự di chuyển trên thanh menu trong lúc chờ thì giữ nguyên chỗ đó;
        // còn đang ở ô "Trang chủ" (chỗ đặt sẵn) thì chuyển xuống nút Xem ngay như bình thường
        val f = currentFocus
        val moved = f != null && f !== navView(0) && header?.nav?.let { isInside(f, it) } == true
        showHome(animate = true, focusHero = !moved)
    }

    /** Hai hàng riêng của người dùng, đứng đầu Trang chủ. */
    private fun localRows(): List<LiveRow> {
        librarySig = MovieLibrary.signature()
        val out = ArrayList<LiveRow>()
        val recent = MovieLibrary.recent()
        if (recent.isNotEmpty()) out.add(LiveRow("Xem tiếp", null,
            recent.mapTo(ArrayList()) { r -> r.movie.copy(badge = r.episode.ifBlank { null }) },
            local = true, progress = recent.associate { it.movie.id to it.progress }, recent = true))
        val favs = MovieLibrary.favorites()
        if (favs.isNotEmpty()) out.add(LiveRow("Danh sách của tôi", null, ArrayList(favs), local = true))
        return out
    }

    /** Banner: vài phim mới nhất có ảnh ngang (ưu tiên hàng đầu tiên lấy từ mạng). */
    private fun pickFeatured() {
        val pool = homeRows.firstOrNull { !it.local }?.items ?: homeRows.flatMap { it.items }
        featured = pool.filter { it.backdrop != null }.ifEmpty { pool }.take(6)
        heroIndex = heroIndex.coerceIn(0, (featured.size - 1).coerceAtLeast(0))
    }

    /** Tải trang kế tiếp của một hàng / lưới rồi báo vị trí vừa chèn. */
    private fun loadMore(row: LiveRow, dupes: Int = 0, inserted: (start: Int, count: Int) -> Unit) {
        val key = row.key ?: return
        if (row.loading || row.done) return
        val src = source
        row.loading = true
        val next = row.page + 1
        Bg.run({ src.page(key, next) }) { r ->
            row.loading = false
            if (isFinishing) return@run
            r.onSuccess { more ->
                if (more.isEmpty()) { row.done = true; return@onSuccess }
                val seen = row.items.mapTo(HashSet()) { it.id }
                val fresh = more.filter { it.id !in seen }
                row.page = next
                // Trang toàn phim đã có (nguồn gộp trùng, API trả lại trang cuối): tải luôn trang sau,
                // không thì lưới đứng yên vì không còn ô mới nào được gắn để gọi tải tiếp; 3 lần liền thì coi như hết
                if (fresh.isEmpty()) { if (dupes >= 2) row.done = true else loadMore(row, dupes + 1, inserted); return@onSuccess }
                val start = row.items.size
                row.items.addAll(fresh)
                inserted(start, fresh.size)
                watchTmdb()
            }
        }
    }

    // ------------------------------------------------------------------ tên TMDB về trễ

    /** Danh sách hiện ra trước khi TMDB trả lời hết: mỗi giây thay các tên vừa về, tới khi hỏi xong. */
    private val applyTmdb: Runnable = object : Runnable {
        override fun run() {
            val more = Tmdb.busy   // xem trước khi thay, để không sót tên về đúng lúc này
            for ((r, row) in homeRows.withIndex()) if (!row.local) {
                val list = if (grid == null && !mine) (rv.findViewHolderForAdapterPosition(r + 1) as? RowVH)?.list?.adapter else null
                applyTmdb(row) { list?.notifyItemChanged(it) }
            }
            grid?.let { g -> applyTmdb(g) { adapter.notifyItemChanged(it + 1) } }
            val hero = featured.map(Tmdb::applyCached)
            if (hero != featured) {
                featured = hero
                if (grid == null && !mine) { header?.let { bindHero(it) }; showBackdrop() }
            }
            if (more && resumed) handler.postDelayed(this, 1_000)
        }
    }

    private inline fun applyTmdb(row: LiveRow, changed: (Int) -> Unit) {
        for (i in row.items.indices) {
            val m = Tmdb.applyCached(row.items[i])
            if (m != row.items[i]) { row.items[i] = m; changed(i) }
        }
    }

    private fun watchTmdb() {
        handler.removeCallbacks(applyTmdb)
        if (resumed) handler.postDelayed(applyTmdb, 1_000)
    }

    // ------------------------------------------------------------------ chuyển màn

    /** [focusRow]: quay về từ lưới "Xem tất cả" -> chọn lại ô đó của hàng này thay vì nút Xem ngay. */
    private fun showHome(animate: Boolean = false, focusHero: Boolean = true, focusRow: Int? = null) {
        if (homeLoading) { showLoadingHome(); return }
        if (homeRows.isEmpty() || homeRows.all { it.items.isEmpty() }) { showEmpty("Không có phim nào."); return }
        grid = null
        mine = false
        gridReq++
        tab = 0
        empty.visibility = View.GONE
        pickFeatured()
        heroArt.visibility = View.VISIBLE
        rv.setPadding(0, 0, 0, rv.paddingBottom)
        rv.layoutManager = PageLinear()
        rv.adapter = adapter
        adapter.notifyDataSetChanged()
        rv.scrollToPosition(0)
        showBackdrop(force = true)
        if (animate) { heroArt.alpha = 0f; heroArt.animate().alpha(1f).setDuration(320).start() }
        rv.post { syncHeroArt() }
        watchTmdb()
        val row = focusRow?.takeIf { it in homeRows.indices }
        if (row != null) focusAt(row, homeRows[row].items.size)
        else if (focusHero) focusWhenReady { header?.play }
        scheduleRotate()
    }

    /** Bấm Trang chủ / Quay lại trong lúc Trang chủ còn đang tải: về lại khung chờ. */
    private fun showLoadingHome() {
        grid = null
        mine = false
        gridReq++
        tab = 0
        heroArt.visibility = View.GONE
        rv.setPadding(0, 0, 0, rv.paddingBottom)
        rv.layoutManager = PageLinear()
        rv.adapter = adapter
        adapter.notifyDataSetChanged()
        rv.scrollToPosition(0)
        focusWhenReady { navView(0) }
    }

    /** Mở lưới phim của một mục menu (hoặc "Của tôi"). */
    private fun openTab(i: Int) {
        val t = tabs[i]
        origin = null
        if (t.key == HOME) {
            // Mở thẳng lưới (từ trang chi tiết) nên Trang chủ chưa tải
            if (homeRows.isEmpty() && !homeLoading) load() else if (grid != null || mine) showHome()
            return
        }
        if (t.key == MINE) { showMine(); return }
        openKey(i, t.label, t.key)
    }

    /** Lưới phim của một khoá hàng: tải trang đầu, lướt tới cuối tự tải thêm. */
    private fun openKey(tabIndex: Int, label: String, key: String) {
        val row = LiveRow(label, key, ArrayList())
        val req = showGrid(tabIndex, row, loading = true)
        val src = source
        Bg.run({ src.page(key, 1) }) { r ->
            if (isFinishing || req != gridReq) return@run
            gridLoading = false
            r.onSuccess { list ->
                row.items.addAll(list)
                if (list.isEmpty()) row.done = true
                adapter.notifyDataSetChanged()
                watchTmdb()
                if (currentFocus == null) focusWhenReady { rv.findViewHolderForAdapterPosition(1)?.itemView }
            }.onFailure {
                adapter.notifyItemChanged(0)
                Ui.toast(this, "Không tải được $label: ${it.message}")
            }
        }
    }

    /** Chuyển sang lưới; giữ ô đang chọn trên thanh menu. Trả về số hiệu lần mở. */
    private fun showGrid(tabIndex: Int, row: LiveRow, loading: Boolean): Int {
        val keepNavFocus = currentFocus?.let { header?.nav?.let { n -> isInside(it, n) } } == true
        grid = row
        mine = false
        gridLoading = loading
        tab = tabIndex
        empty.visibility = View.GONE
        heroArt.visibility = View.GONE
        handler.removeCallbacks(rotate)
        val pad = resources.getDimensionPixelSize(R.dimen.movie_row_pad)
        rv.setPadding(pad, 0, pad, rv.paddingBottom)
        val span = gridSpan()
        rv.layoutManager = PageGrid(span).apply {
            spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() {
                override fun getSpanSize(position: Int) = if (position == 0) span else 1
            }
        }
        rv.adapter = adapter
        adapter.notifyDataSetChanged()
        rv.scrollToPosition(0)
        if (keepNavFocus) focusWhenReady { navView(tabIndex) }
        return ++gridReq
    }

    /** Trang "Của tôi": hàng Xem tiếp + Danh sách của tôi, mỗi hàng có ô "Xem tất cả". */
    private fun showMine(focusRow: Int? = null) {
        val keepNavFocus = currentFocus?.let { header?.nav?.let { n -> isInside(it, n) } } == true
        grid = null
        mine = true
        gridReq++
        tab = mineTab
        mineRows = localRows()
        empty.visibility = View.GONE
        heroArt.visibility = View.GONE
        handler.removeCallbacks(rotate)
        rv.setPadding(0, 0, 0, rv.paddingBottom)
        rv.layoutManager = PageLinear()
        rv.adapter = adapter
        adapter.notifyDataSetChanged()
        rv.scrollToPosition(0)
        val row = focusRow?.takeIf { it in mineRows.indices }
        when {
            row != null -> focusAt(row, mineRows[row].items.size)
            keepNavFocus -> focusWhenReady { navView(tab) }
        }
    }

    /** Ô "Xem tất cả" cuối một hàng: mở cả hàng thành lưới (hàng từ mạng thì lướt tiếp sẽ tải thêm). */
    private fun openRow(row: LiveRow) {
        val idx = shownRows().indexOf(row)
        val from = Origin(mine, idx)
        val copy = LiveRow(row.title, row.key, ArrayList(row.items), local = row.local, progress = row.progress, recent = row.recent)
            .apply { page = row.page; done = row.done }
        // Hàng trùng một mục menu (Phim bộ, Phim lẻ…) thì sáng mục đó; hàng của tôi thì sáng "Của tôi"
        val t = tabs.indexOfFirst { it.key == row.key && row.key != null }.takeIf { it >= 0 } ?: if (row.local) mineTab else NO_TAB
        showGrid(t, copy, loading = false)
        origin = from
        focusWhenReady { rv.findViewHolderForAdapterPosition(1)?.itemView }
    }

    private fun showEmpty(msg: String) {
        homeRows = emptyList()
        grid = null
        mine = false
        rv.adapter = adapter
        adapter.notifyDataSetChanged()
        heroArt.visibility = View.GONE
        empty.visibility = View.VISIBLE
        emptyText.text = msg
        findViewById<View>(R.id.btn_retry).requestFocus()
    }

    /** Số cột lưới và bề rộng thẻ trong lưới (thẻ giãn đều cho kín hàng). */
    private fun gridSpan(): Int {
        val pad = resources.getDimensionPixelSize(R.dimen.movie_row_pad)
        val card = resources.getDimensionPixelSize(R.dimen.pv_card_w) + dp(14)
        return ((resources.displayMetrics.widthPixels - 2 * pad) / card).coerceAtLeast(2)
    }

    private fun gridCardWidth(): Int {
        val pad = resources.getDimensionPixelSize(R.dimen.movie_row_pad)
        return (resources.displayMetrics.widthPixels - 2 * pad) / gridSpan() - dp(14)
    }

    // ------------------------------------------------------------------ banner

    /** Ảnh banner trượt lên cùng phần đầu danh sách, mờ dần khi cuộn xuống các hàng. */
    private fun syncHeroArt() {
        if (grid != null || mine) return
        val top = rv.layoutManager?.findViewByPosition(0)?.top
        if (top == null) { heroArt.translationY = -heroArt.height.toFloat(); return }
        heroArt.translationY = top.toFloat()
        heroArt.alpha = (1f + top / (heroArt.height * 0.8f)).coerceIn(0f, 1f)
    }

    private fun atTop() = (rv.layoutManager?.findViewByPosition(0)?.top ?: -1) >= 0

    private fun scrollTopAndFocusHero() {
        rv.smoothScrollToPosition(0)
        focusWhenReady { header?.play }
    }

    private val rotate = Runnable { if (grid == null && !mine && featured.size > 1 && atTop()) moveHero(1) else scheduleRotate() }

    /** Banner tự chuyển sau 8 giây không bấm gì. */
    private fun scheduleRotate() {
        handler.removeCallbacks(rotate)
        if (resumed && grid == null && !mine && featured.size > 1) handler.postDelayed(rotate, 8000)
    }

    private fun moveHero(step: Int) {
        if (featured.isEmpty()) return
        heroIndex = (heroIndex + step + featured.size) % featured.size
        header?.let { bindHero(it, fade = true) }
        showBackdrop()
        scheduleRotate()
    }

    private fun showBackdrop(force: Boolean = false) {
        val m = featured.getOrNull(heroIndex)
        val url = m?.backdrop ?: m?.poster
        if (!force && url == shownBackdrop) return
        shownBackdrop = url
        if (m == null) { backdrop.setImageDrawable(null); return }
        backdrop.animate().cancel()
        backdrop.animate().alpha(0f).setDuration(if (force) 0L else 160L).withEndAction {
            ImageLoader.load(backdrop, url, 960, m.backdropFallback ?: m.posterFallback)
            // Ảnh thu cực nhỏ rồi phóng to = nền nhoè cùng màu ảnh (chạy cả Android cũ, không cần RenderEffect)
            ImageLoader.load(backdropBlur, url, 48, m.backdropFallback ?: m.posterFallback)
            // Như moflix: ảnh mới trượt nhẹ sang trái (5% bề ngang) và hiện dần trong 0,5 giây
            backdrop.translationX = backdrop.width * 0.05f
            backdrop.animate().alpha(1f).translationX(0f).setDuration(500).setInterpolator(Ui.focusEase).start()
        }.start()
        prefetchHero()
    }

    /** Tải sẵn ảnh banner kế tiếp và trước đó: lúc chuyển (tự động hay bấm / vuốt) ảnh hiện ngay. */
    private fun prefetchHero() {
        if (featured.size < 2) return
        for (step in intArrayOf(1, -1)) {
            val n = featured[(heroIndex + step + featured.size) % featured.size]
            ImageLoader.prefetch(n.backdrop ?: n.poster, 960, n.backdropFallback ?: n.posterFallback)
        }
    }

    private fun bindHero(h: HeaderVH, fade: Boolean = false) {
        val m = featured.getOrNull(heroIndex)
        h.hero.visibility = when {
            m != null -> View.VISIBLE
            homeLoading -> View.INVISIBLE
            else -> View.GONE
        }
        if (m == null) return
        // Đang đứng ở nút trên banner -> tải sẵn phim đang hiện
        if (h.hero.hasFocus()) MovieSession.prefetch(m)
        h.kicker.text = homeRows.firstOrNull { !it.local }?.title.orEmpty()
        h.title.text = m.title
        h.meta.text = listOfNotNull(m.year?.toString(), m.badge).joinToString("  ·  ")
        h.desc.text = m.summary.orEmpty()
        h.desc.visibility = if (m.summary.isNullOrBlank()) View.GONE else View.VISIBLE
        h.play.text = if (MovieLibrary.progressOf(m.id) != null) "▶  Xem tiếp" else "▶  Xem ngay"
        h.fav.text = if (MovieLibrary.isFavorite(m.id)) "✓" else "＋"
        // Màn ngang: hàng ảnh nhỏ các phim nổi bật (phim đang hiện viền trắng, to hơn); màn dọc: chấm trang
        val useThumbs = resources.getBoolean(R.bool.pv_hero_thumbs) && featured.size > 1
        h.thumbs.visibility = if (useThumbs) View.VISIBLE else View.GONE
        if (useThumbs) {
            val ids = featured.map { it.id }
            if (h.thumbs.tag != ids) {
                h.thumbs.tag = ids
                h.thumbs.removeAllViews()
                featured.forEach { f ->
                    h.thumbs.addView(ImageView(this).apply {
                        scaleType = ImageView.ScaleType.CENTER_CROP
                        setBackgroundResource(R.drawable.pv_thumb_bg)
                        setPadding(dp(2), dp(2), dp(2), dp(2))
                        outlineProvider = ViewOutlineProvider.BACKGROUND; clipToOutline = true
                        ImageLoader.load(this, f.backdrop ?: f.poster, 160, f.backdropFallback ?: f.posterFallback)
                    }, LinearLayout.LayoutParams(dp(64), dp(40)).apply { marginStart = dp(6) })
                }
            }
            for (i in 0 until h.thumbs.childCount) {
                val t = h.thumbs.getChildAt(i)
                val on = i == heroIndex
                t.isSelected = on
                t.animate().scaleX(if (on) 1f else 0.92f).scaleY(if (on) 1f else 0.92f).alpha(if (on) 1f else 0.6f).setDuration(250).start()
            }
        }
        // Chấm trang: chấm đang hiện dài hơn
        if (h.dots.childCount != featured.size) {
            h.dots.removeAllViews()
            repeat(featured.size) {
                h.dots.addView(View(this).apply { setBackgroundResource(R.drawable.pv_dot) },
                    LinearLayout.LayoutParams(dp(6), dp(6)).apply { marginEnd = dp(6) })
            }
        }
        h.dots.visibility = if (featured.size > 1 && !useThumbs) View.VISIBLE else View.GONE
        for (i in 0 until h.dots.childCount) {
            val d = h.dots.getChildAt(i)
            d.isSelected = i == heroIndex
            d.layoutParams = d.layoutParams.apply { width = dp(if (i == heroIndex) 18 else 6) }
        }
        // Như moflix: chữ + nút trượt từ trái vào 50dp và hiện dần trong 0,5 giây
        if (fade) for (v in listOf(h.kicker, h.title, h.meta, h.desc, h.play.parent as View)) {
            v.alpha = 0f; v.translationX = -dp(50).toFloat()
            v.animate().alpha(1f).translationX(0f).setDuration(500).setInterpolator(Ui.focusEase).start()
        }
    }

    // ------------------------------------------------------------------ thanh menu

    private fun buildNav(nav: LinearLayout) {
        nav.removeAllViews()
        // Tìm kiếm: nút tròn đầu thanh
        val search = FrameLayout(this).apply {
            setBackgroundResource(R.drawable.pv_tab_bg)
            isFocusable = true; isClickable = true
            contentDescription = "Tìm kiếm"
            setOnClickListener { askSearch() }
            addView(ImageView(this@MoviesActivity).apply {
                setImageResource(R.drawable.ic_search)
                @Suppress("DEPRECATION")
                imageTintList = resources.getColorStateList(R.color.pv_tab_fg)
                isDuplicateParentStateEnabled = true
            }, FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER))
        }
        nav.addView(search, LinearLayout.LayoutParams(dp(40), dp(40)).apply { marginEnd = dp(8) })
        tabs.forEachIndexed { i, t ->
            nav.addView(TextView(this).apply {
                text = t.label
                textSize = 16f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                @Suppress("DEPRECATION")
                setTextColor(resources.getColorStateList(R.color.pv_tab_fg))
                setBackgroundResource(R.drawable.pv_tab_bg)
                gravity = Gravity.CENTER
                setPadding(dp(16), 0, dp(16), 0)
                isFocusable = true; isClickable = true
                setOnClickListener { openTab(i) }
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(40)).apply { marginEnd = dp(4) })
        }
    }

    /** Ô trên thanh menu ứng với mục [i] (-1 = nút Tìm kiếm). */
    private fun navView(i: Int): View? = header?.nav?.getChildAt(i + 1)

    private fun syncNav(nav: LinearLayout) {
        for (i in 0 until nav.childCount) nav.getChildAt(i).isSelected = i - 1 == tab
    }

    /** Đặt focus khi danh sách đã dựng xong (thử lại vài nhịp nếu ô chưa hiện). */
    private fun focusWhenReady(tries: Int = 5, find: () -> View?) {
        rv.post {
            val v = find()
            if (v != null && v.isShown && v.requestFocus()) return@post
            if (tries > 0) focusWhenReady(tries - 1, find)
        }
    }

    private fun isInside(v: View, parent: View): Boolean {
        var p: View? = v
        while (p != null) { if (p === parent) return true; p = p.parent as? View }
        return false
    }

    // ------------------------------------------------------------------ cập nhật khi quay lại

    private data class Spot(val title: String, val id: String, val row: Int, val item: Int)

    /** Thẻ đang được chọn ở Trang chủ: hàng nào, phim nào. */
    private fun focusedSpot(): Spot? {
        val f = currentFocus ?: return null
        val rowVh = rv.findContainingViewHolder(f) as? RowVH ?: return null
        val itemPos = rowVh.list.findContainingViewHolder(f)?.bindingAdapterPosition ?: return null
        val r = rowVh.bindingAdapterPosition - 1
        val row = shownRows().getOrNull(r) ?: return null
        val m = row.items.getOrNull(itemPos) ?: return null
        return Spot(row.title, m.id, r, itemPos)
    }

    private fun focusAt(row: Int, item: Int) {
        val pos = row + 1
        rv.post {
            rv.scrollToPosition(pos)
            rv.post {
                val vh = rv.findViewHolderForAdapterPosition(pos) as? RowVH ?: return@post
                vh.list.scrollToPosition(item)
                vh.list.post { (vh.list.findViewHolderForAdapterPosition(item)?.itemView ?: vh.list.getChildAt(0))?.requestFocus() }
            }
        }
    }

    /** Dựng lại hai hàng riêng, giữ thẻ đang chọn (theo phim). */
    private fun refreshLocal() {
        val local = localRows()
        homeRows = local + homeRows.filter { !it.local }
        val g = grid
        if (g != null) {
            // Lưới Xem tiếp / Danh sách của tôi: thay bằng danh sách mới
            if (g.local) {
                val fresh = local.firstOrNull { it.title == g.title }
                grid = LiveRow(g.title, null, ArrayList(fresh?.items.orEmpty()), local = true, progress = fresh?.progress.orEmpty(), recent = g.recent)
                adapter.notifyDataSetChanged()
            }
            return
        }
        if (mine) mineRows = local
        val rows = shownRows()
        val spot = focusedSpot()
        val heroFocused = currentFocus?.let { f -> header?.hero?.let { isInside(f, it) } } == true
        adapter.notifyDataSetChanged()
        if (heroFocused || spot == null || rows.isEmpty()) return
        var r = rows.indexOfFirst { it.title == spot.title }
        val i = if (r >= 0) rows[r].items.indexOfFirst { it.id == spot.id }.takeIf { it >= 0 } ?: spot.item else 0
        if (r < 0) r = spot.row
        r = r.coerceIn(0, rows.size - 1)
        focusAt(r, i.coerceIn(0, (rows[r].items.size - 1).coerceAtLeast(0)))
    }

    /** Giữ OK trên thẻ / nút ＋ trên banner: thêm / bỏ khỏi Danh sách của tôi. */
    private fun toggleFavorite(m: Movie) {
        val added = MovieLibrary.toggleFavorite(m.copy(badge = null))
        Ui.toast(this, if (added) "Đã lưu “${m.title}” vào Danh sách của tôi" else "Đã bỏ “${m.title}” khỏi Danh sách của tôi")
        refreshLocal()
        if (grid == null && !mine) header?.let { bindHero(it) }
    }

    /** Giữ OK trên thẻ ở hàng Xem tiếp: bỏ khỏi hàng, hoặc lưu / bỏ khỏi Danh sách của tôi. */
    private fun recentActions(m: Movie) {
        val fav = if (MovieLibrary.isFavorite(m.id)) "Bỏ khỏi Danh sách của tôi" else "Lưu vào Danh sách của tôi"
        android.app.AlertDialog.Builder(this, R.style.Theme_TVNha_Dialog_Prime)
            .setTitle(m.title)
            .setItems(arrayOf("Bỏ khỏi Xem tiếp", fav)) { _, which ->
                if (which == 1) { toggleFavorite(m); return@setItems }
                MovieLibrary.finish(m.id)
                Ui.toast(this, "Đã bỏ “${m.title}” khỏi Xem tiếp")
                refreshLocal()
            }
            .show()
    }

    private fun removeMovie(id: String) {
        for (r in homeRows + mineRows) r.items.removeAll { it.id == id }
        homeRows = homeRows.filter { it.items.isNotEmpty() }
        mineRows = mineRows.filter { it.items.isNotEmpty() }
        if (featured.any { it.id == id }) { pickFeatured(); showBackdrop() }
        val g = grid
        if (g != null) {
            g.items.removeAll { it.id == id }
            // Kết quả tìm kiếm trống hết -> quay về Trang chủ
            if (g.items.isEmpty() && tab == -1 && homeRows.isNotEmpty()) { showHome(); return }
        }
        adapter.notifyDataSetChanged()
    }

    // ------------------------------------------------------------------ tìm kiếm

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

    /** Tìm (từ khoá + bộ lọc): kết quả hiện thành lưới, lướt tới cuối tự tải thêm trang. */
    private fun doSearch(f: SearchFilter) {
        lastFilter = f
        val src = source
        val what = f.describe()
        Ui.toast(this, "Đang tìm $what…")
        Bg.run({ src.searchPage(f, 1) }) { r ->
            if (isFinishing) return@run
            r.onSuccess { res ->
                val found = res?.items.orEmpty()
                if (found.isEmpty()) {
                    Ui.toast(this, "Không tìm thấy phim nào: $what", long = true)
                    askSearch(filters = f.hasFilters)   // mở lại để chỉnh từ khoá / bộ lọc
                } else {
                    val row = LiveRow("Kết quả: $what", f.key(), ArrayList(found)).apply { total = res?.total }
                    origin = null
                    showGrid(-1, row, loading = false)
                    watchTmdb()
                    focusWhenReady { rv.findViewHolderForAdapterPosition(1)?.itemView }
                }
            }.onFailure { Ui.toast(this, "Lỗi tìm kiếm: ${it.message}") }
        }
    }

    private fun openDetail(m: Movie, play: Boolean = false) {
        MovieSession.preview = m
        startActivity(Intent(this, MovieDetailActivity::class.java).putExtra("id", m.id).putExtra("play", play))
    }

    // ------------------------------------------------------------------ cuộn: canh hàng đang chọn

    /**
     * Chọn một hàng / thẻ: nếu nó nằm gọn trong màn hình khi ở đầu trang thì cuộn về đầu
     * (thấy cả banner, thanh menu); không thì kéo mép trên của nó lên sát đầu màn hình.
     */
    private fun align(parent: RecyclerView, child: View, immediate: Boolean): Boolean {
        val pos = parent.getChildAdapterPosition(child)
        if (pos == RecyclerView.NO_POSITION) return false
        val head = parent.layoutManager?.findViewByPosition(0)
        val dy = if (head != null && child.bottom - head.top <= parent.height - dp(16)) head.top
        else child.top - dp(if (grid == null) 12 else 20)
        if (dy == 0) return false
        if (immediate) parent.scrollBy(0, dy) else parent.smoothScrollBy(0, dy)
        return true
    }

    private inner class PageLinear : LinearLayoutManager(this@MoviesActivity) {
        override fun requestChildRectangleOnScreen(parent: RecyclerView, child: View, rect: Rect, immediate: Boolean, focusedChildVisible: Boolean) =
            align(parent, child, immediate)
    }

    private inner class PageGrid(span: Int) : GridLayoutManager(this@MoviesActivity, span) {
        override fun requestChildRectangleOnScreen(parent: RecyclerView, child: View, rect: Rect, immediate: Boolean, focusedChildVisible: Boolean) =
            align(parent, child, immediate)
    }

    // ------------------------------------------------------------------ danh sách

    private inner class HeaderVH(v: View) : RecyclerView.ViewHolder(v) {
        val nav: LinearLayout = v.findViewById(R.id.nav)
        val navScroll = nav.parent as View
        val hero: View = v.findViewById(R.id.hero)
        val kicker: TextView = v.findViewById(R.id.hero_kicker)
        val title: TextView = v.findViewById(R.id.hero_title)
        val meta: TextView = v.findViewById(R.id.hero_meta)
        val desc: TextView = v.findViewById(R.id.hero_desc)
        val play: TextView = v.findViewById(R.id.btn_play)
        val info: TextView = v.findViewById(R.id.btn_info)
        val fav: TextView = v.findViewById(R.id.btn_fav)
        val dots: LinearLayout = v.findViewById(R.id.dots)
        val thumbs: LinearLayout = v.findViewById(R.id.thumbs)
        val pageTitle: TextView = v.findViewById(R.id.page_title)
        val pageSub: TextView = v.findViewById(R.id.page_sub)

        init {
            buildNav(nav)
            fun cur() = featured.getOrNull(heroIndex)
            play.setOnClickListener { cur()?.let { openDetail(it, play = true) } }
            info.setOnClickListener { cur()?.let { openDetail(it) } }
            fav.setOnClickListener { cur()?.let { toggleFavorite(it) } }
            listOf(play, info, fav).forEach { Ui.focusScale(it, 1.05f) }
            // Trái ở nút đầu / phải ở nút cuối: chuyển phim trên banner
            play.setOnKeyListener { _, code, e ->
                if (code == KeyEvent.KEYCODE_DPAD_LEFT && featured.size > 1) { if (e.action == KeyEvent.ACTION_DOWN) moveHero(-1); true } else false
            }
            fav.setOnKeyListener { _, code, e ->
                if (code == KeyEvent.KEYCODE_DPAD_RIGHT && featured.size > 1) { if (e.action == KeyEvent.ACTION_DOWN) moveHero(1); true } else false
            }
            // Điện thoại: chạm vào banner (ngoài các nút) là mở chi tiết; vuốt ngang để đổi phim
            hero.setOnClickListener { cur()?.let { openDetail(it) } }
            hero.isFocusable = false
            val slop = android.view.ViewConfiguration.get(this@MoviesActivity).scaledTouchSlop
            var downX = 0f
            var downY = 0f
            hero.setOnTouchListener { v, e ->
                val dx = e.x - downX
                val horizontal = Math.abs(dx) > slop && Math.abs(dx) > Math.abs(e.y - downY)
                when (e.actionMasked) {
                    android.view.MotionEvent.ACTION_DOWN -> { downX = e.x; downY = e.y; false }
                    // Đang vuốt ngang: không để danh sách dọc giành lấy cử chỉ
                    android.view.MotionEvent.ACTION_MOVE -> { if (horizontal) v.parent?.requestDisallowInterceptTouchEvent(true); false }
                    android.view.MotionEvent.ACTION_UP -> {
                        if (!horizontal) return@setOnTouchListener false   // chạm thường: mở chi tiết
                        if (Math.abs(dx) >= dp(48) && featured.size > 1) moveHero(if (dx < 0) 1 else -1)
                        // Đã vuốt: huỷ cú chạm để không tính thành bấm
                        val cancel = android.view.MotionEvent.obtain(e).apply { action = android.view.MotionEvent.ACTION_CANCEL }
                        v.onTouchEvent(cancel)
                        cancel.recycle()
                        true
                    }
                    else -> false
                }
            }
        }
    }

    private class SkelVH(v: View) : RecyclerView.ViewHolder(v)

    private inner class RowVH(v: View) : RecyclerView.ViewHolder(v) {
        val title: TextView = v.findViewById(R.id.row_title)
        val list: RecyclerView = v.findViewById(R.id.list)
        val more: View = v.findViewById<View>(R.id.row_more).also { Ui.focusScale(it, 1.05f) }
    }

    /** Hàng có ô "Xem tất cả" cuối hàng và nút "Xem thêm" cạnh tiêu đề. */
    private fun hasMore(row: LiveRow) = row.key != null || row.items.size >= MORE_MIN

    private inner class CardVH(v: View) : RecyclerView.ViewHolder(v) {
        val frame: View = v.findViewById(R.id.frame)
        val poster: ImageView = v.findViewById(R.id.poster)
        val badge: TextView = v.findViewById(R.id.badge)
        val title: TextView = v.findViewById(R.id.title)
        val meta: TextView = v.findViewById(R.id.meta)
        val progress: View = v.findViewById(R.id.progress)
        val fill: View = v.findViewById(R.id.progress_fill)
    }

    private fun makeCard(p: ViewGroup, width: Int? = null): CardVH {
        val v = LayoutInflater.from(p.context).inflate(R.layout.item_movie_card, p, false)
        val vh = CardVH(v)
        vh.frame.apply { outlineProvider = ViewOutlineProvider.BACKGROUND; clipToOutline = true }
        if (width != null) {
            v.layoutParams = v.layoutParams.apply { this.width = width }
            vh.frame.layoutParams = vh.frame.layoutParams.apply { this.width = width; height = width * 9 / 16 }
        }
        return vh
    }

    private fun bindCard(h: CardVH, m: Movie, row: LiveRow) {
        h.title.text = m.title
        h.meta.text = listOfNotNull(m.year?.toString(), m.summary).joinToString("  ·  ")
        h.badge.text = m.badge.orEmpty()
        h.badge.visibility = if (m.badge.isNullOrBlank()) View.GONE else View.VISIBLE
        ImageLoader.load(h.poster, m.backdrop ?: m.poster, 400, m.backdropFallback ?: m.posterFallback)
        // Xem tiếp: thanh tiến độ dưới đáy thẻ
        val p = row.progress[m.id]
        h.progress.visibility = if (p != null && p > 0.01f) View.VISIBLE else View.GONE
        if (p != null) {
            val full = h.frame.layoutParams.width
            h.fill.layoutParams = h.fill.layoutParams.apply { width = (full * p.coerceIn(0f, 1f)).toInt().coerceAtLeast(1) }
        }
        val focused = h.itemView.isFocused
        h.meta.visibility = if (focused) View.VISIBLE else View.INVISIBLE
        h.title.setTextColor(if (focused) 0xFFFFFFFF.toInt() else 0xFF8197A4.toInt())
        h.itemView.setOnLongClickListener { if (row.recent) recentActions(m) else toggleFavorite(m); true }
        h.itemView.setOnFocusChangeListener { v, has ->
            if (has) { Ui.unclip(v); MovieSession.prefetch(m) }
            val s = if (has) 1.08f else 1f
            v.pivotY = h.frame.height / 2f
            v.animate().scaleX(s).scaleY(s).setDuration(Ui.FOCUS_MS).setInterpolator(Ui.focusEase).start()
            h.title.setTextColor(if (has) 0xFFFFFFFF.toInt() else 0xFF8197A4.toInt())
            h.meta.visibility = if (has && h.meta.text.isNotEmpty()) View.VISIBLE else View.INVISIBLE
        }
        h.itemView.setOnClickListener { openDetail(m) }
    }

    /** Một danh sách dọc: [0] phần đầu, sau đó các hàng (Trang chủ) hoặc các thẻ (lưới). */
    private inner class PageAdapter : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
        private val pool = RecyclerView.RecycledViewPool()

        override fun getItemCount(): Int {
            if (empty.visibility == View.VISIBLE) return 0
            val g = grid
            return 1 + when {
                g != null -> g.items.size
                mine -> mineRows.size
                homeLoading -> SKELETON_ROWS
                else -> homeRows.size
            }
        }

        override fun getItemViewType(position: Int) = when {
            position == 0 -> T_HEADER
            grid != null -> T_CARD
            mine -> T_ROW
            homeLoading -> T_SKEL
            else -> T_ROW
        }

        override fun onCreateViewHolder(p: ViewGroup, type: Int): RecyclerView.ViewHolder = when (type) {
            T_HEADER -> HeaderVH(LayoutInflater.from(p.context).inflate(R.layout.item_movie_header, p, false))
            T_SKEL -> SkelVH(LayoutInflater.from(p.context).inflate(R.layout.item_skeleton_movie_row, p, false))
            T_ROW -> RowVH(LayoutInflater.from(p.context).inflate(R.layout.item_movie_row, p, false)).also {
                it.list.layoutManager = LinearLayoutManager(p.context, LinearLayoutManager.HORIZONTAL, false)
                it.list.setRecycledViewPool(pool)
                it.list.itemAnimator = null
            }
            else -> makeCard(p, gridCardWidth()).also {
                (it.itemView.layoutParams as ViewGroup.MarginLayoutParams).bottomMargin = dp(10)
            }
        }

        override fun onViewRecycled(h: RecyclerView.ViewHolder) { if (h is SkelVH) h.itemView.clearAnimation() }

        override fun onBindViewHolder(h: RecyclerView.ViewHolder, pos: Int) {
            when (h) {
                is HeaderVH -> bindHeader(h)
                is SkelVH -> h.itemView.startAnimation(android.view.animation.AlphaAnimation(1f, 0.35f).apply {
                    duration = 700
                    startOffset = pos * 90L
                    repeatMode = android.view.animation.Animation.REVERSE
                    repeatCount = android.view.animation.Animation.INFINITE
                })
                is RowVH -> {
                    val row = shownRows()[pos - 1]
                    h.title.text = row.title
                    h.more.visibility = if (hasMore(row)) View.VISIBLE else View.GONE
                    h.more.setOnClickListener { openRow(row) }
                    h.list.adapter = CardAdapter(row)
                }
                is CardVH -> {
                    val g = grid ?: return
                    bindCard(h, g.items[pos - 1], g)
                    // Còn chừng 3 hàng thẻ là tải trang sau, lướt tới nơi đã có sẵn
                    if (pos - 1 >= g.items.size - gridSpan() * 3) loadMore(g) { start, n -> if (grid === g) notifyItemRangeInserted(1 + start, n) }
                }
            }
        }
    }

    private fun bindHeader(h: HeaderVH) {
        header = h
        syncNav(h.nav)
        val g = grid
        // Lưới: danh sách đã có lề hai bên -> bớt lề riêng của phần đầu cho thẳng hàng với thẻ
        val rowPad = resources.getDimensionPixelSize(R.dimen.movie_row_pad)
        val inset = if (g != null) rowPad else 0
        h.navScroll.setPadding(rowPad - inset, h.navScroll.paddingTop, rowPad - inset, h.navScroll.paddingBottom)
        val gutter = resources.getDimensionPixelSize(R.dimen.movie_gutter)
        for (t in listOf(h.pageTitle, h.pageSub))
            (t.layoutParams as ViewGroup.MarginLayoutParams).marginStart = gutter - inset
        if (g == null && !mine) {
            h.pageTitle.visibility = View.GONE
            h.pageSub.visibility = View.GONE
            bindHero(h)
            return
        }
        h.hero.visibility = View.GONE
        h.pageTitle.visibility = View.VISIBLE
        h.pageTitle.text = g?.title ?: "Của tôi"
        val sub = when {
            g == null -> if (mineRows.isEmpty())
                "Chưa có phim nào · phim đang xem dở và phim đã lưu (giữ OK trên một phim hoặc bấm ＋) sẽ hiện ở đây" else ""
            gridLoading -> "Đang tải…"
            g.items.isEmpty() && g.local -> "Danh sách trống"
            g.items.isEmpty() -> "Chưa có phim nào"
            g.total != null -> String.format(java.util.Locale.US, "%,d", g.total).replace(',', '.') + " phim"
            else -> ""
        }
        h.pageSub.text = sub
        h.pageSub.visibility = if (sub.isEmpty()) View.GONE else View.VISIBLE
    }

    private class MoreVH(v: View) : RecyclerView.ViewHolder(v)

    /**
     * Thẻ của một hàng + ô "Xem tất cả" ở cuối. Hàng chỉ hiện trang đầu;
     * muốn xem thêm thì mở lưới (lưới mới tải tiếp khi lướt tới cuối).
     */
    private inner class CardAdapter(val row: LiveRow) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
        private val more = hasMore(row)

        override fun getItemCount() = row.items.size + if (more) 1 else 0
        override fun getItemViewType(pos: Int) = if (pos >= row.items.size) T_MORE else T_CARD

        override fun onCreateViewHolder(p: ViewGroup, t: Int): RecyclerView.ViewHolder =
            if (t == T_MORE) MoreVH(LayoutInflater.from(p.context).inflate(R.layout.item_more_tile, p, false)).also { Ui.focusScale(it.itemView, 1.08f) }
            else makeCard(p)

        override fun onBindViewHolder(h: RecyclerView.ViewHolder, pos: Int) {
            if (h is CardVH) bindCard(h, row.items[pos], row)
            else h.itemView.setOnClickListener { openRow(row) }
        }
    }

    companion object {
        /** Mở thẳng lưới của một khoá hàng (vd thể loại ở hàng Phim tương tự) + tiêu đề. */
        const val EXTRA_KEY = "row_key"
        const val EXTRA_TITLE = "row_title"
        private const val HOME = "#home"
        private const val MINE = "#mine"
        private const val T_HEADER = 0
        private const val T_ROW = 1
        private const val T_CARD = 2
        private const val T_SKEL = 3
        private const val T_MORE = 4
        /** Hàng của tôi có từ chừng này phim mới cần ô "Xem tất cả". */
        private const val MORE_MIN = 5
        /** Lưới không ứng với mục menu nào (vd mở từ hàng "Mới cập nhật"). */
        private const val NO_TAB = -2
        private const val SKELETON_ROWS = 3
    }
}

object MovieSession {
    /** Phim vừa bị chặn ở trang chi tiết (18+) -> trang danh sách bỏ khỏi hàng đang hiện. */
    var hiddenId: String? = null
    /** Thẻ phim vừa bấm: trang chi tiết hiện ngay tên, ảnh trong lúc tải tập. */
    var preview: Movie? = null

    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    private val token = Any()

    /** Dừng ở thẻ phim ~0,45 giây thì tải sẵn chi tiết (giống auraflix); lướt nhanh qua thì không tải. */
    fun prefetch(m: Movie) {
        main.removeCallbacksAndMessages(token)
        main.postAtTime({ CatalogSource.load(m.id) }, token, android.os.SystemClock.uptimeMillis() + 450)
    }
}
