package com.tvnha.app

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.util.concurrent.Executors

/**
 * Lịch phát sóng (EPG) dạng XMLTV, link lấy từ dòng đầu playlist (url-tvg / x-tvg-url).
 * File gốc khá nặng (~10 MB) nên đọc dần lúc tải, chỉ giữ chương trình của các kênh có trong
 * playlist, trong khoảng từ 2 giờ trước tới 30 giờ sau. Phần đã lọc được lưu ra file để lần
 * sau mở app hiện ngay; quá 6 giờ hoặc sang ngày mới thì tải lại.
 */
object Epg {
    class Prog(val start: Long, val stop: Long, val title: String, val desc: String?)

    private val exec = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private const val MAX_AGE_MS = 6 * 60 * 60 * 1000L
    private const val BEFORE_MS = 2 * 60 * 60 * 1000L
    private const val AFTER_MS = 30 * 60 * 60 * 1000L

    /** Mã kênh (chữ thường) -> chương trình theo giờ bắt đầu. */
    @Volatile private var data: Map<String, List<Prog>> = emptyMap()
    /** Tên kênh đã chuẩn hoá -> mã kênh: cho kênh không có tvg-id hoặc tvg-id không khớp. */
    @Volatile private var byName: Map<String, String> = emptyMap()
    @Volatile private var dataKey: String? = null
    @Volatile private var dataTime = 0L
    private var loadingKey: String? = null
    private val waiting = ArrayList<() -> Unit>()

    fun has() = data.isNotEmpty()

    private fun progs(ch: Channel): List<Prog>? {
        val d = data
        if (d.isEmpty()) return null
        ch.tvgId?.lowercase()?.let { id -> d[id]?.let { return it } }
        return byName[norm(ch.name)]?.let { d[it] }
    }

    /** Chương trình đang phát trên kênh [ch] (null = không có lịch). */
    fun now(ch: Channel, t: Long = System.currentTimeMillis()): Prog? =
        progs(ch)?.lastOrNull { it.start <= t }?.takeIf { t < it.stop }

    /** Chương trình kế tiếp sau chương trình đang phát. */
    fun next(ch: Channel, t: Long = System.currentTimeMillis()): Prog? {
        val list = progs(ch) ?: return null
        val after = now(ch, t)?.stop ?: t
        return list.firstOrNull { it.start >= after }
    }

    /** Tiến độ chương trình, 0..1000. */
    fun progress(p: Prog, t: Long = System.currentTimeMillis()): Int {
        val len = (p.stop - p.start).coerceAtLeast(1)
        return ((t - p.start) * 1000 / len).toInt().coerceIn(0, 1000)
    }

    fun hhmm(t: Long): String = java.text.SimpleDateFormat("HH:mm", java.util.Locale.US).format(java.util.Date(t))

    /** "còn 12 phút" / "còn 1 giờ 5 phút". */
    fun left(p: Prog, t: Long = System.currentTimeMillis()): String {
        val m = ((p.stop - t + 59_999) / 60_000).coerceAtLeast(1)
        return if (m < 60) "còn $m phút" else "còn ${m / 60} giờ" + (if (m % 60 > 0) " ${m % 60} phút" else "")
    }

