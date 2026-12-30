package com.tvnha.app

import android.annotation.SuppressLint
import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Typeface
import android.text.TextUtils
import android.transition.AutoTransition
import android.transition.TransitionManager
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * Màn đang phát nhạc: nền loang theo màu ảnh bìa. Có lời: bìa + tên bài xếp dọc bên trái, lời chạy bên phải.
 * Không có lời: bìa lớn bên trái, tên bài chữ to bên cạnh. Chỉ để nhìn — điều khiển vẫn là thanh của PlayerView nằm đè lên trên.
 */
@SuppressLint("ViewConstructor")
class NowPlaying(a: Activity) : FrameLayout(a) {
    private val backdrop = ImageView(a).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
    private val cover = ImageView(a).apply { scaleType = ImageView.ScaleType.CENTER_CROP; setBackgroundColor(0x22FFFFFF) }
    private val title = label(26f, Color.WHITE, 2).apply { setTypeface(typeface, Typeface.BOLD) }
    private val artist = label(18f, 0xCCFFFFFF.toInt(), 1)
    private val bar = View(a).apply { setBackgroundColor(Color.WHITE); pivotX = 0f; scaleX = 0f }
    private val elapsed = label(14f, 0xB3FFFFFF.toInt(), 1).apply { fontFeatureSettings = "tnum" }
    private val total = label(14f, 0xB3FFFFFF.toInt(), 1).apply { fontFeatureSettings = "tnum" }
    private val time = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; visibility = View.INVISIBLE }
    private val next = label(15f, 0xB3FFFFFF.toInt(), 1)
    private val status = label(14f, 0xB3FFFFFF.toInt(), 1)
    private val song = LinearLayout(a)
    private val text = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
    private val words = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
    /** Không nhận chạm: chạm vào lời vẫn mở thanh điều khiển như chạm chỗ khác. */
    private val scroll = @SuppressLint("ClickableViewAccessibility") object : ScrollView(a) {
        override fun onInterceptTouchEvent(ev: MotionEvent) = false
        override fun onTouchEvent(ev: MotionEvent) = false
    }
    private var lines: List<Lyrics.Line> = emptyList()
    private var current = -1
    // Màn luôn nằm ngang, nhưng điện thoại có thể còn đang dọc lúc tạo màn này
    private val h = resources.displayMetrics.run { minOf(widthPixels, heightPixels) }

    init {
        descendantFocusability = FOCUS_BLOCK_DESCENDANTS
        setBackgroundColor(Color.BLACK)
        addView(backdrop, LayoutParams(MATCH, MATCH))
        addView(View(a).apply { setBackgroundColor(0xA6000000.toInt()) }, LayoutParams(MATCH, MATCH))

        cover.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(v: View, o: Outline) = o.setRoundRect(0, 0, v.width, v.height, dp(14).toFloat())
        }
        cover.clipToOutline = true
        time.addView(FrameLayout(a).apply { setBackgroundColor(0x40FFFFFF); addView(bar, LayoutParams(MATCH, MATCH)) }, LinearLayout.LayoutParams(MATCH, dp(3)))
        time.addView(LinearLayout(a).apply {
            addView(elapsed, LinearLayout.LayoutParams(0, WRAP, 1f))
            addView(total)
        }, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(6) })
        text.addView(title)
        text.addView(artist, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(4) })
        text.addView(time, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(16) })
        text.addView(next, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(12) })
        song.addView(cover)
        song.addView(text)
        scroll.apply {
            isVerticalScrollBarEnabled = false
            isVerticalFadingEdgeEnabled = true
            setFadingEdgeLength(h / 5)
            visibility = View.GONE
            // Đệm nửa màn hình để câu đầu và câu cuối cũng cuộn được vào giữa
            words.setPadding(0, h / 2, 0, h / 2)
            addView(words)
        }
        addView(LinearLayout(a).apply {
            setPadding(dp(48), 0, dp(48), 0)
            addView(song, LinearLayout.LayoutParams(0, MATCH, 1f))
            addView(scroll, LinearLayout.LayoutParams(0, MATCH, 1.5f).apply { marginStart = dp(56) })
            arrange(false)
        }, LayoutParams(MATCH, MATCH))
        addView(status, LayoutParams(WRAP, WRAP, Gravity.TOP or Gravity.START).apply { setMargins(dp(48), dp(27), 0, 0) })
    }

    /** Xếp bìa + tên bài theo việc có lời hay không. */
    private fun arrange(hasLyrics: Boolean) {
        val size = if (hasLyrics) h * 44 / 100 else h * 56 / 100
        song.orientation = if (hasLyrics) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
        song.gravity = Gravity.CENTER_VERTICAL
        cover.layoutParams = LinearLayout.LayoutParams(size, size)
        text.layoutParams = LinearLayout.LayoutParams(if (hasLyrics) size else MATCH, WRAP).apply {
            if (hasLyrics) topMargin = dp(20) else marginStart = dp(40)
        }
        title.textSize = if (hasLyrics) 24f else 38f
        scroll.visibility = if (hasLyrics) View.VISIBLE else View.GONE
    }

    /** Bài kế + các chế độ đang bật (đổi được giữa bài). */
    fun info(nextName: String?, modes: String) {
        next.text = nextName?.let { "Tiếp theo: $it" }.orEmpty()
        status.text = modes
    }

    fun song(name: String, by: String) {
        title.text = name
        artist.text = by
        cover.setImageDrawable(null)
        backdrop.setImageDrawable(null)
        lyrics(emptyList())
    }

    fun artist(by: String) { artist.text = by }

    fun cover(bmp: Bitmap) {
        cover.setImageBitmap(bmp)
        backdrop.setImageBitmap(blur(bmp))
    }

    fun lyrics(l: List<Lyrics.Line>) {
        // Lời về sau khi bài đã phát: bìa trượt sang chỗ mới thay vì nhảy
        if (l.isNotEmpty() || lines.isNotEmpty()) TransitionManager.beginDelayedTransition(this, AutoTransition().setDuration(300))
        lines = l
        current = -1
        words.removeAllViews()
        l.forEach { line ->
            words.addView(label(26f, Color.WHITE, 4).apply {
                text = line.text.ifEmpty { "♪" }
                setTypeface(typeface, Typeface.BOLD)
                setPadding(0, dp(9), 0, dp(9))
                alpha = DIM
            })
        }
        scroll.scrollTo(0, 0)
        arrange(l.isNotEmpty())
    }

    /** Gọi đều đặn khi đang phát: chạy thanh thời gian, sáng câu đang hát và cuộn nó vào giữa. */
    fun update(pos: Long, dur: Long) {
        // Radio không có thời lượng: giấu thanh nhưng giữ chỗ
        time.visibility = if (dur > 0) View.VISIBLE else View.INVISIBLE
        if (dur > 0) {
            bar.scaleX = (pos.toFloat() / dur).coerceIn(0f, 1f)
            clock(elapsed, pos)
            clock(total, dur)
        }
        val i = lines.indexOfLast { it.at <= pos }
        if (i == current) return
        words.getChildAt(current)?.animate()?.alpha(DIM)?.setDuration(250)?.start()
        current = i
        val v = words.getChildAt(i) ?: return
        v.animate().alpha(1f).setDuration(250).start()
        // post: lời vừa thêm vào thì chờ xếp chỗ xong mới biết vị trí
        scroll.post { scroll.smoothScrollTo(0, v.top + v.height / 2 - scroll.height / 2) }
    }

    private fun clock(v: TextView, ms: Long) {
        val t = android.text.format.DateUtils.formatElapsedTime(ms / 1000)
        if (v.text.toString() != t) v.text = t
    }

    private fun label(size: Float, color: Int, max: Int) = TextView(context).apply {
        textSize = size
        setTextColor(color)
        maxLines = max
        ellipsize = TextUtils.TruncateAt.END
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    companion object {
        /** Thu nhỏ còn 16px rồi phóng kín màn hình = nền loang màu, chạy được cả máy cũ không có RenderEffect. */
        fun blur(bmp: Bitmap): Bitmap = Bitmap.createScaledBitmap(Bitmap.createScaledBitmap(bmp, 64, 64, true), 16, 16, true)

        private const val DIM = 0.5f
        private const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
        private const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
    }
}
