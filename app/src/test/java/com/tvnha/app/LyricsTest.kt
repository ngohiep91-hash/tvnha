package com.tvnha.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricsTest {
    @Test fun parseLrc() {
        val l = Lyrics.parse("[ar: Ai đó]\n[00:12.50]Câu một\n[00:20]\n[01:02.345][00:30.00]Điệp khúc\nkhông có mốc")
        assertEquals(
            listOf(Lyrics.Line(12_500, "Câu một"), Lyrics.Line(20_000, ""), Lyrics.Line(30_000, "Điệp khúc"), Lyrics.Line(62_345, "Điệp khúc")), l)
    }

    @Test fun cleanTitle() {
        assertEquals("Lạc Trôi", Lyrics.clean("Lạc Trôi (Official Music Video)"))
        assertEquals("Bài hát", Lyrics.clean("Bài hát [feat. Ai đó]"))
        assertEquals("Em (Của Ngày Hôm Qua)", Lyrics.clean("Em (Của Ngày Hôm Qua)"))
    }

    @Test fun songNameFromVideoTitle() {
        assertEquals("Vị nhà", Lyrics.songName("Đen - Vị nhà (M/V)", "Đen Vâu"))
        assertEquals("Đưa Nhau Đi Trốn", Lyrics.songName("Đen - Đưa Nhau Đi Trốn ft. Linh Cáo [M/V]", "Đen Vâu"))
        assertEquals("CHÚNG TA CỦA TƯƠNG LAI", Lyrics.songName("SƠN TÙNG M-TP | CHÚNG TA CỦA TƯƠNG LAI | OFFICIAL MUSIC VIDEO", "Sơn Tùng M-TP"))
        assertEquals("Lạc Trôi", Lyrics.songName("Lạc Trôi", "Sơn Tùng M-TP"))
        assertEquals("Như Quỳnh", Lyrics.songName("Như Quỳnh", "Như Quỳnh"))
    }

    @Test fun artistMatch() {
        assertTrue(Lyrics.sameArtist("Sơn Tùng M-TP Official", "Sơn Tùng MTP"))
        assertFalse(Lyrics.sameArtist("Đen", "Mỹ Tâm"))
        assertFalse(Lyrics.sameArtist("", "Mỹ Tâm"))
    }
}
