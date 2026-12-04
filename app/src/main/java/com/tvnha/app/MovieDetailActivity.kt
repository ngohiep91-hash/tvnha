package com.tvnha.app

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView

/** Trang chi tiết phim: ảnh nền, poster, thông tin, nút Xem ngay, danh sách tập. */
class MovieDetailActivity : Activity() {
    private var detail: MovieDetail? = null
    private lateinit var episodesRv: RecyclerView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_movie_detail)
        episodesRv = findViewById(R.id.episodes)
        episodesRv.layoutManager = GridLayoutManager(this, 5)
        findViewById<View>(R.id.poster).parent.let { (it as View).apply { outlineProvider = ViewOutlineProvider.BACKGROUND; clipToOutline = true } }

        val src = MovieSession.source
        val id = intent.getStringExtra("id")
        if (src == null || id == null) { finish(); return }

        val play = findViewById<TextView>(R.id.btn_play)
        play.visibility = View.INVISIBLE
        findViewById<View>(R.id.loading).visibility = View.VISIBLE
        Ui.focusScale(play)

        Bg.run({ src.detail(id) }) { r ->
            if (isFinishing) return@run
            findViewById<View>(R.id.loading).visibility = View.GONE
            r.onSuccess { bind(it) }.onFailure {
                Toast.makeText(this, "Không tải được phim: ${it.message}", Toast.LENGTH_LONG).show()
                finish()
            }
        }
    }

    private fun bind(d: MovieDetail) {
        detail = d
        val m = d.movie
        findViewById<TextView>(R.id.title).text = m.title
        findViewById<TextView>(R.id.meta).text = (listOfNotNull(m.year?.toString(), m.badge) + d.genres.take(3)).joinToString("  ·  ")
        findViewById<TextView>(R.id.desc).text = d.description
        ImageLoader.load(findViewById(R.id.poster), m.poster, 360)
        ImageLoader.load(findViewById(R.id.backdrop), m.backdrop ?: m.poster, 640)

        val play = findViewById<TextView>(R.id.btn_play)
        if (d.episodes.isEmpty()) {
            play.visibility = View.GONE
            findViewById<TextView>(R.id.ep_label).text = "Phim này chưa có link phát"
            return
        }
        play.visibility = View.VISIBLE
        play.setOnClickListener { playAt(0) }
        play.requestFocus()

        val multi = d.episodes.size > 1
        findViewById<View>(R.id.ep_label).visibility = if (multi) View.VISIBLE else View.GONE
        episodesRv.visibility = if (multi) View.VISIBLE else View.GONE
        if (multi) episodesRv.adapter = EpisodeAdapter(d.episodes)
    }

    private fun playAt(i: Int) {
        val d = detail ?: return
        PlaySession.list = d.episodes.map {
            Channel(name = if (d.episodes.size > 1) "${d.movie.title} · ${it.name}" else d.movie.title,
                url = it.url, logo = null, group = "", referer = it.referer, userAgent = it.userAgent)
        }
        PlaySession.index = i
        startActivity(Intent(this, PlayerActivity::class.java))
    }

    private inner class EpisodeAdapter(val eps: List<Episode>) : RecyclerView.Adapter<EpisodeAdapter.VH>() {
        inner class VH(v: View) : RecyclerView.ViewHolder(v)

        override fun onCreateViewHolder(p: ViewGroup, t: Int) =
            VH(LayoutInflater.from(p.context).inflate(R.layout.item_episode, p, false))

        override fun getItemCount() = eps.size

        override fun onBindViewHolder(h: VH, pos: Int) {
            (h.itemView as TextView).text = eps[pos].name
            h.itemView.setOnClickListener { playAt(h.bindingAdapterPosition) }
        }
    }
}
