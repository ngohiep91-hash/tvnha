package com.tvnha.app

import org.schabi.newpipe.extractor.Image
import org.schabi.newpipe.extractor.MediaFormat
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException
import org.schabi.newpipe.extractor.localization.ContentCountry
import org.schabi.newpipe.extractor.localization.Localization
import org.schabi.newpipe.extractor.playlist.PlaylistInfo
import org.schabi.newpipe.extractor.search.SearchInfo
import org.schabi.newpipe.extractor.services.youtube.linkHandler.YoutubeSearchQueryHandlerFactory
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import java.net.HttpURLConnection
import java.net.URL

/**
 * YouTube / YouTube Music phát bằng ExoPlayer: NewPipeExtractor (như NewPipe, HongTV) đọc link thật của video,
 * không qua trình phát web của YouTube nên không có quảng cáo.
 * Duyệt vẫn bằng giao diện YouTube trong WebView (YouTubeActivity); bấm vào video thì chuyển sang đây.
 */
object Yt {
    private val idRe = Regex("(?:[?&]v=|youtu\\.be/|/shorts/)([\\w-]{11})")

    fun videoId(url: String) = idRe.find(url)?.groupValues?.get(1)
    fun watchUrl(id: String, music: Boolean) = (if (music) "https://music.youtube.com" else "https://www.youtube.com") + "/watch?v=$id"
    fun isMusic(url: String) = url.startsWith("https://music.youtube.com/")

    /** Tập / kênh trong trình phát là video YouTube cần đọc link thật trước khi phát. */
    fun handles(url: String) = (url.startsWith("https://www.youtube.com/watch?") || isMusic(url)) && videoId(url) != null

    /**
     * [url] = link phát chính (HLS hoặc luồng hình); [audio] = luồng tiếng riêng phải ghép (null = đã có tiếng);
     * [related] = video gợi ý (tên, link xem) để tự phát tiếp.
     */
    class Resolved(val url: String, val audio: String?, val title: String, val related: List<Pair<String, String>>, val thumb: String?,
        val artist: String, val seconds: Long)

    /** Một bài trong danh sách nhạc (màn YouTube Music cho tivi). */
    data class Song(val title: String, val artist: String, val seconds: Long, val thumb: String?, val url: String)

    /** Ảnh to nhất; ảnh vuông của YouTube Music chỉ 120px nhưng đổi được cỡ trong link (=w120-h120). */
    private fun bestThumb(list: List<Image>) =
        list.maxByOrNull { it.height }?.url?.replace(Regex("=w\\d+-h\\d+"), "=w400-h400")

    /**
     * Tìm bài hát trên YouTube Music (~20 bài, 0,4–1 giây).
     * shortcut: chỉ trang đầu, chưa tải thêm khi cuộn hết; thêm nếu cần danh sách dài hơn.
     */
    fun searchMusic(query: String): List<Song> {
        init()
        val yt = ServiceList.YouTube
        val res = SearchInfo.getInfo(yt, yt.searchQHFactory.fromQuery(query, listOf(YoutubeSearchQueryHandlerFactory.MUSIC_SONGS), ""))
        return res.relatedItems.filterIsInstance<StreamInfoItem>().mapNotNull { item ->
            val id = videoId(item.url) ?: return@mapNotNull null
            Song(item.name, item.uploaderName.orEmpty(), item.duration, bestThumb(item.thumbnails), watchUrl(id, true))
        }
    }

    /** Các bài tương tự bài [url] (danh sách "radio" của YouTube Music, ~24 bài, không gồm chính bài đó). */
    fun similar(url: String): List<Song> {
        init()
        val id = videoId(url) ?: return emptyList()
        return PlaylistInfo.getInfo(ServiceList.YouTube, "https://music.youtube.com/watch?v=$id&list=RDAMVM$id").relatedItems.mapNotNull { item ->
            val v = videoId(item.url)?.takeIf { it != id } ?: return@mapNotNull null
            Song(item.name, item.uploaderName.orEmpty().removeSuffix(" - Topic").removeSuffix(" Official"), item.duration, bestThumb(item.thumbnails), watchUrl(v, true))
        }
    }

    /** "Dành cho bạn": trộn đều bài tương tự của vài bài hay nghe; một bài lỗi thì vẫn dùng các bài còn lại. */
    fun forYou(seeds: List<Song>): List<Song> {
        val r = seeds.map { runCatching { similar(it.url) } }
        r.firstOrNull { it.isFailure }?.takeIf { r.all { x -> x.isFailure } }?.getOrThrow()
        return interleave(r.map { it.getOrDefault(emptyList()) }).filter { s -> seeds.none { it.url == s.url } }
    }

    /** Lấy lần lượt mỗi danh sách một bài, bỏ bài trùng. */
    fun interleave(lists: List<List<Song>>): List<Song> =
        (0 until (lists.maxOfOrNull { it.size } ?: 0)).flatMap { i -> lists.mapNotNull { it.getOrNull(i) } }.distinctBy { it.url }

    @Volatile private var ready = false

    private fun init() {
        if (ready) return
        synchronized(this) {
            if (!ready) { NewPipe.init(Dl, Localization("vi", "VN"), ContentCountry("VN")); ready = true }
        }
    }

