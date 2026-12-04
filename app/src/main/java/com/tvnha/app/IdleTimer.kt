package com.tvnha.app

import android.app.Activity
import android.content.Intent
import android.os.Handler
import android.os.Looper

/** Đếm thời gian không thao tác; quá thời gian cài đặt thì bật màn hình chờ. */
class IdleTimer(private val activity: Activity) {
    private val handler = Handler(Looper.getMainLooper())
    private var active = false
    private val fire = Runnable {
        if (active && !activity.isFinishing) {
            activity.startActivity(Intent(activity, ScreensaverActivity::class.java))
            @Suppress("DEPRECATION")
            activity.overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
        }
    }

    fun start() { active = true; reset() }

    fun stop() { active = false; handler.removeCallbacks(fire) }

    /** Gọi mỗi lần người dùng bấm phím / chạm. */
    fun reset() {
        handler.removeCallbacks(fire)
        val minutes = Prefs.screensaverMinutes
        if (active && minutes > 0) handler.postDelayed(fire, minutes * 60_000L)
    }
}
