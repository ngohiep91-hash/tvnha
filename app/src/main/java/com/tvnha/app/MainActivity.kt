package com.tvnha.app

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.TextView
import java.util.Calendar

class MainActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        bind(R.id.card_youtube, YouTubeActivity::class.java)
        bind(R.id.card_iptv, IptvActivity::class.java)
        bind(R.id.btn_settings, SettingsActivity::class.java)
        bind(R.id.card_movies, MoviesActivity::class.java)
        if (!Features.MOVIES) findViewById<View>(R.id.card_movies).visibility = View.GONE
        // Mẹo về remote chỉ hiện trên tivi
        if (!Device.isTv(this)) findViewById<View>(R.id.tip).visibility = View.GONE
        findViewById<View>(R.id.card_youtube).requestFocus()
    }

    override fun onResume() {
        super.onResume()
        val h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        findViewById<TextView>(R.id.greeting).text = when (h) {
            in 5..10 -> "Chào buổi sáng"
            in 11..13 -> "Chào buổi trưa"
            in 14..17 -> "Chào buổi chiều"
            else -> "Chào buổi tối"
        }
    }

    private fun bind(id: Int, target: Class<out Activity>) {
        val v = findViewById<View>(id)
        v.setOnClickListener { startActivity(Intent(this, target)) }
        Ui.focusScale(v)
    }
}
