package com.tvnha.app

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.TextView
import java.util.Calendar

class MainActivity : Activity() {
    private val idle = IdleTimer(this)

    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean { idle.reset(); return super.dispatchKeyEvent(event) }
    override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean { idle.reset(); return super.dispatchTouchEvent(ev) }
    override fun onPause() { super.onPause(); idle.stop() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        bind(R.id.card_youtube, YouTubeActivity::class.java)
        findViewById<View>(R.id.card_music).let { v ->
            // Tivi: màn nhạc riêng điều khiển bằng remote; điện thoại: music.youtube.com (bản di động dùng tốt)
            v.setOnClickListener {
                startActivity(if (Device.isTv(this)) Intent(this, MusicActivity::class.java)
                else Intent(this, YouTubeActivity::class.java).putExtra(YouTubeActivity.EXTRA_MUSIC, true))
            }
            Ui.focusScale(v)
        }
        bind(R.id.card_iptv, IptvActivity::class.java)
        bind(R.id.card_movies, MoviesActivity::class.java)
        bind(R.id.btn_settings, SettingsActivity::class.java)
        // Mẹo về remote chỉ hiện trên tivi
        // và chỉ tới khi đã mở YouTube lần đầu (lúc đó app đã nhắc trong YouTube) — màn chính gọn hơn
        if (!Device.isTv(this) || Prefs.ytHintShown) findViewById<View>(R.id.tip).visibility = View.GONE
        findViewById<View>(R.id.card_youtube).requestFocus()
        Updater.check(this)
    }

    override fun onResume() {
        super.onResume()
        idle.start()
        val h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        val hello = when (h) {
            in 5..10 -> "Chào buổi sáng"
            in 11..13 -> "Chào buổi trưa"
            in 14..17 -> "Chào buổi chiều"
            else -> "Chào buổi tối"
        }
        val greeting = findViewById<TextView>(R.id.greeting)
        greeting.text = withWeather(hello, WeatherRepo.peek())
        WeatherRepo.get { w -> if (!isFinishing) greeting.text = withWeather(hello, w) }
    }

    private fun withWeather(hello: String, w: WeatherNow?) =
        if (w == null || !Prefs.weatherEnabled) hello
        else "$hello  ·  ${w.temp}° ${WeatherRepo.text(w.code)}  ·  ${w.city}"

    private fun bind(id: Int, target: Class<out Activity>) {
        val v = findViewById<View>(id)
        v.setOnClickListener { startActivity(Intent(this, target)) }
        Ui.focusScale(v)
    }
}
