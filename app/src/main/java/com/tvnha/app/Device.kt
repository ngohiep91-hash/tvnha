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

    /**
     * Tivi: quy mọi màn hình về bề ngang 960dp (chuẩn Android TV). Nhiều tivi / box 720p báo sai mật độ
     * (640dp, 853dp…) làm chữ và nút to quá, đè lên nhau. null = màn hình đã đúng cỡ hoặc là điện thoại.
     */
    fun tvConfig(c: Context): Configuration? {
        if (isPortrait(c) || !isTv(c) && c.packageManager.hasSystemFeature(PackageManager.FEATURE_TOUCHSCREEN)) return null
        val m = c.resources.displayMetrics
        val dpi = m.widthPixels * 160 / 960
        if (dpi <= 0 || dpi == m.densityDpi) return null
        return Configuration().apply {
            fontScale = c.resources.configuration.fontScale
            densityDpi = dpi
            screenWidthDp = m.widthPixels * 160 / dpi
            screenHeightDp = m.heightPixels * 160 / dpi
            smallestScreenWidthDp = minOf(screenWidthDp, screenHeightDp)
        }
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

/** Màn hình dùng tỉ lệ tivi chung ([Device.tvConfig]): HD 1280x720 trở lên đều hiện như nhau. */
abstract class TvActivity : Activity() {
    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        Device.tvConfig(base)?.let(::applyOverrideConfiguration)
    }
}
