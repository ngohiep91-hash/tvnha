package com.tvnha.app

import android.app.Activity
import android.os.Bundle
import android.webkit.CookieManager
import android.webkit.WebStorage
import android.widget.EditText
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast

class SettingsActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)

        val url = findViewById<EditText>(R.id.url)
        url.setText(Prefs.playlistUrl)
        val movieUrl = findViewById<EditText>(R.id.movie_url)
        movieUrl.setText(Prefs.movieCatalogUrl)
        if (!Features.MOVIES) {
            movieUrl.visibility = android.view.View.GONE
            findViewById<android.view.View>(R.id.movie_section_title).visibility = android.view.View.GONE
        }
        // Phần playlist ẩn khi đã có link; bấm OK 5 lần vào dòng phiên bản để hiện lại
        val iptvSection = findViewById<android.view.View>(R.id.iptv_section)
        if (Prefs.playlistUrl.isBlank() || (Features.MOVIES && Prefs.movieCatalogUrl.isBlank())) iptvSection.visibility = android.view.View.VISIBLE
        findViewById<TextView>(R.id.save).setOnClickListener {
            Prefs.playlistUrl = url.text.toString().trim()
            Prefs.movieCatalogUrl = movieUrl.text.toString().trim()
            PlaylistRepo.invalidate()
            toast("Đã lưu")
            if (Prefs.playlistUrl.isNotBlank() && (!Features.MOVIES || Prefs.movieCatalogUrl.isNotBlank())) {
                iptvSection.visibility = android.view.View.GONE
                findViewById<Switch>(R.id.sw_ads).requestFocus()
            }
        }

        fitPortrait()
        bindSwitch(R.id.sw_ads, Prefs.adBlock) { Prefs.adBlock = it }
        bindSwitch(R.id.sw_shorts, Prefs.hideShorts) { Prefs.hideShorts = it }
        bindSwitch(R.id.sw_sponsor, Prefs.sponsorBlock) { Prefs.sponsorBlock = it }
        bindSwitch(R.id.sw_hq, Prefs.highQuality) { Prefs.highQuality = it }

        val ua = findViewById<EditText>(R.id.ua)
        ua.setText(Prefs.ytUserAgent)
        findViewById<TextView>(R.id.ua_reset).setOnClickListener {
            Prefs.ytUserAgent = ""
            ua.setText(Prefs.ytUserAgent)
            toast("Đã khôi phục User-Agent")
        }

        findViewById<TextView>(R.id.clear_yt).setOnClickListener {
            CookieManager.getInstance().removeAllCookies(null)
            CookieManager.getInstance().flush()
            WebStorage.getInstance().deleteAllData()
            toast("Đã xoá dữ liệu YouTube")
        }

        @Suppress("DEPRECATION")
        val ver = packageManager.getPackageInfo(packageName, 0).versionName
        val version = findViewById<TextView>(R.id.version)
        version.text = "TV Nhà $ver · app cá nhân"
        var taps = 0
        version.setOnClickListener {
            if (iptvSection.visibility == android.view.View.VISIBLE) return@setOnClickListener
            if (++taps >= 5) {
                taps = 0
                iptvSection.visibility = android.view.View.VISIBLE
                url.requestFocus()
                findViewById<android.widget.ScrollView>(R.id.root).smoothScrollTo(0, 0)
            }
        }
        if (iptvSection.visibility == android.view.View.VISIBLE) url.requestFocus()
        else findViewById<Switch>(R.id.sw_ads).requestFocus()
    }

    /** Màn dọc (điện thoại): lề hẹp lại, ô nhập giãn hết chiều ngang. */
    private fun fitPortrait() {
        if (!Device.isPortrait(this)) return
        val d = resources.displayMetrics.density
        val pad = (20 * d).toInt()
        findViewById<android.view.View>(R.id.content).setPadding(pad, (28 * d).toInt(), pad, (32 * d).toInt())
        // Ô playlist + nút Lưu: ô co giãn, nút giữ nguyên
        findViewById<EditText>(R.id.url).layoutParams = android.widget.LinearLayout.LayoutParams(0,
            android.view.ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        for (id in intArrayOf(R.id.movie_url, R.id.ua, R.id.iptv_section)) {
            val v = findViewById<android.view.View>(id)
            v.layoutParams = v.layoutParams.apply { width = android.view.ViewGroup.LayoutParams.MATCH_PARENT }
        }
        (findViewById<android.view.View>(R.id.url).parent as android.view.View).let { row ->
            row.layoutParams = row.layoutParams.apply { width = android.view.ViewGroup.LayoutParams.MATCH_PARENT }
        }
    }

    override fun onPause() {
        super.onPause()
        val ua = findViewById<EditText>(R.id.ua).text.toString().trim()
        Prefs.ytUserAgent = if (ua == Prefs.DEFAULT_YT_UA) "" else ua
        val url = findViewById<EditText>(R.id.url).text.toString().trim()
        if (url != Prefs.playlistUrl) { Prefs.playlistUrl = url; PlaylistRepo.invalidate() }
        Prefs.movieCatalogUrl = findViewById<EditText>(R.id.movie_url).text.toString().trim()
    }

    private fun bindSwitch(id: Int, value: Boolean, set: (Boolean) -> Unit) {
        val s = findViewById<Switch>(id)
        s.isChecked = value
        s.setOnCheckedChangeListener { _, v -> set(v) }
    }

    private fun toast(m: String) = Toast.makeText(this, m, Toast.LENGTH_SHORT).show()
}
