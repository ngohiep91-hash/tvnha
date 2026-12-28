package com.tvnha.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Shader
import android.util.AttributeSet
import android.widget.ImageView

/**
 * Ảnh banner mờ dần ở bốn mép (giống mask-image của moflix): ảnh tan vào nền nhoè phía sau
 * thay vì bị cắt thẳng. Ngang: trong suốt ở mép trái, rõ dần tới 40%, mờ dần từ 80% sang mép phải;
 * dọc: rõ từ 20% tới 80% chiều cao.
 */
class FadeImageView @JvmOverloads constructor(c: Context, a: AttributeSet? = null) : ImageView(c, a) {
    private val mask = Paint(Paint.ANTI_ALIAS_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN) }
    private var h: Shader? = null
    private var v: Shader? = null

    override fun onSizeChanged(w: Int, hh: Int, ow: Int, oh: Int) {
        super.onSizeChanged(w, hh, ow, oh)
        val black = 0xFF000000.toInt()
        h = LinearGradient(0f, 0f, w.toFloat(), 0f,
            intArrayOf(0, 0x33000000, black, black, 0), floatArrayOf(0f, 0.15f, 0.4f, 0.8f, 0.99f), Shader.TileMode.CLAMP)
        v = LinearGradient(0f, 0f, 0f, hh.toFloat(),
            intArrayOf(0, black, black, 0), floatArrayOf(0f, 0.2f, 0.8f, 1f), Shader.TileMode.CLAMP)
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val hh = height.toFloat()
        val layer = canvas.saveLayer(0f, 0f, w, hh, null)
        super.onDraw(canvas)
        mask.shader = h; canvas.drawRect(0f, 0f, w, hh, mask)
        mask.shader = v; canvas.drawRect(0f, 0f, w, hh, mask)
        canvas.restoreToCount(layer)
    }
}
