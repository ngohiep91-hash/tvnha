package com.tvnha.app

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener

/**
 * Cắt quảng cáo chèn trong playlist phim (KKPhim chèn đoạn quảng cáo giữa hai #EXT-X-DISCONTINUITY,
 * vd "convertv9/xxx.ts" hay "/v9/{mã}/segment_0001.ts", còn phim chính là "xxx.ts").
 * Cách nhận: đoạn có thư mục khác thư mục chiếm gần hết thời lượng phim -> bỏ.
 * Chỉ cắt khi chắc chắn: playlist có DISCONTINUITY, thư mục chính ≥ 90% thời lượng, phần bỏ ≤ 5 phút.
 */
object HlsAdCut {
    private fun dir(uri: String) = uri.substringBefore('?').substringBeforeLast('/', "")

    fun cut(text: String): String {
        if ("#EXT-X-DISCONTINUITY" !in text || "#EXT-X-STREAM-INF" in text) return text
        val lines = text.lines()
        // Thời lượng theo thư mục
        val byDir = HashMap<String, Double>()
        var dur: Double? = null
        for (l in lines) {
            val t = l.trim()
            if (t.startsWith("#EXTINF:")) dur = t.substring(8).substringBefore(',').toDoubleOrNull() ?: 0.0
            else if (t.isNotEmpty() && !t.startsWith("#") && dur != null) { byDir.merge(dir(t), dur, Double::plus); dur = null }
        }
        val total = byDir.values.sum()
        val main = byDir.maxByOrNull { it.value } ?: return text
        val dropped = total - main.value
        if (byDir.size < 2 || main.value < total * 0.9 || dropped > 300) return text

        val out = ArrayList<String>(lines.size)
        var i = 0
        while (i < lines.size) {
            val t = lines[i].trim()
            if (t.startsWith("#EXTINF:")) {
                // Gom các thẻ của đoạn tới dòng link, bỏ cả cụm nếu khác thư mục chính
                var j = i + 1
                while (j < lines.size && (lines[j].isBlank() || lines[j].trim().startsWith("#"))) j++
                if (j < lines.size && dir(lines[j].trim()) != main.key) { i = j + 1; continue }
            }
            // Nhiều DISCONTINUITY liền nhau (chỗ vừa cắt) -> giữ một
            if (t == "#EXT-X-DISCONTINUITY" && out.lastOrNull() == t) { i++; continue }
            out.add(lines[i])
            i++
        }
        return out.joinToString("\n")
    }

    /** Bọc nguồn dữ liệu: playlist .m3u8 đọc hết vào bộ nhớ để cắt, các đoạn video đi qua nguyên vẹn. */
    @OptIn(UnstableApi::class)
    class Source(private val upstream: DataSource) : DataSource {
        class Factory(private val upstream: DataSource.Factory) : DataSource.Factory {
            override fun createDataSource(): DataSource = Source(upstream.createDataSource())
        }

        private var data: ByteArray? = null
        private var pos = 0

        override fun addTransferListener(transferListener: TransferListener) = upstream.addTransferListener(transferListener)

        override fun open(dataSpec: DataSpec): Long {
            data = null
            val isPlaylist = dataSpec.uri.path.orEmpty().endsWith(".m3u8", true) && dataSpec.position == 0L
            val len = upstream.open(dataSpec)
            if (!isPlaylist) return len
            val raw = readAll()
            val text = String(raw, Charsets.UTF_8)
            data = if (text.startsWith("#EXTM3U")) cut(text).toByteArray(Charsets.UTF_8) else raw
            pos = 0
            return data!!.size.toLong()
        }

        private fun readAll(): ByteArray {
            val buf = java.io.ByteArrayOutputStream()
            val chunk = ByteArray(16 * 1024)
            while (true) {
                val r = upstream.read(chunk, 0, chunk.size)
                if (r == C.RESULT_END_OF_INPUT) break
                buf.write(chunk, 0, r)
            }
            return buf.toByteArray()
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            val d = data ?: return upstream.read(buffer, offset, length)
            if (length == 0) return 0
            if (pos >= d.size) return C.RESULT_END_OF_INPUT
            val k = minOf(length, d.size - pos)
            System.arraycopy(d, pos, buffer, offset, k)
            pos += k
            return k
        }

        override fun getUri(): Uri? = upstream.uri
        override fun getResponseHeaders(): Map<String, List<String>> = upstream.responseHeaders
        override fun close() { data = null; upstream.close() }
    }
}