    /** Link YouTube có hạn ~6 giờ: nhớ 20 phút để màn duyệt đọc trước, trình phát dùng lại ngay. */
    private val cache = object : LinkedHashMap<String, Pair<Long, Resolved>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Pair<Long, Resolved>>?) = size > 20
    }

    /** Đọc link thật (chạy ở luồng nền, ~1 giây). Nhạc: chỉ lấy tiếng cho nhẹ. */
    fun resolve(url: String): Resolved {
        val id = videoId(url) ?: throw IllegalArgumentException("Link YouTube không hợp lệ")
        val music = isMusic(url)
        val key = "$music|$id"
        synchronized(cache) { cache[key]?.takeIf { System.currentTimeMillis() - it.first < 20 * 60_000 }?.let { return it.second } }
        init()
        var r = read(id, music)
        // YouTube thỉnh thoảng cấp link nhạc hỏng (403 từ giữa bài): xin lại thường được link tốt
        var tries = 1
        while (music && !works(r.url)) {
            // Vẫn hỏng: phát bằng HLS (tiếng AAC, không bị lỗi này); không nhớ để lần sau thử lại Opus
            if (tries++ == 3) return read(id, music, direct = false)
            r = read(id, music)
        }
        synchronized(cache) { cache[key] = System.currentTimeMillis() to r }
        return r
    }

    /** Xin thử byte cuối file (cỡ file ghi trong link): link hỏng vẫn cho đọc 1–2 MB đầu. Chỉ 403 mới là hỏng. */
    private fun works(url: String): Boolean = try {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 5_000
            c.readTimeout = 5_000
            c.useCaches = false
            c.setRequestProperty("User-Agent", Http.UA)
            val last = Regex("[?&]clen=(\\d+)").find(url)?.groupValues?.get(1)?.toLong()?.minus(1) ?: return true
            c.setRequestProperty("Range", "bytes=$last-$last")
            c.responseCode != 403
        } finally { c.disconnect() }
    } catch (_: java.io.IOException) { true } // mạng chập chờn: để trình phát tự xử lý

    /** [direct] = nhạc lấy link file tiếng; false = dùng HLS. */
    private fun read(id: String, music: Boolean, direct: Boolean = true): Resolved {
        val info = StreamInfo.getInfo(ServiceList.YouTube, watchUrl(id, false))
        val audio = info.audioStreams.filter { it.isUrl && it.format == MediaFormat.M4A }.maxByOrNull { it.averageBitrate }?.content
        // Nhạc: ưu tiên Opus — cùng bitrate thì giữ được nhiều chi tiết hơn AAC (tính hơn 25%)
        val song = if (!music || !direct) null else info.audioStreams.filter { it.isUrl && (it.format == MediaFormat.WEBMA_OPUS || it.format == MediaFormat.M4A) }
            .maxByOrNull { it.averageBitrate * if (it.format == MediaFormat.WEBMA_OPUS) 1.25 else 1.0 }?.content
        val (main, extraAudio) = when {
            song != null -> song to null
            info.hlsUrl.isNotEmpty() -> info.hlsUrl to null
            else -> {
                // Không có HLS: ghép luồng hình H.264 (≤ 1080p, máy nào cũng giải mã được) với luồng tiếng
                val video = info.videoOnlyStreams
                    .filter { it.isUrl && it.format == MediaFormat.MPEG_4 && it.codec.orEmpty().startsWith("avc1") && it.height in 1..1080 }
                    .maxByOrNull { it.height }?.content
                val muxed = info.videoStreams.filter { it.isUrl }.maxByOrNull { it.height }?.content
                when {
                    video != null && audio != null -> video to audio
                    muxed != null -> muxed to null
                    audio != null -> audio to null
                    else -> throw IllegalStateException("Video này không có luồng phát được")
                }
            }
        }
        val related = info.relatedItems.filterIsInstance<StreamInfoItem>().mapNotNull { item ->
            videoId(item.url)?.let { item.name to watchUrl(it, music) }
        }.take(25)
        return Resolved(main, extraAudio, info.name, related, bestThumb(info.thumbnails), info.uploaderName.orEmpty(), info.duration)
    }

    /** Cách NewPipeExtractor gọi mạng: dùng HttpURLConnection có sẵn, không thêm thư viện. */
    private object Dl : Downloader() {
        private const val UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:128.0) Gecko/20100101 Firefox/128.0"

        override fun execute(request: Request): Response {
            val c = URL(request.url()).openConnection() as HttpURLConnection
            try {
                c.requestMethod = request.httpMethod()
                c.connectTimeout = 15_000
                c.readTimeout = 20_000
                c.useCaches = false
                c.setRequestProperty("User-Agent", UA)
                request.headers().forEach { (k, vs) -> vs.forEach { c.addRequestProperty(k, it) } }
                request.dataToSend()?.let { body -> c.doOutput = true; c.outputStream.use { it.write(body) } }
                val code = c.responseCode
                if (code == 429) throw ReCaptchaException("YouTube tạm chặn (quá nhiều yêu cầu)", request.url())
                val stream = if (code >= 400) c.errorStream else c.inputStream
                val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                return Response(code, c.responseMessage, c.headerFields.filterKeys { it != null }, body, c.url.toString())
            } finally {
                c.disconnect()
            }
        }
    }
}
