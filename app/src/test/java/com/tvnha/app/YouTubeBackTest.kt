package com.tvnha.app

import com.tvnha.app.YouTubeActivity.Back
import org.junit.Assert.assertEquals
import org.junit.Test

class YouTubeBackTest {
    private fun at(url: String, again: Boolean = false) = YouTubeActivity.backAction(url, again)

    @Test fun back() {
        val tv = "https://www.youtube.com/tv"
        for (root in listOf(tv, "$tv#", "$tv#/", "$tv#/?launch=menu")) {
            assertEquals(root, Back.ROOT, at(root))
            assertEquals(root, Back.EXIT, at(root, again = true))
        }
        assertEquals(Back.PAGE, at("$tv#/watch", again = true))
        assertEquals(Back.PAGE, at("$tv#/search"))
        assertEquals(Back.WEB, at("https://accounts.google.com/signin"))
        assertEquals(Back.EXIT, at("chrome-error://chromewebdata/"))
    }
}
