package com.tvnha.app

import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView

object PlaySession {
    var list: List<Channel> = emptyList()
    var index = 0
    /** true = đang xem phim (danh sách là các tập), false = kênh IPTV. */
    var movie = false
    /** Đang xem YouTube bằng trình phát của app (danh sách = video đang xem + gợi ý); kèm movie = true. */
    var youtube = false
    /** Đang nghe nhạc / radio: chỉ tiếng, có màn đang phát riêng; kèm youtube = true. */
    var music = false
    /** Khi xem phim: mã phim, các nguồn phát và nguồn đang dùng (để gợi ý đổi nguồn khi lỗi). */
    var movieId: String? = null
    var movieTitle: String = ""
    var servers: List<EpisodeServer> = emptyList()
    var server = 0
    /** Mã IMDb + mùa của phim đang xem (tìm phụ đề); null = không rõ. */
    var imdb: String? = null
    var season: Int? = null
    /** Kênh IPTV: tên nhóm kênh đang xem (tiêu đề bảng danh sách kênh trong trình phát). */
    var listName: String = ""

    /** Phát phim theo nguồn [i], bắt đầu ở tập [index]. */
    fun useServer(i: Int, index: Int) {
        val s = servers[i]
        server = i
        movie = true
        youtube = false
        music = false
        list = s.episodes.map {
            Channel(name = if (s.episodes.size > 1) "$movieTitle · ${it.name}" else movieTitle,
                url = it.url, logo = null, group = "", referer = it.referer, userAgent = it.userAgent)
        }
        this.index = index.coerceIn(0, (list.size - 1).coerceAtLeast(0))
    }

    /** Nguồn đang dùng là trình phát web (BingeAPI)? */
    fun isWebServer(i: Int = server) = servers.getOrNull(i)?.episodes?.firstOrNull()?.type == EpType.WEB
}

class IptvActivity : TvActivity() {
    private val idle = IdleTimer(this)

    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean { idle.reset(); return super.dispatchKeyEvent(event) }
    override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean { idle.reset(); return super.dispatchTouchEvent(ev) }
    override fun onPause() { super.onPause(); idle.stop(); handler.removeCallbacks(epgTick) }

    private class Group(val name: String, val items: List<Channel>)

    private lateinit var groupsRv: RecyclerView
    private lateinit var channelsRv: RecyclerView
    private lateinit var status: TextView
    private lateinit var title: TextView
    private lateinit var loading: View
    private lateinit var empty: View
    private lateinit var emptyText: TextView

    private var all: List<Channel> = emptyList()
    /** Cả danh sách như tải về (gồm kênh đã ẩn vì không xem được). */
    private var raw: List<Channel> = emptyList()
    /** Giờ cập nhật ghi trong danh sách (nếu có). */
    private var updated: String? = null
    private var groups: List<Group> = emptyList()
    private var selected = 0
    private var loadedUrl: String? = null
    private val handler = Handler(Looper.getMainLooper())
    private var isTv = true
    /** Vừa mở trình phát từ màn này: lúc quay lại thì chọn đúng kênh đã xem (có thể đã đổi trong lúc xem). */
    private var fromPlayer = false

    /** Mỗi 30 giây cập nhật chương trình đang phát + thanh tiến độ trên các hàng kênh. */
    private val epgTick = object : Runnable {
        override fun run() {
            refreshEpg()
            handler.postDelayed(this, 30_000)
        }
    }

    private companion object {
        const val EPG = "epg"
        const val RECENT = "Xem gần đây"
        const val ALL = "Tất cả"
    }

    /** Dừng ở một nhóm chừng 0,2 giây mới mở nhóm đó (lướt nhanh qua thì thôi). */
    private var hovered = 0
    private val openHovered = Runnable { if (hovered != selected) selectGroup(hovered) }

