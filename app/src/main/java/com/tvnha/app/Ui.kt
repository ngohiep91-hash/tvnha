package com.tvnha.app

import android.view.View
import android.view.ViewGroup
import android.widget.AbsListView
import android.widget.HorizontalScrollView
import android.widget.ScrollView
import androidx.recyclerview.widget.RecyclerView

object Ui {
    /** Phóng to khi chọn: nhanh lúc đầu, chậm dần lúc cuối — mềm như Apple TV. */
    const val FOCUS_MS = 180L
    val focusEase = android.view.animation.DecelerateInterpolator(2f)

    fun focusScale(v: View, scale: Float = 1.06f) {
        v.setOnFocusChangeListener { view, has ->
            if (has) unclip(view)
            val s = if (has) scale else 1f
            view.animate().scaleX(s).scaleY(s).setDuration(FOCUS_MS).setInterpolator(focusEase).start()
        }
    }

    /**
     * Nút phóng to khi được chọn sẽ bị khung cha cắt mất viền (mặc định Android cắt
     * mọi thứ tràn khỏi khung). Bỏ việc cắt ở các khung cha, dừng ở danh sách cuộn
     * đầu tiên — danh sách cuộn vẫn phải cắt để nội dung không đè lên phần khác,
     * chỉ cho phép vẽ tràn vào vùng đệm (padding) của nó.
     */
    fun unclip(v: View) {
        if (v.getTag(R.id.tag_unclipped) == true) return
        v.setTag(R.id.tag_unclipped, true)
        var p = v.parent
        while (p is ViewGroup && p.id != android.R.id.content) {
            p.clipToPadding = false
            if (p is RecyclerView || p is ScrollView || p is HorizontalScrollView || p is AbsListView) break
            p.clipChildren = false
            p = p.parent
        }
    }

    /** Ô nhập trong hộp thoại: khối xám bo tròn thay cho gạch chân mặc định. */
    fun field(e: android.widget.EditText): android.widget.EditText = e.apply {
        val d = resources.displayMetrics.density
        setBackgroundResource(R.drawable.dialog_field_bg)
        setTextColor(0xFFF2F2F2.toInt())
        setHintTextColor(0xFF6E6E73.toInt())
        textSize = 16f
        setPadding((16 * d).toInt(), (13 * d).toInt(), (16 * d).toInt(), (13 * d).toInt())
        layoutParams = android.widget.LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { setMargins(0, (6 * d).toInt(), 0, (6 * d).toInt()) }
    }

    private var lastToast: android.widget.Toast? = null

    /**
     * Thông báo nhỏ kiểu Apple TV: viên thuốc tối ở giữa phía dưới, cùng một kiểu trên mọi máy
     * (Toast mặc định mỗi hãng một kiểu). Thông báo mới thay ngay thông báo cũ, không xếp hàng.
     */
    fun toast(c: android.content.Context, msg: CharSequence?, long: Boolean = false) {
        val ctx = c.applicationContext
        val d = ctx.resources.displayMetrics.density
        val tv = android.widget.TextView(ctx).apply {
            text = msg
            setTextColor(0xFFF2F2F2.toInt())
            textSize = 15f
            gravity = android.view.Gravity.CENTER
            maxWidth = (560 * d).toInt()
            setBackgroundResource(R.drawable.toast_bg)
            setPadding((22 * d).toInt(), (12 * d).toInt(), (22 * d).toInt(), (12 * d).toInt())
        }
        lastToast?.cancel()
        lastToast = android.widget.Toast(ctx).apply {
            @Suppress("DEPRECATION")
            view = tv
            duration = if (long) android.widget.Toast.LENGTH_LONG else android.widget.Toast.LENGTH_SHORT
            setGravity(android.view.Gravity.BOTTOM or android.view.Gravity.CENTER_HORIZONTAL, 0, (48 * d).toInt())
            show()
        }
    }
}

/**
 * Vòng xoay "đang tải" giữa màn hình khi chờ video.
 * Chỉ hiện nếu phải chờ quá 300 ms (tránh nháy khi tải nhanh); [timeoutMs] > 0 thì tự ẩn
 * sau khoảng đó — dùng cho trình phát web, nơi không chắc nhận được tín hiệu "đã phát".
 */
class Loader(private val view: View, private val timeoutMs: Long = 0) {
    private val hide = Runnable { view.visibility = View.GONE }
    private val show = Runnable {
        view.visibility = View.VISIBLE
        if (timeoutMs > 0) view.postDelayed(hide, timeoutMs)
    }

    fun set(on: Boolean) {
        view.removeCallbacks(show)
        view.removeCallbacks(hide)
        if (on) { if (view.visibility != View.VISIBLE) view.postDelayed(show, 300) else if (timeoutMs > 0) view.postDelayed(hide, timeoutMs) }
        else view.visibility = View.GONE
    }

    companion object {
        /** Ảnh chờ trong suốt: thay ô xám có nút ▶ mà WebView vẽ trước khi video chạy. */
        val blankPoster: android.graphics.Bitmap by lazy {
            android.graphics.Bitmap.createBitmap(1, 1, android.graphics.Bitmap.Config.ARGB_8888)
        }

        /** Tạo vòng xoay đặt giữa [parent]. */
        fun spinner(parent: android.widget.FrameLayout): View {
            val d = parent.resources.displayMetrics.density
            val pb = android.widget.ProgressBar(parent.context).apply {
                isIndeterminate = true
                indeterminateTintList = android.content.res.ColorStateList.valueOf(0xFFF2F2F2.toInt())
                visibility = View.GONE
                isFocusable = false
            }
            parent.addView(pb, android.widget.FrameLayout.LayoutParams((48 * d).toInt(), (48 * d).toInt(), android.view.Gravity.CENTER))
            return pb
        }
    }
}
