package com.tvnha.app

import java.util.Calendar
import java.util.TimeZone

/**
 * Trận đấu đọc từ tên kênh của danh sách bóng đá: "🟢 18:00 30/12 ⚽ Buriram United vs BG Pathum (BLV RAMBO) [hls]".
 * Giờ trong danh sách là giờ Việt Nam.
 */
class Match(
    val home: String, val away: String, val start: Long,
    /** Tên bình luận viên / nguồn trong ngoặc: cùng một trận có nhiều kênh, phân biệt bằng tên này. */
    private val source: String?,
    /** Môn khác bóng đá thì giữ biểu tượng (🏀 🏐…). */
    private val sport: String?,
    /** Danh sách đánh dấu 🟢 đang phát. */
    private val flagged: Boolean,
) {
    val title get() = "$home – $away"

    fun upcoming(now: Long) = now < start
    /** Dấu 🟢 có khi còn sót ở trận hôm qua nên chỉ tin trong 4 giờ; không có dấu thì ước chừng theo giờ bắt đầu. */
    fun live(now: Long) = now - start in 0..(if (flagged) 4 * HOUR else 9 * HOUR / 4)
    fun ended(now: Long) = !upcoming(now) && !live(now)

    /** "Đang đá", "15:40 hôm nay", "02:30 ngày mai", "15:40 30/12", kèm môn và nguồn. */
    fun whenText(now: Long): String {
        val c = cal(start)
        val time = "%d:%02d".format(c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE)).padStart(5, '0')
        val text = when {
            live(now) -> if (sport == null) "Đang đá" else "Đang diễn ra"
            ended(now) -> "Đã kết thúc"
            sameDay(start, now) -> "$time hôm nay"
            sameDay(start, now + 24 * HOUR) -> "$time ngày mai"
            else -> "$time ${c.get(Calendar.DAY_OF_MONTH)}/${c.get(Calendar.MONTH) + 1}"
        }
        return listOfNotNull(sport?.let { "$it $text" } ?: text, source).joinToString("  ·  ")
    }

    companion object {
        private const val HOUR = 3_600_000L
        private val VN = TimeZone.getTimeZone("GMT+7")
        private val LINE = Regex("""^(🟢)?\s*(\d{1,2}):(\d{2})\s+(\d{1,2})/(\d{1,2})\s+(.+?)\s+vs\s+(.+)$""")
        private val TAGS = Regex("""\s*\[[^\]]*]\s*$""")
        private val SOURCE = Regex("""^(.+?)\s*\(([^()]*)\)$""")
        private val LEAD = Regex("""^(?:\[[^\]]*]\s*|([^\p{L}\p{N}\[(]+)\s+)""")

        private fun cal(t: Long) = Calendar.getInstance(VN).apply { timeInMillis = t }
        private fun sameDay(a: Long, b: Long): Boolean {
            val x = cal(a); val y = cal(b)
            return x.get(Calendar.YEAR) == y.get(Calendar.YEAR) && x.get(Calendar.DAY_OF_YEAR) == y.get(Calendar.DAY_OF_YEAR)
        }

        /** null = kênh thường, không phải trận đấu. */
        fun parse(name: String, now: Long = System.currentTimeMillis()): Match? {
            val g = LINE.find(name.trim())?.groupValues ?: return null
            val (hour, min, day, month) = g.subList(2, 6).map { it.toInt() }
            if (hour > 23 || min > 59 || day !in 1..31 || month !in 1..12) return null
            // Danh sách không ghi năm: lấy năm gần hiện tại nhất (xem ngày 31/12 có trận 1/1)
            val year = cal(now).get(Calendar.YEAR)
            val start = (year - 1..year + 1).map { y ->
                cal(0).apply { clear(); set(y, month - 1, day, hour, min) }.timeInMillis
            }.minByOrNull { Math.abs(it - now) }!!
            val lead = LEAD.find(g[6])
            val home = if (lead != null) g[6].substring(lead.range.last + 1) else g[6]
            val sport = lead?.groupValues?.get(1)?.trim()?.takeIf { it.isNotEmpty() && !it.startsWith("⚽") }
            var rest = g[7].trim()
            while (TAGS.containsMatchIn(rest)) rest = rest.replace(TAGS, "")
            val src = SOURCE.find(rest)
            val away = src?.groupValues?.get(1) ?: rest
            return Match(home.trim(), away.trim(), start, src?.groupValues?.get(2)?.trim()?.ifEmpty { null }, sport, g[1].isNotEmpty())
        }

        /** Đang đá, rồi sắp đá (gần giờ nhất trước), rồi kênh thường, cuối cùng là trận đã xong. */
        fun sort(list: List<Channel>, now: Long = System.currentTimeMillis()): List<Channel> {
            if (list.none { it.match != null }) return list
            return list.sortedWith(compareBy({ c -> c.match.let { if (it == null) 2 else if (it.live(now)) 0 else if (it.upcoming(now)) 1 else 3 } },
                { c -> c.match?.let { if (it.ended(now)) -it.start else it.start } ?: 0L }))
        }
    }
}
