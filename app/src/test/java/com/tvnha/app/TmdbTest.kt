package com.tvnha.app

import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class TmdbTest {
    @Test fun switchesHostOnlyWhenUnreachable() {
        val tried = ArrayList<String>()
        assertEquals("ok b", Tmdb.tryHosts(listOf("a", "b")) { tried += it; if (it == "a") throw IOException("refused") else "ok $it" })
        assertEquals(listOf("a", "b"), tried)
        tried.clear()
        val e = assertThrows(IOException::class.java) { Tmdb.tryHosts(listOf("a", "b")) { tried += it; throw IOException("HTTP 404") } }
        assertEquals("HTTP 404", e.message)
        assertEquals(listOf("a"), tried)
    }

    @Test fun applyingTwiceKeepsSourceFallback() {
        val m = Movie("x", "Tên nguồn", "p0", "b0", 2024, null, null)
        val once = Tmdb.withInfo(m, Tmdb.Info("Tên TMDB", "p1", null))
        assertEquals("Tên TMDB", once.title)
        assertEquals("p0", once.posterFallback)
        assertEquals("b0", once.backdrop)
        assertEquals(once, Tmdb.withInfo(once, Tmdb.Info("Tên TMDB", "p1", null)))
    }
}
