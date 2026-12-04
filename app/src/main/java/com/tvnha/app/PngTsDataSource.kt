package com.tvnha.app

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener

/**
 * Một số nguồn phim (VSMOV) ngụy trang mỗi đoạn video HLS thành ảnh .png:
 * đầu file là một ảnh PNG nhỏ, sau đó mới là dữ liệu MPEG-TS thật.
 * ExoPlayer không nhận ra dạng này, nên lớp này bỏ phần PNG ở đầu.
 *
 * Chỉ bóc khi nội dung thật sự bắt đầu bằng chữ ký PNG và phía sau có mốc
 * đồng bộ TS (0x47 lặp lại mỗi 188 byte) — mọi luồng khác đi qua nguyên vẹn.
 */
@OptIn(UnstableApi::class)
class PngTsDataSource(private val upstream: DataSource) : DataSource {

    class Factory(private val upstream: DataSource.Factory) : DataSource.Factory {
        override fun createDataSource(): DataSource = PngTsDataSource(upstream.createDataSource())
    }

    private companion object {
        const val PEEK = 16 * 1024
        const val TS = 188
        val PNG = byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte())

        /** Số byte đã bỏ theo từng link, để mở lại giữa chừng (sau lỗi mạng) vẫn đúng vị trí. */
        val skips = object : LinkedHashMap<Uri, Int>(64, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Uri, Int>?) = size > 200
        }
    }

    private var pending: ByteArray? = null
    private var pendingPos = 0
    private var pendingEnd = 0

    override fun addTransferListener(transferListener: TransferListener) = upstream.addTransferListener(transferListener)

    override fun open(dataSpec: DataSpec): Long {
        pending = null
        if (dataSpec.position > 0) {
            // Mở lại giữa chừng: dịch thêm số byte PNG đã bỏ lần trước
            val skip = synchronized(skips) { skips[dataSpec.uri] } ?: return upstream.open(dataSpec)
            // Chỉ dời điểm bắt đầu, giữ nguyên độ dài cần đọc
            return upstream.open(dataSpec.buildUpon().setPosition(dataSpec.position + skip).build())
        }

        val len = upstream.open(dataSpec)
        val buf = ByteArray(PEEK)
        var n = 0
        while (n < PEEK) {
            val r = upstream.read(buf, n, PEEK - n)
            if (r == C.RESULT_END_OF_INPUT) break
            n += r
        }
        val skip = tsStart(buf, n)
        if (skip > 0) synchronized(skips) { skips[dataSpec.uri] = skip }
        pending = buf
        pendingPos = skip
        pendingEnd = n
        return if (len == C.LENGTH_UNSET.toLong()) len else len - skip
    }

    /** Vị trí bắt đầu dữ liệu TS nếu đầu file là ảnh PNG; 0 nếu không phải. */
    private fun tsStart(b: ByteArray, n: Int): Int {
        if (n < PNG.size + TS * 3) return 0
        for (i in PNG.indices) if (b[i] != PNG[i]) return 0
        for (o in PNG.size until n - TS * 2) {
            if (b[o] == 0x47.toByte() && b[o + TS] == 0x47.toByte() && b[o + TS * 2] == 0x47.toByte()) return o
        }
        return 0
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        val p = pending
        if (p != null) {
            if (pendingPos < pendingEnd) {
                val k = minOf(length, pendingEnd - pendingPos)
                System.arraycopy(p, pendingPos, buffer, offset, k)
                pendingPos += k
                return k
            }
            pending = null
        }
        return upstream.read(buffer, offset, length)
    }

    override fun getUri(): Uri? = upstream.uri

    override fun getResponseHeaders(): Map<String, List<String>> = upstream.responseHeaders

    override fun close() {
        pending = null
        upstream.close()
    }
}