    /**
     * Nạp lịch cho [channels] từ [url]. [onReady] được gọi (ở luồng giao diện) mỗi khi có dữ liệu
     * mới: một lần khi đọc xong bản lưu, một lần nữa khi tải xong bản mới.
     */
    fun load(ctx: Context, url: String?, channels: List<Channel>, onReady: () -> Unit) {
        if (url.isNullOrBlank() || channels.isEmpty()) return
        val ids = channels.mapNotNullTo(HashSet()) { it.tvgId?.lowercase() }
        val names = channels.mapTo(HashSet()) { norm(it.name) }.apply { remove("") }
        val key = url + "#" + (ids.sorted().joinToString(",") + "|" + names.size).hashCode()
        val fresh = dataKey == key && System.currentTimeMillis() - dataTime < MAX_AGE_MS && sameDay(dataTime)
        if (fresh) { onReady(); return }
        waiting.add(onReady)
        if (loadingKey == key) return
        loadingKey = key
        val file = File(ctx.applicationContext.cacheDir, "epg_${key.hashCode().toUInt()}.bin")
        exec.execute {
            // 1) Bản đã lưu: hiện ngay, kể cả khi đã cũ (còn hơn không có gì)
            val saved = if (dataKey != key) runCatching { readCache(file) }.getOrNull() else null
            if (saved != null) publish(key, saved, file.lastModified())
            val savedFresh = saved != null && System.currentTimeMillis() - file.lastModified() < MAX_AGE_MS && sameDay(file.lastModified())
            if (savedFresh) { finish(key); return@execute }
            // 2) Tải bản mới
            val got = runCatching { Http.stream(url) { parse(it, ids, names) } }.getOrNull()
            if (got != null && got.first.isNotEmpty()) {
                runCatching { writeCache(file, got) }
                publish(key, got, System.currentTimeMillis())
            }
            finish(key)
        }
    }

    private fun publish(key: String, d: Pair<Map<String, List<Prog>>, Map<String, String>>, time: Long) {
        main.post {
            data = d.first; byName = d.second; dataKey = key; dataTime = time
            ArrayList(waiting).forEach { it() }
        }
    }

    private fun finish(key: String) {
        main.post {
            if (loadingKey == key) loadingKey = null
            val cbs = ArrayList(waiting)
            waiting.clear()
            // Đã báo ở publish(); chỉ báo thêm nếu chưa có dữ liệu nào (để bên gọi tắt trạng thái chờ)
            if (dataKey != key) cbs.forEach { it() }
        }
    }

