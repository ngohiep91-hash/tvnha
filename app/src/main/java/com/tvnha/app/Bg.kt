package com.tvnha.app

import android.os.Handler
import android.os.Looper
import java.util.concurrent.Executors

/** Chạy việc nặng ở luồng nền, trả kết quả về luồng giao diện. */
object Bg {
    private val exec = Executors.newFixedThreadPool(2)
    private val main = Handler(Looper.getMainLooper())

    fun <T> run(work: () -> T, done: (Result<T>) -> Unit) {
        exec.execute {
            val r = runCatching(work)
            main.post { done(r) }
        }
    }
}
