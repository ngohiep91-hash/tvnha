package com.tvnha.app

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.TextView
import java.util.Calendar

class MainActivity : TvActivity() {
    private val idle = IdleTimer(this)

    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean { idle.reset(); return super.dispatchKeyEvent(event) }
    override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean { idle.reset(); return super.dispatchTouchEvent(ev) }
    override fun onPause() { super.onPause(); idle.stop(); sky?.removeCallbacks(skyTick) }

    /** Trang chính tivi: trời + bốn căn nhà. Màn dọc (điện thoại) vẫn là các ô như cũ -> null. */
    private var sky: SkyView? = null
    private val houses = intArrayOf(R.id.card_youtube, R.id.card_music, R.id.card_iptv, R.id.card_movies)
    private val skyTick: Runnable = object : Runnable {
        override fun run() { showSky(); sky?.postDelayed(this, 5 * 60_000L) }
    }

    private fun showSky() {
        val v = sky ?: return
        val now = Calendar.getInstance()
        v.show(now.get(Calendar.HOUR_OF_DAY) + now.get(Calendar.MINUTE) / 60f, WeatherRepo.peek()?.takeIf { Prefs.weatherEnabled }?.code ?: 0)
        findViewById<SidewalkView>(R.id.sidewalk).sky = v.sky
        for (id in houses) findViewById<View>(id).background?.invalidateSelf()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        sky = findViewById<SkyView>(R.id.sky)?.also { v ->
            val d = resources.displayMetrics.density
            // Điện thoại xoay ngang thấp hơn tivi nhiều: nhà lùn lại để không đè đồng hồ
            val h = (minOf(330f, resources.configuration.screenHeightDp * 0.62f) * d).toInt()
            houses.forEachIndexed { i, id ->
                findViewById<View>(id).apply {
                    background = HouseDrawable(d, i) { v.sky }
                    layoutParams.height = h
                    setPadding(0, h - ((HouseDrawable.STREET + HouseDrawable.SHOP - 8) * d).toInt(), 0, (HouseDrawable.STREET * d).toInt())
                }
            }
        }
        bind(R.id.card_youtube, YouTubeActivity::class.java)
        findViewById<View>(R.id.card_music).let { v ->
            // Tivi: màn nhạc riêng điều khiển bằng remote; điện thoại: music.youtube.com (bản di động dùng tốt)
            v.setOnClickListener {
                startActivity(if (Device.isTv(this)) Intent(this, MusicActivity::class.java)
                else Intent(this, YouTubeActivity::class.java).putExtra(YouTubeActivity.EXTRA_MUSIC, true))
            }
            if (sky == null) Ui.focusScale(v)
        }
        bind(R.id.card_iptv, IptvActivity::class.java)
        bind(R.id.card_movies, MoviesActivity::class.java)
        bind(R.id.btn_settings, SettingsActivity::class.java)
        findViewById<View>(R.id.card_youtube).requestFocus()
        Updater.check(this)
    }

    override fun onResume() {
        super.onResume()
        idle.start()
        sky?.removeCallbacks(skyTick)
        skyTick.run()
        val h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        val hello = when (h) {
            in 5..10 -> "Chào buổi sáng"
            in 11..13 -> "Chào buổi trưa"
            in 14..17 -> "Chào buổi chiều"
            else -> "Chào buổi tối"
        }
        val greeting = findViewById<TextView>(R.id.greeting)
        greeting.text = withWeather(hello, WeatherRepo.peek())
        WeatherRepo.get { w -> if (!isFinishing) { greeting.text = withWeather(hello, w); showSky() } }
    }

    private fun withWeather(hello: String, w: WeatherNow?) =
        if (w == null || !Prefs.weatherEnabled) hello
        else "$hello. ${w.city} ${w.temp}°, ${WeatherRepo.text(w.code).replaceFirstChar { it.lowercase() }}"

    private fun bind(id: Int, target: Class<out Activity>) {
        val v = findViewById<View>(id)
        v.setOnClickListener { startActivity(Intent(this, target)) }
        // Nhà liền vách: phóng to sẽ đè nhà bên, đã có đèn sáng báo mục đang chọn
        if (sky == null || id !in houses) Ui.focusScale(v)
    }
}
