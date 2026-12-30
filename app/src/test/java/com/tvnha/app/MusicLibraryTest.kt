package com.tvnha.app

import org.junit.Assert.assertArrayEquals
import org.junit.Test
import java.io.File
import java.net.ServerSocket
import kotlin.concurrent.thread
import kotlin.random.Random

class MusicLibraryTest {
    /** Tải theo khúc: ghép lại phải đúng từng byte, kể cả khúc cuối bị lẻ. */
    @Test fun fetchJoinsChunks() {
        val data = Random(1).nextBytes(2 * 1024 * 1024 + 123)
        val server = ServerSocket(0)
        thread(isDaemon = true) {
            while (true) server.accept().use { s ->
                val req = s.getInputStream().bufferedReader()
                val head = generateSequence { req.readLine()?.takeIf { it.isNotEmpty() } }.toList()
                val (from, to) = head.first { it.startsWith("Range:") }.substringAfter("bytes=").split('-').map { it.toInt() }
                val end = minOf(to, data.size - 1)
                s.getOutputStream().apply {
                    write("HTTP/1.1 206 Partial\r\nContent-Range: bytes $from-$end/${data.size}\r\nContent-Length: ${end - from + 1}\r\nConnection: close\r\n\r\n".toByteArray())
                    write(data, from, end - from + 1)
                    flush()
                }
            }
        }
        val f = File.createTempFile("song", ".m4a")
        try {
            MusicLibrary.fetch("http://127.0.0.1:${server.localPort}/a", f)
            assertArrayEquals(data, f.readBytes())
        } finally { f.delete(); server.close() }
    }
}

class InterleaveTest {
    private fun s(id: String) = Yt.Song(id, "", 1, null, id)

    @Test fun takesTurnsWithoutDuplicates() {
        val r = Yt.interleave(listOf(listOf(s("a"), s("b"), s("c")), emptyList(), listOf(s("x"), s("a"))))
        org.junit.Assert.assertEquals(listOf("a", "x", "b", "c"), r.map { it.url })
    }
}
