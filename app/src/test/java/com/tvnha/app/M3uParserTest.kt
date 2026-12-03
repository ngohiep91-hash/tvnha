package com.tvnha.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class M3uParserTest {
    @Test fun parsesAttributesHeadersAndPipes() {
        val text = """
            #EXTM3U
            #EXTINF:-1 tvg-logo="http://l/a.png" group-title="Nhóm A, B" , 20:00 ⚽ A vs B, lượt về [FHD]
            #EXTVLCOPT:http-referrer=https://ref.example/
            #EXTVLCOPT:http-user-agent=UA/1
            https://cdn.example/a/playlist.m3u8

            #EXTM3U
            #EXTINF:-1,Kênh 2
            http://x/2.m3u8|Referer=https://r2/&User-Agent=UA2
        """.trimIndent()
        val l = M3uParser.parse(text)
        assertEquals(2, l.size)
        assertEquals("20:00 ⚽ A vs B, lượt về [FHD]", l[0].name)
        assertEquals("Nhóm A, B", l[0].group)
        assertEquals("http://l/a.png", l[0].logo)
        assertEquals("https://ref.example/", l[0].referer)
        assertEquals("UA/1", l[0].userAgent)
        assertEquals("http://x/2.m3u8", l[1].url)
        assertEquals("https://r2/", l[1].referer)
        assertEquals("UA2", l[1].userAgent)
        assertEquals("", l[1].group)
    }

    @Test fun parsesRealFileIfProvided() {
        val path = System.getenv("M3U_SAMPLE") ?: return
        val l = M3uParser.parse(File(path).readText())
        println("channels=${l.size} groups=${l.map { it.group }.distinct().size} withReferer=${l.count { it.referer != null }}")
        println(l.take(2).joinToString("\n"))
        assertTrue(l.size > 100)
        assertTrue(l.all { it.url.startsWith("http") || it.url.startsWith("rtmp") })
    }
}
