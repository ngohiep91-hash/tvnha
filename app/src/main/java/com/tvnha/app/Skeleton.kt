package com.tvnha.app

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.animation.AlphaAnimation
import android.view.animation.Animation
import androidx.recyclerview.widget.RecyclerView

/** Khung chờ nhấp nháy nhẹ, lệch nhịp theo từng dòng cho cảm giác "sóng". */
class SkeletonAdapter(private val layout: Int, private val count: Int) : RecyclerView.Adapter<SkeletonAdapter.VH>() {
    class VH(v: View) : RecyclerView.ViewHolder(v)

    // Độ dài thanh chữ thay đổi theo dòng để trông tự nhiên
    private val widths = intArrayOf(140, 110, 160, 96, 128, 150, 104, 136)

    override fun onCreateViewHolder(p: ViewGroup, t: Int) =
        VH(LayoutInflater.from(p.context).inflate(layout, p, false))

    override fun getItemCount() = count

    override fun onBindViewHolder(h: VH, pos: Int) {
        val d = h.itemView.resources.displayMetrics.density
        h.itemView.findViewById<View>(R.id.bar)?.let { it.layoutParams.width = (widths[pos % widths.size] * d).toInt() }
        h.itemView.findViewById<View>(R.id.bar2)?.let { it.layoutParams.width = ((widths[(pos + 3) % widths.size] - 30) * d).toInt() }
        h.itemView.startAnimation(AlphaAnimation(1f, 0.35f).apply {
            duration = 700
            startOffset = (pos % 8) * 90L
            repeatMode = Animation.REVERSE
            repeatCount = Animation.INFINITE
        })
    }

    override fun onViewRecycled(h: VH) { h.itemView.clearAnimation() }
}
