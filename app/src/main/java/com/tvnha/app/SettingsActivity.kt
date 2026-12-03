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
        findViewById<TextView>(R.id.save).setOnClickListener {
            Prefs.playlistUrl = url.text.toString().trim()
            PlaylistRepo.invalidate()
            toast("Đã lưu playlist")
        }

        bindSwitch(R.id.sw_ads, Prefs.adBlock) { Prefs.adBlock = it }
        bindSwitch(R.id.sw_shorts, Prefs.hideShorts) { Prefs.hideShorts = it }
        bindSwitch(R.id.sw_sponsor, Prefs.sponsorBlock) { Prefs.sponsorBlock = it }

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
        findViewById<TextView>(R.id.version).text = "TV Nhà $ver · app cá nhân"
        url.requestFocus()
    }

    override fun onPause() {
        super.onPause()
        val ua = findViewById<EditText>(R.id.ua).text.toString().trim()
        Prefs.ytUserAgent = if (ua == Prefs.DEFAULT_YT_UA) "" else ua
        val url = findViewById<EditText>(R.id.url).text.toString().trim()
        if (url != Prefs.playlistUrl) { Prefs.playlistUrl = url; PlaylistRepo.invalidate() }
    }

    private fun bindSwitch(id: Int, value: Boolean, set: (Boolean) -> Unit) {
        val s = findViewById<Switch>(id)
        s.isChecked = value
        s.setOnCheckedChangeListener { _, v -> set(v) }
    }

    private fun toast(m: String) = Toast.makeText(this, m, Toast.LENGTH_SHORT).show()
}
