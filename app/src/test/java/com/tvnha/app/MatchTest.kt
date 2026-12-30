package com.tvnha.app

import org.junit.Assert.*
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class MatchTest {
    private fun at(y: Int, mo: Int, d: Int, h: Int, mi: Int) =
        Calendar.getInstance(TimeZone.getTimeZone("GMT+7")).apply { clear(); set(y, mo - 1, d, h, mi) }.timeInMillis
    private val noon = at(2026, 12, 30, 12, 0)
    private fun ch(n: String) = Channel(n, "http://x/$n", null, "", null, null)

    @Test fun parsesTeamsTimeAndSource() {
        val m = Match.parse(" 18:00 30/12 ⚽ Buriram United vs Pathum United (Chuối Lá) [FHD] [hls] ", noon)!!
        assertEquals("Buriram United", m.home); assertEquals("Pathum United", m.away)
        assertEquals("18:00 hôm nay  ·  Chuối Lá", m.whenText(noon))
        assertEquals("Đang đá  ·  Chuối Lá", m.whenText(at(2026, 12, 30, 19, 0)))
        assertEquals("Al Wahda(UAE)", Match.parse("02:30 31/12 ⚽ Al Wahda(UAE) vs Hatta", noon)!!.home)
        assertEquals("02:30 ngày mai", Match.parse("02:30 31/12 ⚽ Al Wahda(UAE) vs Hatta", noon)!!.whenText(noon))
        val b = Match.parse("🟢 10:00 30/12 🏀 Portland vs Brooklyn (BLV  X) [hls 2]", noon)!!
        assertEquals("Portland", b.home); assertTrue(b.whenText(noon).startsWith("🏀 Đang diễn ra"))
        assertEquals("Giải A", Match.parse("19:40 30/12 [formula1] Giải A vs Giải B (nem)", noon)!!.home)
        for (n in listOf("VTV1 HD", "Updated 30/12 10:07", "24:99 30/12 A vs B")) assertNull(n, Match.parse(n, noon))
    }

    @Test fun picksNearestYear() = assertEquals(at(2027, 1, 1, 2, 0), Match.parse("02:00 1/1 ⚽ A vs B", noon)!!.start)

    @Test fun liveFirstThenSoonestThenEnded() {
        val names = listOf("Kênh thường", "03:15 30/12 ⚽ Cũ vs Xong", "🟢 03:15 29/12 ⚽ Sót vs Dấu", "02:30 31/12 ⚽ Mai vs Kia", "15:40 30/12 ⚽ Nay vs Kia", "11:00 30/12 ⚽ Đang vs Đá")
        assertEquals(listOf("Đang", "Nay", "Mai", null, "Cũ", "Sót"), Match.sort(names.map { ch(it) }, noon).map { Match.parse(it.name, noon)?.home })
    }

    @Test fun recognisesUpdateNote() {
        assertEquals("30/12 10:07", M3uParser.updatedAt(ch("Updated 30/12 10:07")))
        assertNull(M3uParser.updatedAt(ch("Updated News TV")))
    }
}