    private val groupAdapter = GroupAdapter()
    private val channelAdapter = ChannelAdapter()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_iptv)
        groupsRv = findViewById(R.id.groups)
        channelsRv = findViewById(R.id.channels)
        status = findViewById(R.id.status)
        title = findViewById(R.id.group_title)
        loading = findViewById(R.id.loading)
        empty = findViewById(R.id.empty)
        emptyText = findViewById(R.id.empty_text)

        isTv = Device.isTv(this)
        if (!isTv) findViewById<TextView>(R.id.hint)?.text = "Chạm để xem · Chạm ☆ để lưu vào Yêu thích"
        val portrait = Device.isPortrait(this)
        // Màn dọc (điện thoại): nhóm kênh là thanh trượt ngang, kênh xếp 1 cột
        groupsRv.layoutManager = if (portrait) LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false) else LinearLayoutManager(this)
        groupsRv.adapter = groupAdapter
        channelsRv.layoutManager = GridLayoutManager(this, if (portrait) 1 else 2)
        channelsRv.adapter = channelAdapter

        findViewById<View>(R.id.btn_reload).apply { setOnClickListener { load(force = true) }; Ui.focusScale(this) }
        findViewById<View>(R.id.btn_switch).apply { setOnClickListener { choosePlaylist() }; Ui.focusScale(this) }
        // Nút ở màn trống: chưa có danh sách -> thêm link; danh sách lỗi -> đổi / thêm danh sách
        findViewById<View>(R.id.btn_settings).setOnClickListener {
            if (Prefs.playlists.isEmpty()) PlaylistDialogs.edit(this, -1) { usePlaylist(it) } else choosePlaylist()
        }
    }

    override fun onResume() {
        super.onResume()
        idle.start()
        if (loadedUrl != Prefs.activeEntry?.url || PlaylistRepo.isStale()) load(force = false)
        else {
            channelAdapter.notifyDataSetChanged()
            // Dựng lại nhóm: kênh vừa xem lên đầu "Xem gần đây"
            if (fromPlayer) { buildGroups(focus = false); focusPlayed() }
        }
        fromPlayer = false
        handler.removeCallbacks(epgTick)
        handler.postDelayed(epgTick, 30_000)
    }

    /** Quay lại từ trình phát: cuộn tới và chọn kênh vừa xem (nếu vẫn trong nhóm đang mở). */
    private fun focusPlayed() {
        val list = current()
        val ch = PlaySession.list.getOrNull(PlaySession.index) ?: return
        val i = list.indexOfFirst { it.url == ch.url }.takeIf { it >= 0 } ?: return
        channelsRv.scrollToPosition(i)
        channelsRv.post { channelsRv.findViewHolderForAdapterPosition(i)?.itemView?.requestFocus() }
    }

    /** Chỉ vẽ lại phần lịch phát sóng / giờ trận đấu (không làm mất ô đang chọn). */
    private fun refreshEpg() {
        if (channelsRv.adapter === channelAdapter) channelAdapter.notifyItemRangeChanged(0, channelAdapter.itemCount, EPG)
    }

    private fun load(force: Boolean) {
        val url = Prefs.activeEntry?.url.orEmpty()
        loadedUrl = url
        if (url.isBlank()) {
            showEmpty("Chưa có danh sách kênh.\nThêm đường link danh sách kênh (M3U) để bắt đầu xem.", withSettings = true)
            status.text = ""
            return
        }
        empty.visibility = View.GONE
        status.text = "Đang tải danh sách kênh…"
        showSkeleton(true)
        PlaylistRepo.load(this, url, force) { r ->
            if (isFinishing) return@load
            showSkeleton(false)
            raw = r.channels.filter { M3uParser.updatedAt(it) == null }
            updated = r.channels.firstNotNullOfOrNull(M3uParser::updatedAt)
            // Tải lại: thử lại cả các kênh đã ẩn
            if (force) DeadChannels.clear(raw)
            all = raw.filterNot { DeadChannels.isDead(it) }
            status.text = statusText(r)
            if (all.isEmpty()) {
                showEmpty(if (r.error != null) "Không tải được danh sách kênh.\nKiểm tra kết nối mạng, hoặc đổi sang danh sách khác." else "Danh sách kênh đang trống.", withSettings = true)
                groups = emptyList(); groupAdapter.notifyDataSetChanged(); channelAdapter.notifyDataSetChanged()
                return@load
            }
            buildGroups()
            if (force) Ui.toast(this, "Đã cập nhật danh sách kênh")
            // Thử từng kênh ở nền; kênh không phản hồi thì ẩn (cập nhật danh sách, không đổi chỗ đang chọn)
            DeadChannels.probe(raw) {
                if (isFinishing || loadedUrl != url) return@probe
                all = raw.filterNot { DeadChannels.isDead(it) }
                status.text = statusText(r)
                rebuildKeepingFocus()
            }
            // Lịch phát sóng: hiện bản đã lưu ngay, tải bản mới ở nền
            Epg.load(this, r.epgUrl, all) { if (!isFinishing) refreshEpg() }
        }
    }

    private val groupSkeleton = SkeletonAdapter(R.layout.item_skeleton_group, 9)
    private val channelSkeleton = SkeletonAdapter(R.layout.item_skeleton_channel, 10)

    /** Hiện khung chờ (skeleton) thay cho danh sách thật trong lúc tải playlist. */
    private fun showSkeleton(on: Boolean) {
        loading.visibility = View.GONE
        if (on) {
            title.text = " "
            groupsRv.adapter = groupSkeleton
            channelsRv.adapter = channelSkeleton
        } else {
            if (groupsRv.adapter !== groupAdapter) groupsRv.adapter = groupAdapter
            if (channelsRv.adapter !== channelAdapter) {
                channelsRv.adapter = channelAdapter
                channelsRv.alpha = 0f
                channelsRv.animate().alpha(1f).setDuration(220).start()
            }
        }
    }

    private fun statusText(r: PlaylistRepo.Result): String {
        val hidden = raw.size - all.size
        return when {
            r.error != null && r.fromCache -> "Không có mạng · đang hiện danh sách đã lưu"
            r.error != null -> "Không cập nhật được danh sách kênh"
            else -> listOfNotNull(
                Prefs.activeEntry?.name?.takeIf { Prefs.playlists.size > 1 },
                "${all.size} kênh",
                if (hidden > 0) "đã ẩn $hidden kênh không xem được" else null,
                updated?.let { "cập nhật $it" },
            ).joinToString(" · ")
        }
    }

    private fun buildGroups(focus: Boolean = true) {
        val favs = Prefs.favorites
        val out = ArrayList<Group>()
        val now = System.currentTimeMillis()
        val byUrl = all.associateBy { it.url }
        val recent = Prefs.recentChannels.mapNotNull { byUrl[it] }.filter { it.match?.ended(now) != true }.take(12)
        if (recent.isNotEmpty()) out.add(Group(RECENT, recent))
        val favList = Match.sort(all.filter { it.url in favs }, now)
        if (favList.isNotEmpty()) out.add(Group("★ Yêu thích", favList))
        out.add(Group(ALL, Match.sort(all, now)))
        all.groupBy { it.group.ifBlank { "Khác" } }.forEach { (k, v) -> out.add(Group(k, Match.sort(v, now))) }
        val prevName = groups.getOrNull(selected)?.name
        groups = out
        selected = out.indexOfFirst { it.name == prevName }.takeIf { it >= 0 } ?: if (recent.isNotEmpty()) 0 else out.indexOfFirst { it.name == ALL }
        groupAdapter.notifyDataSetChanged()
        if (!focus) { title.text = groups.getOrNull(selected)?.name.orEmpty(); channelAdapter.notifyDataSetChanged(); return }
        selectGroup(selected)
        // Vừa mở IPTV: chọn sẵn kênh xem gần nhất, bấm OK là xem tiếp
        if (prevName == null && recent.isNotEmpty() && isTv) focusAt(channelsRv, 0)
        else groupsRv.post { groupsRv.findViewHolderForAdapterPosition(selected)?.itemView?.requestFocus() }
    }

    /** Danh sách vừa đổi có thể chưa dựng xong hàng nào: thử lại vài lần. */
    private fun focusAt(rv: RecyclerView, pos: Int, tries: Int = 10) {
        rv.postDelayed({
            val v = rv.findViewHolderForAdapterPosition(pos)?.itemView
            if (v != null && v.requestFocus()) { handler.removeCallbacks(openHovered); return@postDelayed }
            if (v == null) rv.scrollToPosition(pos)
            if (tries > 0) focusAt(rv, pos, tries - 1)
        }, 30)
    }

    /** Ẩn kênh hỏng ở nền: vẽ lại danh sách nhưng giữ đúng kênh / nhóm đang chọn. */
    private fun rebuildKeepingFocus() {
        val chPos = channelsRv.focusedChild?.let(channelsRv::getChildAdapterPosition) ?: -1
        val ch = current().getOrNull(chPos)
        val group = groupsRv.focusedChild?.let(groupsRv::getChildAdapterPosition)?.let(groups::getOrNull)?.name
        buildGroups(focus = false)
        if (ch != null && current().isNotEmpty()) {
            // Chính kênh đang chọn bị ẩn thì chọn kênh thế chỗ nó
            focusAt(channelsRv, current().indexOfFirst { it.url == ch.url }.takeIf { it >= 0 } ?: chPos.coerceAtMost(current().size - 1))
        } else if (group != null) focusAt(groupsRv, groups.indexOfFirst { it.name == group }.coerceAtLeast(0))
    }

    private fun selectGroup(i: Int) {
        val old = selected
        selected = i
        groupAdapter.notifyItemChanged(old)
        groupAdapter.notifyItemChanged(i)
        val g = groups.getOrNull(i) ?: return
        title.text = g.name
        empty.visibility = View.GONE
        channelAdapter.notifyDataSetChanged()
        channelsRv.scrollToPosition(0)
    }

    /** Chọn danh sách kênh; dòng cuối để thêm link IPTV mới. */
    private fun choosePlaylist() {
        val lists = Prefs.playlists
        val current = lists.indexOf(Prefs.activeEntry)
        val items = lists.map { it.name } + "＋  Thêm link IPTV mới…"
        val dlg = android.app.AlertDialog.Builder(this, R.style.Theme_TVNha_Dialog_Prime)
            .setTitle(if (isTv) "Danh sách kênh  ·  giữ OK để sửa / xoá" else "Danh sách kênh  ·  giữ để sửa / xoá")
            .setSingleChoiceItems(items.toTypedArray(), current) { d, which ->
                d.dismiss()
                when {
                    which == lists.size -> PlaylistDialogs.edit(this, -1) { idx -> usePlaylist(idx) }
                    which != current -> usePlaylist(which)
                }
            }
            .setNegativeButton("Huỷ", null)
            .show()
        // Giữ OK (tivi) / giữ ngón tay (điện thoại) vào một danh sách -> Sửa / Xoá
        dlg.listView.setOnItemLongClickListener { _, _, pos, _ ->
            if (pos >= lists.size) return@setOnItemLongClickListener false
            dlg.dismiss()
            PlaylistDialogs.manage(this, pos) { activeChanged ->
                if (activeChanged || Prefs.playlists.isEmpty()) usePlaylist(Prefs.activePlaylist)
            }
            true
        }
    }

    private fun usePlaylist(i: Int) {
        Prefs.activePlaylist = i
        groups = emptyList()
        selected = 0
        load(force = false)
    }

    private fun showEmpty(msg: String, withSettings: Boolean) {
        showSkeleton(false)
        empty.visibility = View.VISIBLE
        emptyText.text = msg
        findViewById<TextView>(R.id.btn_settings).text = if (Prefs.playlists.isEmpty()) "＋  Thêm danh sách kênh" else "Đổi danh sách kênh"
        findViewById<View>(R.id.btn_settings).visibility = if (withSettings) View.VISIBLE else View.GONE
        if (withSettings) findViewById<View>(R.id.btn_settings).requestFocus()
    }

    private fun current(): List<Channel> = groups.getOrNull(selected)?.items ?: emptyList()

    private fun toggleFav(ch: Channel) {
        val favs = Prefs.favorites.toMutableSet()
        val added = favs.add(ch.url)
        if (!added) favs.remove(ch.url)
        Prefs.favorites = favs
        Ui.toast(this, if (added) "Đã thêm vào Yêu thích" else "Đã bỏ khỏi Yêu thích")
        val scroll = channelsRv.layoutManager?.onSaveInstanceState()
        buildGroups()
        if (!isTv) channelsRv.layoutManager?.onRestoreInstanceState(scroll)
    }

    private inner class GroupAdapter : RecyclerView.Adapter<GroupAdapter.VH>() {
        inner class VH(v: View) : RecyclerView.ViewHolder(v) {
            val name: TextView = v.findViewById(R.id.name)
            val count: TextView = v.findViewById(R.id.count)
        }

        override fun onCreateViewHolder(p: ViewGroup, t: Int) =
            VH(LayoutInflater.from(p.context).inflate(R.layout.item_group, p, false))

        override fun getItemCount() = groups.size

        override fun onBindViewHolder(h: VH, pos: Int) {
            val g = groups[pos]
            h.name.text = g.name
            h.count.text = g.items.size.toString()
            h.itemView.isSelected = pos == selected
            h.itemView.setOnFocusChangeListener { _, has ->
                if (has) {
                    handler.removeCallbacks(openHovered)
                    hovered = h.bindingAdapterPosition.takeIf { it != RecyclerView.NO_POSITION } ?: return@setOnFocusChangeListener
                    handler.postDelayed(openHovered, 180)
                }
            }
            h.itemView.setOnClickListener {
                val p = h.bindingAdapterPosition
                if (p != selected) selectGroup(p)
                channelsRv.post { channelsRv.getChildAt(0)?.requestFocus() }
            }
        }
    }

    private inner class ChannelAdapter : RecyclerView.Adapter<ChannelAdapter.VH>() {
        inner class VH(v: View) : RecyclerView.ViewHolder(v) {
            val logo: ImageView = v.findViewById(R.id.logo)
            val name: TextView = v.findViewById(R.id.name)
            val away: TextView = v.findViewById(R.id.away)
            val fav: TextView = v.findViewById(R.id.fav)
            val now: TextView = v.findViewById(R.id.now)
            val next: TextView = v.findViewById(R.id.next)
            val progress: android.widget.ProgressBar = v.findViewById(R.id.progress)
        }

        override fun onCreateViewHolder(p: ViewGroup, t: Int): VH {
            val v = LayoutInflater.from(p.context).inflate(R.layout.item_channel, p, false)
            Ui.focusScale(v, 1.03f)
            return VH(v)
        }

        override fun getItemCount() = current().size

        override fun onBindViewHolder(h: VH, pos: Int, payloads: MutableList<Any>) {
            if (payloads.isNotEmpty() && payloads.all { it == EPG }) bindEpg(h, current().getOrNull(pos) ?: return)
            else onBindViewHolder(h, pos)
        }

        /** Chương trình đang phát (tên · còn bao lâu), thanh tiến độ và chương trình kế tiếp. */
        private fun bindEpg(h: VH, ch: Channel) {
            val t = System.currentTimeMillis()
            ch.match?.let { m ->
                h.name.maxLines = 1
                h.now.text = m.whenText(t)
                h.now.visibility = View.VISIBLE
                h.progress.visibility = View.GONE
                h.next.visibility = View.GONE
                return
            }
            val now = Epg.now(ch, t)
            val next = Epg.next(ch, t)
            h.name.maxLines = if (now == null) 2 else 1
            if (now == null) {
                h.now.visibility = View.GONE
                h.progress.visibility = View.GONE
            } else {
                h.now.text = "${now.title}  ·  ${Epg.left(now, t)}"
                h.now.visibility = View.VISIBLE
                h.progress.progress = Epg.progress(now, t)
                h.progress.visibility = View.VISIBLE
            }
            if (next == null) h.next.visibility = View.GONE
            else {
                h.next.text = "Tiếp theo ${Epg.hhmm(next.start)}  ·  ${next.title}"
                h.next.visibility = View.VISIBLE
            }
        }

        override fun onBindViewHolder(h: VH, pos: Int) {
            val ch = current()[pos]
            // Trận đấu: mỗi đội một dòng, logo hẹp lại nhường chỗ cho tên đội
            val m = ch.match
            h.name.text = m?.home ?: ch.name
            h.away.text = m?.away
            h.away.visibility = if (m != null) View.VISIBLE else View.GONE
            (h.logo.parent as View).let { it.layoutParams = it.layoutParams.apply { width = ((if (m != null) 64 else 104) * resources.displayMetrics.density).toInt() } }
            bindEpg(h, ch)
            val fav = ch.url in Prefs.favorites
            if (isTv) {
                h.fav.visibility = if (fav) View.VISIBLE else View.GONE
            } else {
                // Màn cảm ứng: luôn có nút ☆/★ để lưu Yêu thích
                h.fav.visibility = View.VISIBLE
                h.fav.text = if (fav) "★" else "☆"
                h.fav.setTextColor(if (fav) 0xFF00A8E1.toInt() else 0xFF8197A4.toInt())
                h.fav.textSize = 22f
                val pad = (10 * resources.displayMetrics.density).toInt()
                h.fav.setPadding(pad, pad, pad, pad)
                h.fav.setOnClickListener { toggleFav(current()[h.bindingAdapterPosition]) }
            }
            ImageLoader.load(h.logo, ch.logo)
            h.itemView.setOnClickListener {
                PlaySession.list = current()
                PlaySession.index = h.bindingAdapterPosition
                PlaySession.movie = false
                PlaySession.youtube = false
                PlaySession.music = false
                PlaySession.listName = groups.getOrNull(selected)?.name.orEmpty()
                fromPlayer = true
                startActivity(Intent(this@IptvActivity, PlayerActivity::class.java))
            }
            h.itemView.setOnLongClickListener {
                toggleFav(current()[h.bindingAdapterPosition]); true
            }
        }
    }
}