    private fun sameDay(t: Long): Boolean {
        val f = java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.US)
        return f.format(java.util.Date(t)) == f.format(java.util.Date())
    }

    /** Chữ thường, bỏ dấu, bỏ ký tự đặc biệt và đuôi HD/FHD/SD: "VTV1 HD" -> "vtv1". */
    fun norm(s: String): String {
        val n = java.text.Normalizer.normalize(s.lowercase().replace('đ', 'd'), java.text.Normalizer.Form.NFD)
            .replace(Regex("\\p{M}+"), "")
            .replace(Regex("[^a-z0-9]+"), "")
        return n.replace(Regex("(fhd|uhd|hd|sd|4k)$"), "").ifEmpty { n }
    }

    // ---------- Đọc XMLTV ----------

    private fun parse(input: java.io.InputStream, ids: Set<String>, names: Set<String>): Pair<Map<String, List<Prog>>, Map<String, String>> {
        val now = System.currentTimeMillis()
        val from = now - BEFORE_MS
        val to = now + AFTER_MS
        val fmtZ = java.text.SimpleDateFormat("yyyyMMddHHmmss Z", java.util.Locale.US)
        // XMLTV: giờ không ghi múi giờ là giờ UTC
        val fmt = java.text.SimpleDateFormat("yyyyMMddHHmmss", java.util.Locale.US).apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }
        fun time(s: String?): Long {
            if (s.isNullOrBlank()) return 0
            val t = s.trim()
            return runCatching { (if (' ' in t) fmtZ else fmt).parse(t)?.time ?: 0L }.getOrDefault(0L)
        }

        val kept = HashSet<String>()
        val nameMap = HashMap<String, String>()
        val out = HashMap<String, ArrayList<Prog>>()

        val p = Xml.newPullParser()
        p.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        p.setInput(input, null)

        var chId: String? = null
        val chNames = ArrayList<String>()
        var pCh: String? = null
        var pStart = 0L
        var pStop = 0L
        var pTitle: String? = null
        var pDesc: String? = null
        var target = 0 // 1 = tên kênh, 2 = tên chương trình, 3 = mô tả
        val sb = StringBuilder()

        var ev = p.eventType
        while (ev != XmlPullParser.END_DOCUMENT) {
            when (ev) {
                XmlPullParser.START_TAG -> when (p.name) {
                    "channel" -> { chId = p.getAttributeValue(null, "id")?.trim()?.lowercase(); chNames.clear() }
                    "display-name" -> if (chId != null) { target = 1; sb.setLength(0) }
                    "programme" -> {
                        val c = p.getAttributeValue(null, "channel")?.trim()?.lowercase()
                        pCh = null; pTitle = null; pDesc = null
                        if (c != null && c in kept) {
                            pStart = time(p.getAttributeValue(null, "start"))
                            pStop = time(p.getAttributeValue(null, "stop"))
                            if (pStart > 0 && pStop > pStart && pStop > from && pStart < to) pCh = c
                        }
                    }
                    "title" -> if (pCh != null && pTitle == null) { target = 2; sb.setLength(0) }
                    "desc" -> if (pCh != null && pDesc == null) { target = 3; sb.setLength(0) }
                }
                XmlPullParser.TEXT -> if (target != 0) sb.append(p.text)
                XmlPullParser.END_TAG -> {
                    when (target) {
                        1 -> if (p.name == "display-name") chNames.add(sb.toString().trim())
                        2 -> if (p.name == "title") pTitle = sb.toString().trim()
                        3 -> if (p.name == "desc") pDesc = sb.toString().trim().take(400)
                    }
                    if (target != 0 && p.name in TEXT_TAGS) target = 0
                    when (p.name) {
                        "channel" -> {
                            val id = chId
                            if (id != null) {
                                if (id in ids) kept.add(id)
                                for (n in chNames) {
                                    val k = norm(n)
                                    if (k in names) { kept.add(id); nameMap.putIfAbsent(k, id) }
                                }
                            }
                            chId = null
                        }
                        "programme" -> {
                            val c = pCh
                            val title = pTitle
                            if (c != null && !title.isNullOrEmpty()) {
                                out.getOrPut(c) { ArrayList() }.add(Prog(pStart, pStop, title, pDesc?.ifEmpty { null }))
                            }
                            pCh = null
                        }
                    }
                }
            }
            ev = p.next()
        }
        out.values.forEach { l -> l.sortBy { it.start } }
        return out to nameMap
    }

    private val TEXT_TAGS = setOf("display-name", "title", "desc")

    // ---------- Lưu / đọc bản đã lọc ----------

    private fun writeCache(file: File, d: Pair<Map<String, List<Prog>>, Map<String, String>>) {
        val tmp = File(file.path + ".tmp")
        DataOutputStream(tmp.outputStream().buffered()).use { o ->
            o.writeInt(1)
            o.writeInt(d.second.size)
            d.second.forEach { (k, v) -> o.writeUTF(k); o.writeUTF(v) }
            o.writeInt(d.first.size)
            d.first.forEach { (id, list) ->
                o.writeUTF(id)
                o.writeInt(list.size)
                list.forEach { p ->
                    o.writeLong(p.start); o.writeLong(p.stop)
                    o.writeUTF(p.title.take(300)); o.writeUTF(p.desc.orEmpty())
                }
            }
        }
        tmp.renameTo(file)
    }

    private fun readCache(file: File): Pair<Map<String, List<Prog>>, Map<String, String>>? {
        if (!file.exists()) return null
        DataInputStream(file.inputStream().buffered()).use { i ->
            if (i.readInt() != 1) return null
            val names = HashMap<String, String>()
            repeat(i.readInt()) { names[i.readUTF()] = i.readUTF() }
            val out = HashMap<String, List<Prog>>()
            repeat(i.readInt()) {
                val id = i.readUTF()
                out[id] = List(i.readInt()) { Prog(i.readLong(), i.readLong(), i.readUTF(), i.readUTF().ifEmpty { null }) }
            }
            return if (out.isEmpty()) null else out to names
        }
    }
}
