package com.tvnha.app

import android.app.Activity
import android.app.UiModeManager
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.view.View

object Device {
    /** Đang chạy trên tivi / TV box (điều khiển bằng remote)? */
    fun isTv(c: Context): Boolean {
        val ui = c.getSystemService(Context.UI_MODE_SERVICE) as UiModeManager
        return ui.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION ||
            c.packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)
    }

    fun isPortrait(c: Context) = c.resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT

    /** Ẩn thanh trạng thái + thanh điều hướng (xem video toàn màn hình trên điện thoại). */
    @Suppress("DEPRECATION")
    fun immersive(a: Activity, on: Boolean) {
        a.window.decorView.systemUiVisibility = if (on) {
            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
        } else 0
    }
}
