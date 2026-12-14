package com.tvnha.app

import android.content.Context
import android.os.Handler
import android.os.Looper
import java.io.File
import java.util.concurrent.Executors

object PlaylistRepo {
    class Result(val channels: List<Channel>, val fromCache: Boolean, val error: String?, val epgUrl: String? = null)

    private val exec = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var memory: List<Channel>? = null
    @Volatile private var memoryUrl: String? = null
    @Volatile private var memoryEpg: String? = null
    @Volatile private var memoryTime = 0L
    @Volatile private var memoryDay = ""

    /** Playlist trong bộ nhớ quá 30 phút hoặc đã sang ngày mới thì tải lại. */
    private const val MAX_AGE_MS = 30 * 60 * 1000L
    private fun today() = java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.US).format(java.util.Date())
    fun isStale() = memory == null || System.currentTimeMillis() - memoryTime > MAX_AGE_MS || memoryDay != today()

    fun invalidate() { memory = null }

    fun load(ctx: Context, url: String, force: Boolean, cb: (Result) -> Unit) {
        val mem = memory
        if (!force && mem != null && memoryUrl == url && !isStale()) { cb(Result(mem, false, null, memoryEpg)); return }
        val file = File(ctx.applicationContext.filesDir, "playlist_${url.hashCode().toUInt()}.m3u")
        exec.execute {
            val result = try {
                val text = Http.getText(url)
                file.writeText(text)
                val list = M3uParser.parse(text)
                val epg = M3uParser.epgUrl(text)
                memory = list; memoryUrl = url; memoryEpg = epg
                memoryTime = System.currentTimeMillis(); memoryDay = today()
                Result(list, false, null, epg)
            } catch (e: Exception) {
                val err = e.message ?: e.javaClass.simpleName
                if (file.exists()) {
                    val text = file.readText()
                    Result(M3uParser.parse(text), true, err, M3uParser.epgUrl(text))
                } else Result(emptyList(), false, err)
            }
            main.post { cb(result) }
        }
    }
}
