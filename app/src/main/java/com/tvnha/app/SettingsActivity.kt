package com.tvnha.app

import android.app.Activity
import android.os.Bundle
import android.webkit.CookieManager
import android.webkit.WebStorage
import android.widget.EditText
import android.widget.Switch
import android.widget.TextView

class SettingsActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)

        // Danh sách kênh IPTV luôn hiện; phần Nâng cao (User-Agent YouTube) ẩn, bấm OK 5 lần vào dòng phiên bản để hiện
        val advanced = findViewById<android.view.View>(R.id.advanced_section)
        val addBtn = findViewById<TextView>(R.id.playlist_add)
        addBtn.setOnClickListener { editPlaylist(-1) }
        renderPlaylists()

        fitPortrait()
        bindSwitch(R.id.sw_ads, Prefs.adBlock) { Prefs.adBlock = it }
        bindSwitch(R.id.sw_shorts, Prefs.hideShorts) { Prefs.hideShorts = it }
        bindSwitch(R.id.sw_sponsor, Prefs.sponsorBlock) { Prefs.sponsorBlock = it }
        bindSwitch(R.id.sw_hq, Prefs.highQuality) { Prefs.highQuality = it }
        bindAdultSwitch()

        // Màn hình chờ: bấm để đổi thời gian chờ
        val choices = intArrayOf(0, 1, 3, 5, 10, 15, 30)
        val ssTime = findViewById<TextView>(R.id.ss_time)
        fun label(m: Int) = if (m == 0) "Màn hình chờ:   Tắt" else "Bật màn hình chờ sau:   $m phút không dùng"
        ssTime.text = label(Prefs.screensaverMinutes)
        ssTime.setOnClickListener {
            val i = choices.indexOf(Prefs.screensaverMinutes)
            Prefs.screensaverMinutes = choices[(i + 1) % choices.size]
            ssTime.text = label(Prefs.screensaverMinutes)
        }
        bindSwitch(R.id.sw_wallpaper, Prefs.wallpaper) { Prefs.wallpaper = it }
        bindSwitch(R.id.sw_weather, Prefs.weatherEnabled) { Prefs.weatherEnabled = it }
        findViewById<TextView>(R.id.ss_preview).setOnClickListener {
            startActivity(android.content.Intent(this, ScreensaverActivity::class.java))
        }

        val ua = findViewById<EditText>(R.id.ua)
        ua.setText(Prefs.ytUserAgent)
        findViewById<TextView>(R.id.ua_reset).setOnClickListener {
            Prefs.ytUserAgent = ""
            ua.setText(Prefs.ytUserAgent)
            toast("Đã khôi phục mặc định")
        }

        findViewById<TextView>(R.id.clear_yt).setOnClickListener {
            android.app.AlertDialog.Builder(this, R.style.Theme_TVNha_Dialog)
                .setTitle("Đăng xuất YouTube?")
                .setMessage("Tài khoản YouTube trên thiết bị này sẽ được đăng xuất và lịch sử xem trong app sẽ bị xoá.")
                .setPositiveButton("Đăng xuất") { _, _ ->
                    CookieManager.getInstance().removeAllCookies(null)
                    CookieManager.getInstance().flush()
                    WebStorage.getInstance().deleteAllData()
                    toast("Đã đăng xuất YouTube")
                }
                .setNegativeButton("Huỷ", null)
                .show()
        }

        findViewById<TextView>(R.id.check_update).setOnClickListener { Updater.check(this, manual = true) }

        @Suppress("DEPRECATION")
        val ver = packageManager.getPackageInfo(packageName, 0).versionName
        val version = findViewById<TextView>(R.id.version)
        version.text = "TV Nhà · phiên bản $ver"
        var taps = 0
        version.setOnClickListener {
            if (advanced.visibility == android.view.View.VISIBLE) return@setOnClickListener
            if (++taps >= 5) {
                taps = 0
                advanced.visibility = android.view.View.VISIBLE
                val ua = findViewById<EditText>(R.id.ua)
                ua.requestFocus()
                ua.post { findViewById<android.widget.ScrollView>(R.id.root).smoothScrollTo(0, advanced.top) }
            }
        }
        // Mở Cài đặt: focus vào danh sách kênh đầu tiên (chưa có thì nút Thêm)
        val firstRow = findViewById<android.widget.LinearLayout>(R.id.playlist_list).getChildAt(0)
        if (firstRow != null && firstRow.isFocusable) firstRow.requestFocus() else addBtn.requestFocus()
    }

    /** Màn dọc (điện thoại): lề hẹp lại, ô nhập giãn hết chiều ngang. */
    private fun fitPortrait() {
        if (!Device.isPortrait(this)) return
        val d = resources.displayMetrics.density
        val pad = (20 * d).toInt()
        findViewById<android.view.View>(R.id.content).setPadding(pad, (28 * d).toInt(), pad, (32 * d).toInt())
        for (id in intArrayOf(R.id.ua, R.id.iptv_section, R.id.advanced_section, R.id.playlist_list)) {
            val v = findViewById<android.view.View>(id)
            v.layoutParams = v.layoutParams.apply { width = android.view.ViewGroup.LayoutParams.MATCH_PARENT }
        }
    }

    override fun onPause() {
        super.onPause()
        val ua = findViewById<EditText>(R.id.ua).text.toString().trim()
        Prefs.ytUserAgent = if (ua == Prefs.DEFAULT_YT_UA) "" else ua
    }

    // ---------- Danh sách kênh IPTV ----------

    /** Vẽ lại các hàng danh sách kênh; danh sách đang dùng có dấu ✓. */
    private fun renderPlaylists() {
        val box = findViewById<android.widget.LinearLayout>(R.id.playlist_list)
        box.removeAllViews()
        val lists = Prefs.playlists
        val active = Prefs.activeEntry
        lists.forEachIndexed { i, p ->
            val row = layoutInflater.inflate(R.layout.item_setting_row, box, false) as TextView
            row.text = if (p == active) "✓  ${p.name}" else "     ${p.name}"
            row.setOnClickListener { playlistActions(i) }
            box.addView(row)
        }
        if (lists.isEmpty()) {
            val hint = layoutInflater.inflate(R.layout.item_setting_row, box, false) as TextView
            hint.text = "Chưa có danh sách nào"
            hint.isFocusable = false
            hint.setTextColor(0xFF8A8A8E.toInt())
            box.addView(hint)
        }
    }

    private fun playlistActions(i: Int) {
        val p = Prefs.playlists.getOrNull(i) ?: return
        val isActive = p == Prefs.activeEntry
        val items = if (isActive) arrayOf("Sửa tên / đường link", "Xoá") else arrayOf("Dùng danh sách này", "Sửa tên / đường link", "Xoá")
        android.app.AlertDialog.Builder(this, R.style.Theme_TVNha_Dialog)
            .setTitle(p.name)
            .setItems(items) { _, which ->
                when (items[which]) {
                    "Dùng danh sách này" -> {
                        Prefs.activePlaylist = i
                        PlaylistRepo.invalidate()
                        renderPlaylists()
                        toast("Đang dùng: ${p.name}")
                    }
                    "Sửa tên / đường link" -> editPlaylist(i)
                    "Xoá" -> confirmDelete(i)
                }
            }
            .setNegativeButton("Huỷ", null)
            .show()
    }

    private fun confirmDelete(i: Int) = PlaylistDialogs.delete(this, i) { renderPlaylists() }

    /** Thêm (i = -1) hoặc sửa danh sách kênh. */
    private fun editPlaylist(i: Int) = PlaylistDialogs.edit(this, i) {
        renderPlaylists()
        toast("Đã lưu")
    }

    /** "Ẩn phim 18+": bật thoải mái, muốn tắt phải nhập (hoặc đặt) mã PIN. */
    private fun bindAdultSwitch() {
        val sw = findViewById<Switch>(R.id.sw_adult)
        sw.isChecked = Prefs.hideAdult
        var busy = false
        sw.setOnCheckedChangeListener { _, on ->
            if (busy) return@setOnCheckedChangeListener
            if (on) { Prefs.hideAdult = true; return@setOnCheckedChangeListener }
            // Giữ nguyên trạng thái bật cho tới khi nhập đúng PIN
            busy = true; sw.isChecked = true; busy = false
            AdultPin.request(this) { ok ->
                if (ok) { Prefs.hideAdult = false; busy = true; sw.isChecked = false; busy = false }
            }
        }
    }

    private fun bindSwitch(id: Int, value: Boolean, set: (Boolean) -> Unit) {
        val s = findViewById<Switch>(id)
        s.isChecked = value
        s.setOnCheckedChangeListener { _, v -> set(v) }
    }

    private fun toast(m: String) = Ui.toast(this, m)
}
