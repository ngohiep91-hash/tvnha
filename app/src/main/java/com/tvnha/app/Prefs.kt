package com.tvnha.app

import android.content.Context
import android.content.SharedPreferences

object Prefs {
    const val DEFAULT_YT_UA =
        "Mozilla/5.0 (Linux armeabi-v7a; Android 9) Cobalt/22.lts.3.306369-gold (unlike Gecko) " +
            "v8/8.8.278.17-jit gles Starboard/13, SystemIntegratorName_ATV_7.0_2022/Firmware " +
            "(Brand, Model, Wired) com.google.android.youtube.tv/2.12.08"

    private lateinit var sp: SharedPreferences

    fun init(c: Context) {
        sp = c.getSharedPreferences("tvnha", Context.MODE_PRIVATE)
    }

    var playlistUrl: String
        get() = sp.getString("playlist_url", "")!!
        set(v) = sp.edit().putString("playlist_url", v).apply()

    var movieCatalogUrl: String
        get() = sp.getString("movie_catalog_url", "")!!
        set(v) = sp.edit().putString("movie_catalog_url", v).apply()

    var cachedPlaylistUrl: String
        get() = sp.getString("cached_url", "")!!
        set(v) = sp.edit().putString("cached_url", v).apply()

    var adBlock: Boolean
        get() = sp.getBoolean("ad_block", true)
        set(v) = sp.edit().putBoolean("ad_block", v).apply()

    var hideShorts: Boolean
        get() = sp.getBoolean("hide_shorts", true)
        set(v) = sp.edit().putBoolean("hide_shorts", v).apply()

    var sponsorBlock: Boolean
        get() = sp.getBoolean("sponsor_block", false)
        set(v) = sp.edit().putBoolean("sponsor_block", v).apply()

    var highQuality: Boolean
        get() = sp.getBoolean("high_quality", false)
        set(v) = sp.edit().putBoolean("high_quality", v).apply()

    var ytUserAgent: String
        get() = sp.getString("yt_ua", null)?.takeIf { it.isNotBlank() } ?: DEFAULT_YT_UA
        set(v) = sp.edit().putString("yt_ua", v).apply()

    var ytHintShown: Boolean
        get() = sp.getBoolean("yt_hint", false)
        set(v) = sp.edit().putBoolean("yt_hint", v).apply()

    var favorites: Set<String>
        get() = sp.getStringSet("favs", emptySet())!!.toSet()
        set(v) = sp.edit().putStringSet("favs", v).apply()
}
