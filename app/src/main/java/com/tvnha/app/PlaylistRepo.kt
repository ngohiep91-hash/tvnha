package com.tvnha.app

import android.content.Context
import android.os.Handler
import android.os.Looper
import java.io.File
import java.util.concurrent.Executors

object PlaylistRepo {
    class Result(val channels: List<Channel>, val fromCache: Boolean, val error: String?)

    private val exec = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var memory: List<Channel>? = null
    @Volatile private var memoryUrl: String? = null
    @Volatile private var memoryTime = 0L
    @Volatile private var memoryDay = ""

    /** Playlist trong bộ nhớ quá 30 phút hoặc đã sang ngày mới thì tải lại. */
    private const val MAX_AGE_MS = 30 * 60 * 1000L
    private fun today() = java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.US).format(java.util.Date())
    fun isStale() = memory == null || System.currentTimeMillis() - memoryTime > MAX_AGE_MS || memoryDay != today()

    fun invalidate() { memory = null }

    fun load(ctx: Context, url: String, force: Boolean, cb: (Result) -> Unit) {
        val mem = memory
        if (!force && mem != null && memoryUrl == url && !isStale()) { cb(Result(mem, false, null)); return }
        val file = File(ctx.applicationContext.filesDir, "playlist.m3u")
        exec.execute {
            val result = try {
                val text = Http.getText(url)
                file.writeText(text)
                Prefs.cachedPlaylistUrl = url
                val list = M3uParser.parse(text)
                memory = list; memoryUrl = url
                memoryTime = System.currentTimeMillis(); memoryDay = today()
                Result(list, false, null)
            } catch (e: Exception) {
                val err = e.message ?: e.javaClass.simpleName
                if (file.exists() && Prefs.cachedPlaylistUrl == url) {
                    Result(M3uParser.parse(file.readText()), true, err)
                } else Result(emptyList(), false, err)
            }
            main.post { cb(result) }
        }
    }
}
