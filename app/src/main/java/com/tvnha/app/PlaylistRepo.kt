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

    fun invalidate() { memory = null }

    fun load(ctx: Context, url: String, force: Boolean, cb: (Result) -> Unit) {
        val mem = memory
        if (!force && mem != null && memoryUrl == url) { cb(Result(mem, false, null)); return }
        val file = File(ctx.applicationContext.filesDir, "playlist.m3u")
        exec.execute {
            val result = try {
                val text = Http.getText(url)
                file.writeText(text)
                Prefs.cachedPlaylistUrl = url
                val list = M3uParser.parse(text)
                memory = list; memoryUrl = url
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
