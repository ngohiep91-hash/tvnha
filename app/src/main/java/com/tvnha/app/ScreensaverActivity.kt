package com.tvnha.app

import android.app.Activity
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import java.util.Calendar
import kotlin.random.Random

/**
 * Màn hình chờ: đồng hồ lớn + ngày + thời tiết.
 * - Có ảnh nền Bing: ảnh trôi/phóng chậm, 90 giây đổi ảnh (mờ dần), chữ đổi góc mỗi lần đổi ảnh.
 * - Nền đen (tắt ảnh nền hoặc chưa có ảnh): khối chữ dời chỗ mỗi 40 giây.
 * Cả hai cách đều để chống lưu ảnh trên tivi.
 */
class ScreensaverActivity : Activity() {
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var root: View
    private lateinit var block: LinearLayout
    private lateinit var captionBox: LinearLayout
    private lateinit var bgA: ImageView
    private lateinit var bgB: ImageView
    private lateinit var scrim: View
    private var front: ImageView? = null      // ảnh đang hiện
    private var hasWallpaper = false
    private var leftSide = true

    private val nextImage = object : Runnable {
        override fun run() {
            loadWallpaper()
            handler.postDelayed(this, IMAGE_MS)
        }
    }
    private val drift = object : Runnable {
        override fun run() {
            if (!hasWallpaper) driftBlock(animated = true)
            handler.postDelayed(this, 40_000)
        }
    }
    private val refresh = object : Runnable {
        override fun run() {
            updateDate()
            loadWeather()
            handler.postDelayed(this, 10 * 60_000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_screensaver)
        root = findViewById(R.id.root)
        block = findViewById(R.id.block)
        captionBox = findViewById(R.id.caption_box)
        bgA = findViewById(R.id.bg_a)
        bgB = findViewById(R.id.bg_b)
        scrim = findViewById(R.id.scrim)
        if (!Device.isTv(this)) Device.immersive(this, true)
        root.post { driftBlock(animated = false) }
    }

    override fun onResume() {
        super.onResume()
        handler.post(refresh)
        handler.postDelayed(drift, 40_000)
        if (Prefs.wallpaper) handler.post(nextImage)
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacksAndMessages(null)
    }

    // ---------- Ảnh nền ----------

    private fun loadWallpaper() {
        val w = resources.displayMetrics.widthPixels.coerceAtMost(1920)
        WallpaperRepo.next(this, w) { wp ->
            if (isFinishing || wp == null) return@next
            val incoming = if (front === bgA) bgB else bgA
            val outgoing = front
            incoming.setImageBitmap(wp.bitmap)
            kenBurns(incoming)
            incoming.animate().alpha(1f).setDuration(1500).start()
            outgoing?.let { o -> o.animate().alpha(0f).setDuration(1500).withEndAction { o.setImageDrawable(null) }.start() }
            front = incoming

            if (!hasWallpaper) {
                hasWallpaper = true
                scrim.animate().alpha(1f).setDuration(1500).start()
                setShadows(true)
            }
            leftSide = !leftSide
            placeForWallpaper(wp)
        }
    }

    /** Ảnh phóng và trôi rất chậm trong suốt thời gian hiển thị. */
    private fun kenBurns(v: ImageView) {
        v.animate().cancel()
        v.scaleX = 1.02f; v.scaleY = 1.02f
        v.translationX = 0f; v.translationY = 0f
        val dx = (Random.nextFloat() - 0.5f) * 0.06f * root.width
        val dy = (Random.nextFloat() - 0.5f) * 0.04f * root.height
        v.animate().scaleX(1.12f).scaleY(1.12f).translationX(dx).translationY(dy)
            .setDuration(IMAGE_MS + 3000).setInterpolator(LinearInterpolator()).start()
    }

    /** Đồng hồ ở góc dưới, mô tả ảnh ở góc đối diện; đổi bên mỗi lần đổi ảnh. */
    private fun placeForWallpaper(wp: Wallpaper) {
        val m = (48 * resources.displayMetrics.density).toInt()
        val side = if (leftSide) Gravity.START else Gravity.END
        val other = if (leftSide) Gravity.END else Gravity.START
        block.animate().alpha(0f).setDuration(500).withEndAction {
            block.x = 0f; block.y = 0f
            block.translationX = 0f; block.translationY = 0f
            block.layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or side).apply { setMargins(m, m, m, m) }
            block.gravity = side
            (block.getChildAt(2) as? LinearLayout)?.gravity = Gravity.CENTER_VERTICAL
            block.animate().alpha(1f).setDuration(500).start()

            findViewById<TextView>(R.id.caption).text = wp.caption
            findViewById<TextView>(R.id.credit).text = if (wp.credit.isNotBlank()) "© " + wp.credit.removePrefix("©").trim() else ""
            captionBox.visibility = if (wp.caption.isBlank()) View.GONE else View.VISIBLE
            captionBox.layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or other).apply { setMargins(m, m, m, m + (6 * resources.displayMetrics.density).toInt()) }
            captionBox.gravity = other
            (findViewById<TextView>(R.id.caption)).gravity = other
            (findViewById<TextView>(R.id.credit)).gravity = other
        }.start()
    }

    /** Bóng chữ nhẹ để đọc rõ trên ảnh sáng. */
    private fun setShadows(on: Boolean) {
        val r = if (on) 8f else 0f
        for (id in intArrayOf(R.id.clock, R.id.date, R.id.w_temp, R.id.w_text, R.id.w_sub, R.id.caption, R.id.credit)) {
            findViewById<TextView>(id).setShadowLayer(r, 0f, 1f, 0x99000000.toInt())
        }
    }

    // ---------- Nền đen: khối chữ dời chỗ ----------

    private fun driftBlock(animated: Boolean) {
        if (hasWallpaper) return
        val maxX = (root.width - block.width).coerceAtLeast(0)
        val maxY = (root.height - block.height).coerceAtLeast(0)
        val x = (maxX * (0.06f + Random.nextFloat() * 0.88f))
        val y = (maxY * (0.06f + Random.nextFloat() * 0.88f))
        if (!animated) { block.x = x; block.y = y; return }
        block.animate().alpha(0f).setDuration(600).withEndAction {
            block.x = x; block.y = y
            block.animate().alpha(1f).setDuration(600).start()
        }.start()
    }

    // ---------- Ngày & thời tiết ----------

    private fun updateDate() {
        val c = Calendar.getInstance()
        val thu = when (c.get(Calendar.DAY_OF_WEEK)) {
            Calendar.SUNDAY -> "Chủ nhật"; Calendar.MONDAY -> "Thứ Hai"; Calendar.TUESDAY -> "Thứ Ba"
            Calendar.WEDNESDAY -> "Thứ Tư"; Calendar.THURSDAY -> "Thứ Năm"; Calendar.FRIDAY -> "Thứ Sáu"
            else -> "Thứ Bảy"
        }
        findViewById<TextView>(R.id.date).text =
            "$thu, ${c.get(Calendar.DAY_OF_MONTH)} tháng ${c.get(Calendar.MONTH) + 1}"
    }

    private fun loadWeather() {
        WeatherRepo.get { w ->
            if (isFinishing) return@get
            val box = findViewById<View>(R.id.weather)
            if (w == null) { box.visibility = View.GONE; return@get }
            box.visibility = View.VISIBLE
            findViewById<ImageView>(R.id.w_icon).setImageResource(WeatherRepo.icon(w.code, w.isDay))
            findViewById<TextView>(R.id.w_temp).text = "${w.temp}°"
            findViewById<TextView>(R.id.w_text).text = "${WeatherRepo.text(w.code)} · ${w.city}"
            findViewById<TextView>(R.id.w_sub).text = listOfNotNull(
                if (w.high != null && w.low != null) "Cao ${w.high}° · Thấp ${w.low}°" else null,
                w.humidity?.let { "Độ ẩm $it%" },
            ).joinToString("  ·  ")
        }
    }

    // Bấm phím bất kỳ / chạm: thoát màn hình chờ
    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        if (e.action == KeyEvent.ACTION_UP) finish()
        return true
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (ev.action == MotionEvent.ACTION_UP) finish()
        return true
    }

    override fun finish() {
        super.finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
    }

    private companion object {
        const val IMAGE_MS = 90_000L
    }
}
