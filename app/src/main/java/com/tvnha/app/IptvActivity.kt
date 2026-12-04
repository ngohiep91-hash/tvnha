package com.tvnha.app

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView

object PlaySession {
    var list: List<Channel> = emptyList()
    var index = 0
}

class IptvActivity : Activity() {
    private class Group(val name: String, val items: List<Channel>)

    private lateinit var groupsRv: RecyclerView
    private lateinit var channelsRv: RecyclerView
    private lateinit var status: TextView
    private lateinit var title: TextView
    private lateinit var loading: View
    private lateinit var empty: View
    private lateinit var emptyText: TextView

    private var all: List<Channel> = emptyList()
    private var groups: List<Group> = emptyList()
    private var selected = 0
    private var loadedUrl: String? = null
    private val handler = Handler(Looper.getMainLooper())
    private var isTv = true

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
        val portrait = Device.isPortrait(this)
        // Màn dọc (điện thoại): nhóm kênh là thanh trượt ngang, kênh xếp 1 cột
        groupsRv.layoutManager = if (portrait) LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false) else LinearLayoutManager(this)
        groupsRv.adapter = groupAdapter
        channelsRv.layoutManager = GridLayoutManager(this, if (portrait) 1 else 2)
        channelsRv.adapter = channelAdapter

        findViewById<View>(R.id.btn_reload).setOnClickListener { load(force = true) }
        findViewById<View>(R.id.btn_settings).setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }
    }

    override fun onResume() {
        super.onResume()
        if (loadedUrl != Prefs.playlistUrl || PlaylistRepo.isStale()) load(force = false)
        else channelAdapter.notifyDataSetChanged()
    }

    private fun load(force: Boolean) {
        val url = Prefs.playlistUrl
        loadedUrl = url
        if (url.isBlank()) {
            showEmpty("Chưa có playlist.\nVào Cài đặt để dán link M3U của bạn.", withSettings = true)
            status.text = ""
            return
        }
        empty.visibility = View.GONE
        status.text = "Đang tải…"
        showSkeleton(true)
        PlaylistRepo.load(this, url, force) { r ->
            if (isFinishing) return@load
            showSkeleton(false)
            all = r.channels
            status.text = when {
                r.error != null && r.fromCache -> "Lỗi mạng · đang dùng bản đã lưu"
                r.error != null -> "Lỗi: ${r.error}"
                else -> "${all.size} kênh"
            }
            if (all.isEmpty()) {
                showEmpty(if (r.error != null) "Không tải được playlist.\n${r.error}" else "Playlist trống.", withSettings = true)
                groups = emptyList(); groupAdapter.notifyDataSetChanged(); channelAdapter.notifyDataSetChanged()
                return@load
            }
            buildGroups()
            if (force) Toast.makeText(this, "Đã làm mới", Toast.LENGTH_SHORT).show()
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

    private fun buildGroups() {
        val favs = Prefs.favorites
        val out = ArrayList<Group>()
        val favList = all.filter { it.url in favs }
        if (favList.isNotEmpty()) out.add(Group("★ Yêu thích", favList))
        out.add(Group("Tất cả", all))
        all.groupBy { it.group.ifBlank { "Khác" } }.forEach { (k, v) -> out.add(Group(k, v)) }
        val prevName = groups.getOrNull(selected)?.name
        groups = out
        selected = out.indexOfFirst { it.name == prevName }.takeIf { it >= 0 } ?: if (favList.isNotEmpty()) 1 else 0
        groupAdapter.notifyDataSetChanged()
        selectGroup(selected)
        groupsRv.post { groupsRv.findViewHolderForAdapterPosition(selected)?.itemView?.requestFocus() }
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

    private fun showEmpty(msg: String, withSettings: Boolean) {
        showSkeleton(false)
        empty.visibility = View.VISIBLE
        emptyText.text = msg
        findViewById<View>(R.id.btn_settings).visibility = if (withSettings) View.VISIBLE else View.GONE
        if (withSettings) findViewById<View>(R.id.btn_settings).requestFocus()
    }

    private fun current(): List<Channel> = groups.getOrNull(selected)?.items ?: emptyList()

    private fun toggleFav(ch: Channel) {
        val favs = Prefs.favorites.toMutableSet()
        val added = favs.add(ch.url)
        if (!added) favs.remove(ch.url)
        Prefs.favorites = favs
        Toast.makeText(this, if (added) "Đã thêm vào Yêu thích" else "Đã bỏ khỏi Yêu thích", Toast.LENGTH_SHORT).show()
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
                    handler.removeCallbacksAndMessages(null)
                    handler.postDelayed({
                        val p = h.bindingAdapterPosition
                        if (p != RecyclerView.NO_POSITION && p != selected) selectGroup(p)
                    }, 180)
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
            val fav: TextView = v.findViewById(R.id.fav)
        }

        override fun onCreateViewHolder(p: ViewGroup, t: Int): VH {
            val v = LayoutInflater.from(p.context).inflate(R.layout.item_channel, p, false)
            Ui.focusScale(v, 1.03f)
            return VH(v)
        }

        override fun getItemCount() = current().size

        override fun onBindViewHolder(h: VH, pos: Int) {
            val ch = current()[pos]
            h.name.text = ch.name
            val fav = ch.url in Prefs.favorites
            if (isTv) {
                h.fav.visibility = if (fav) View.VISIBLE else View.GONE
            } else {
                // Màn cảm ứng: luôn có nút ☆/★ để lưu Yêu thích
                h.fav.visibility = View.VISIBLE
                h.fav.text = if (fav) "★" else "☆"
                h.fav.setTextColor(if (fav) 0xFFFF3B30.toInt() else 0xFF8A8A8E.toInt())
                h.fav.textSize = 22f
                val pad = (10 * resources.displayMetrics.density).toInt()
                h.fav.setPadding(pad, pad, pad, pad)
                h.fav.setOnClickListener { toggleFav(current()[h.bindingAdapterPosition]) }
            }
            ImageLoader.load(h.logo, ch.logo)
            h.itemView.setOnClickListener {
                PlaySession.list = current()
                PlaySession.index = h.bindingAdapterPosition
                startActivity(Intent(this@IptvActivity, PlayerActivity::class.java))
            }
            h.itemView.setOnLongClickListener {
                toggleFav(current()[h.bindingAdapterPosition]); true
            }
        }
    }
}
