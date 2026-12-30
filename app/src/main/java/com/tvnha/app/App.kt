package com.tvnha.app

import android.app.Application

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        Prefs.init(this)
        WatchHistory.init(this)
        MovieLibrary.init(this)
        MusicLibrary.init(this)
        WebFetch.init(this)
        Tmdb.init(this)
        DeadChannels.init(this)
        // Bộ nhớ đệm ảnh trên đĩa (poster, ảnh nền): mở lại app không phải tải lại
        try {
            android.net.http.HttpResponseCache.install(java.io.File(cacheDir, "http"), 60L * 1024 * 1024)
        } catch (_: Exception) { }
    }
}
