package com.tvnha.app

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.util.AttributeSet
import android.view.View
import java.util.Random
import kotlin.math.cos
import kotlin.math.sin

private fun mix(a: Int, b: Int, t: Float): Int {
    val k = t.coerceIn(0f, 1f)
    fun c(s: Int) = ((a shr s and 255) + ((b shr s and 255) - (a shr s and 255)) * k).toInt()
    return Color.rgb(c(16), c(8), c(0))
}

private fun alpha(c: Int, a: Float) = Color.argb((a.coerceIn(0f, 1f) * 255).toInt(), Color.red(c), Color.green(c), Color.blue(c))

/** Nhân màu: [light] là màu ánh sáng chiếu lên [c], nên mọi nhà cùng ngả theo một thứ ánh sáng. */
private fun mul(c: Int, light: Int): Int {
    fun k(s: Int) = (c shr s and 255) * (light shr s and 255) / 255
    return Color.rgb(k(16), k(8), k(0))
}

private const val WHITE = 0xFFFFFFFF.toInt()
private const val CREAM = 0xFFF4E8D0.toInt()
private const val LAMP = 0xFFFFC566.toInt()

/** Màu trời theo giờ. [light]: 0 = đêm, 1 = ban ngày. */
class Sky(val top: Int, val mid: Int, val low: Int, val light: Float) {
    /** Ánh sáng ngoài trời chiếu lên tường: đêm xanh trăng, hoàng hôn ngả hồng, trưa trắng. */
    val ambient get() = mix(mix(0xFF4A5C94.toInt(), WHITE, light), low, 0.45f * (1f - light) * (light * 2.5f).coerceAtMost(1f))

    companion object {
        private class Key(val h: Float, val top: Int, val mid: Int, val low: Int, val light: Float)
        private fun key(h: Double, top: Long, mid: Long, low: Long, light: Double) = Key(h.toFloat(), top.toInt(), mid.toInt(), low.toInt(), light.toFloat())
        private val DAY = listOf(
            key(0.0, 0xFF070B1A, 0xFF0F1836, 0xFF25305A, 0.0),
            key(4.7, 0xFF070B1A, 0xFF0F1836, 0xFF25305A, 0.0),
            key(5.6, 0xFF1B2A55, 0xFF5A4A78, 0xFFE0906A, 0.35),
            key(6.6, 0xFF24598F, 0xFF4F86B4, 0xFFF0C8A0, 0.8),
            key(9.0, 0xFF1F5F9C, 0xFF3F82B8, 0xFFA9D3E6, 1.0),
            key(15.5, 0xFF1F5F9C, 0xFF3F82B8, 0xFFA9D3E6, 1.0),
            key(17.0, 0xFF29558A, 0xFF7A7A9C, 0xFFF0B070, 0.8),
            key(18.0, 0xFF25275A, 0xFF7A3F72, 0xFFF07A4E, 0.4),
            key(19.0, 0xFF0F1638, 0xFF2A2A5A, 0xFF6A4468, 0.12),
            key(20.5, 0xFF070B1A, 0xFF0F1836, 0xFF25305A, 0.0),
            key(24.0, 0xFF070B1A, 0xFF0F1836, 0xFF25305A, 0.0),
        )

        /** [grey]: 0 = trời quang, 1 = mây kín / mưa. */
        fun at(hour: Float, grey: Float = 0f): Sky {
            val i = DAY.indexOfLast { it.h <= hour }.coerceIn(0, DAY.size - 2)
            val a = DAY[i]; val b = DAY[i + 1]
            val t = (hour - a.h) / (b.h - a.h)
            val light = a.light + (b.light - a.light) * t
            val cloud = mix(0xFF10151F.toInt(), 0xFF66788A.toInt(), light)
            fun c(x: Int, y: Int, k: Float) = mix(mix(x, y, t), cloud, grey * k)
            return Sky(c(a.top, b.top, 0.6f), c(a.mid, b.mid, 0.7f), c(a.low, b.low, 0.6f), light)
        }
    }
}

/**
 * Nền trang chính: bầu trời đổi theo giờ + thời tiết thật, phố xa mờ, dây điện, mặt đường.
 * Hình tĩnh, chỉ vẽ lại khi gọi [show] nên không tốn máy. Toạ độ tính bằng dp.
 */
class SkyView @JvmOverloads constructor(c: Context, a: AttributeSet? = null) : View(c, a) {
    private val d = resources.displayMetrics.density
    private val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)
    private var hour = 12f
    private var code = 0
    var sky = Sky.at(hour); private set

    /** [code]: mã thời tiết WMO, 0 = trời quang / chưa biết. */
    fun show(hour: Float, code: Int) {
        this.hour = hour; this.code = code
        sky = Sky.at(hour, if (code >= 45) 1f else if (code == 3) 0.7f else 0f)
        invalidate()
    }

    override fun onDraw(c: Canvas) {
        val w = width / d; val h = height / d
        val s = sky
        c.save(); c.scale(d, d)
        p.color = WHITE   // độ mờ của màu cũ sẽ ăn vào dải màu
        p.shader = LinearGradient(0f, 0f, 0f, h * 0.62f, intArrayOf(s.top, s.mid, s.low), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w, h, p)
        p.shader = null
        if (code < 3) { stars(c, w, h); sunOrMoon(c, w, h) }
        if (code >= 1) clouds(c, w, h)
        town(c, w, h)
        if (h > 480) wires(c, w, h)   // điện thoại xoay ngang: trời thấp, dây sẽ cắt qua đồng hồ
        street(c, w, h)
        if (code >= 51) rain(c, w, h)
        c.restore()
    }

    private fun stars(c: Canvas, w: Float, h: Float) {
        val on = 1f - sky.light * 3f
        if (on <= 0f) return
        val r = Random(7)
        repeat(60) {
            p.color = alpha(WHITE, on * (0.15f + r.nextFloat() * 0.6f))
            c.drawCircle(r.nextFloat() * w, r.nextFloat() * h * 0.42f, 0.4f + r.nextFloat() * 0.7f, p)
        }
    }

    private fun sunOrMoon(c: Canvas, w: Float, h: Float) {
        val day = hour in 5.6f..18.4f
        val t = if (day) (hour - 5.6f) / 12.8f else ((hour + 24f - 18.4f) % 24f) / 11.2f
        // Đi trong nửa phải để không nằm sau đồng hồ
        val x = w * (0.52f + 0.3f * t)
        val y = h * (0.36f - 0.2f * sin(Math.PI * t).toFloat())
        val r = if (day) 34f else 24f
        val body = if (day) mix(0xFFFFB073.toInt(), 0xFFFFF6DC.toInt(), sky.light * 1.4f - 0.4f) else 0xFFF6EFD9.toInt()
        for ((k, a) in listOf(7f to 0.28f, 2.6f to 0.35f)) {
            p.color = WHITE
            p.shader = RadialGradient(x, y, r * k, alpha(body, a), alpha(body, 0f), Shader.TileMode.CLAMP)
            c.drawCircle(x, y, r * k, p)
        }
        p.shader = null
        p.color = body
        c.drawCircle(x, y, r, p)
        if (!day) {
            p.color = alpha(0xFFB9B4A6.toInt(), 0.35f)
            c.drawCircle(x - 8, y - 5, 5f, p); c.drawCircle(x + 6, y + 7, 7f, p); c.drawCircle(x + 9, y - 9, 3f, p)
        }
    }

    /** Mây bông đáy phẳng, tan dần xuống dưới. */
    private fun clouds(c: Canvas, w: Float, h: Float) {
        val color = mix(mix(0xFF4B5988.toInt(), WHITE, sky.light), sky.low, 0.25f)
        for ((x, y, k) in listOf(Triple(0.90f, 0.33f, 1.25f), Triple(0.56f, 0.36f, 1f), Triple(0.12f, 0.40f, 1.1f)).take(if (code == 1) 2 else 3)) {
            val cx = w * x; val cy = h * y
            val puff = Path()
            for ((ox, r) in listOf(-74f to 13f, -52f to 22f, -22f to 33f, 14f to 26f, 42f to 19f, 66f to 11f)) puff.addCircle(cx + ox * k, cy - r * 0.55f * k, r * k, Path.Direction.CW)
            c.save(); c.clipRect(0f, 0f, w, cy)
            p.color = WHITE
            p.shader = LinearGradient(0f, cy - 50 * k, 0f, cy, alpha(color, if (code >= 45) 0.45f else 0.85f), alpha(color, 0.05f), Shader.TileMode.CLAMP)
            c.drawPath(puff, p)
            c.restore()
        }
        p.shader = null
    }

    /** Phố xa: mái dốc và nhà ống chìm trong sương; đêm có vài ô cửa sáng. */
    private fun town(c: Canvas, w: Float, h: Float) {
        val r = Random(5)
        val base = mix(sky.low, mul(0xFF5C7C93.toInt(), sky.ambient), 0.42f)
        var x = -12f
        while (x < w) {
            val bw = 34f + r.nextInt(30); val top = h - minOf(318f, h * 0.62f) + r.nextInt(46)
            p.color = base
            c.drawRect(x, top, x + bw + 0.5f, h, p)
            if (r.nextBoolean()) c.drawPath(Path().apply { moveTo(x - 3, top + 0.5f); lineTo(x + bw / 2, top - 15); lineTo(x + bw + 3, top + 0.5f); close() }, p)
            repeat(3) {
                val wx = x + 6 + r.nextInt(20); val wy = top + 8 + r.nextInt(40)
                p.color = alpha(LAMP, 0.6f - sky.light * 1.6f)
                c.drawRect(wx, wy, wx + 3.5f, wy + 5f, p)
            }
            x += bw
        }
    }

    /** Cột điện với chùm dây rối và mấy vòng cáp treo — phố Việt Nam nào cũng có. */
    private fun wires(c: Canvas, w: Float, h: Float) {
        p.color = mix(sky.low, mul(0xFF2C3440.toInt(), sky.ambient), 0.85f)
        val x = 20f; val top = h - 384
        c.drawRect(x - 3, top, x + 3, h, p)
        for (y in floatArrayOf(8f, 22f)) c.drawRect(x - 17, top + y, x + 17, top + y + 3, p)
        c.drawRoundRect(x + 4, top + 34, x + 15, top + 52, 2f, 2f, p)
        p.style = Paint.Style.STROKE
        val r = Random(2)
        repeat(9) { i ->
            p.strokeWidth = 0.7f + r.nextFloat() * 0.8f
            val y = top + 8 + i * 3.2f
            c.drawPath(Path().apply { moveTo(-10f, y + 6); lineTo(x, y); quadTo(w * (0.42f + r.nextFloat() * 0.16f), y + 44 + r.nextInt(46), w + 10, y - 4 + r.nextInt(8)) }, p)
        }
        p.strokeWidth = 1.1f
        for (i in 0..3) c.drawOval(x - 11 + i, top + 40 + i * 2, x + 10 - i, top + 66 + i * 3, p)
        p.style = Paint.Style.FILL
    }

    private fun street(c: Canvas, w: Float, h: Float) {
        val s = sky.ambient; val y = h - HouseDrawable.STREET
        // Hai nhà hàng xóm ló ra ở mép màn hình
        for ((l, r, top) in listOf(Triple(-1f, 41f, 262f), Triple(w - 41, w + 1, 286f))) {
            p.color = WHITE
            p.shader = LinearGradient(0f, h - top, 0f, y, mul(0xFFC9B79C.toInt(), s), mul(0xFF8F7F70.toInt(), s), Shader.TileMode.CLAMP)
            c.drawRect(l, h - top, r, y, p)
            p.shader = null
            p.color = mul(CREAM, s); c.drawRect(l, h - top - 5, r, h - top, p)
        }
        p.color = mul(0xFFB9AFA3.toInt(), s); c.drawRect(0f, y, w, y + 9, p)
        p.color = mul(0xFF8A827B.toInt(), s); c.drawRect(0f, y + 9, w, y + 12, p)
        p.color = WHITE
        p.shader = LinearGradient(0f, y + 12, 0f, h, mul(0xFF5B5C66.toInt(), s), mul(0xFF44454F.toInt(), s), Shader.TileMode.CLAMP)
        c.drawRect(0f, y + 12, w, h, p)
        p.shader = null
    }

    private fun rain(c: Canvas, w: Float, h: Float) {
        val r = Random(3)
        p.strokeWidth = 0.9f
        repeat(120) {
            val x = r.nextFloat() * w * 1.1f; val y = r.nextFloat() * h; val l = 10f + r.nextInt(14)
            p.color = alpha(0xFFE4EDF7.toInt(), 0.1f + r.nextFloat() * 0.16f)
            c.drawLine(x, y, x - l * 0.2f, y + l, p)
        }
    }
}

/**
 * Sinh hoạt trên vỉa hè, vẽ đè lên trước các căn nhà: xe máy, bàn trà đá, gánh hàng rong, cây phượng.
 * Mọi thứ đứng ở chỗ giáp hai nhà để không che tên mục.
 */
class SidewalkView @JvmOverloads constructor(c: Context, a: AttributeSet? = null) : View(c, a) {
    private val d = resources.displayMetrics.density
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    var sky: Sky = Sky.at(12f)
        set(v) { field = v; invalidate() }

    private fun ink(c: Int) { p.color = mul(c, sky.ambient) }
    private fun poly(c: Canvas, vararg v: Float) = c.drawPath(Path().apply { moveTo(v[0], v[1]); for (i in 2 until v.size step 2) lineTo(v[i], v[i + 1]); close() }, p)
    private fun line(c: Canvas, w: Float, vararg v: Float) {
        p.style = Paint.Style.STROKE; p.strokeWidth = w; p.strokeCap = Paint.Cap.ROUND; p.strokeJoin = Paint.Join.ROUND
        c.drawPath(Path().apply { moveTo(v[0], v[1]); for (i in 2 until v.size step 2) lineTo(v[i], v[i + 1]) }, p)
        p.style = Paint.Style.FILL
    }

    override fun onDraw(c: Canvas) {
        val w = width / d; val h = height / d
        val cell = (w - 80) / 4
        fun at(x: Float, up: Float, draw: (Canvas) -> Unit) { c.save(); c.translate(x, h - up); draw(c); c.restore() }
        c.save(); c.scale(d, d)
        at(w - 16, 27f, ::tree)
        at(40 + cell, 24f, ::teaStall)
        at(40 + cell * 2, 20f, ::vendor)
        at(40 + cell * 3, 22f) { motorbike(it, 0xFFB93A32.toInt()) }
        at(34f, 22f) { motorbike(it, 0xFF2F6F8F.toInt()) }
        c.restore()
    }

    private fun ground(c: Canvas, r: Float) { p.color = 0x38101428; c.drawOval(-r, -2.5f, r, 3f, p) }

    /** Xe số kiểu Dream / Cub, đầu xe quay sang phải. */
    private fun motorbike(c: Canvas, paint: Int) {
        ground(c, 27f)
        for (x in floatArrayOf(-16f, 17f)) {
            ink(0xFF23252B.toInt()); c.drawCircle(x, -7.5f, 7.5f, p)
            ink(0xFFB9BEC4.toInt()); c.drawCircle(x, -7.5f, 4.6f, p)
            ink(0xFF23252B.toInt()); c.drawCircle(x, -7.5f, 1.6f, p)
        }
        ink(0xFF8E959C.toInt()); line(c, 1.8f, 17f, -7.5f, 10.5f, -26f); line(c, 2f, -4f, -6f, -22f, -6.5f)
        ink(0xFF4A4F57.toInt()); c.drawRoundRect(-7f, -12f, 4f, -4f, 2.5f, 2.5f, p)
        ink(paint)
        c.drawPath(Path().apply { moveTo(-25f, -17f); quadTo(-14f, -23f, -3f, -18f); quadTo(2f, -11f, 7f, -12f); lineTo(10f, -26f); lineTo(14f, -25f); quadTo(14f, -10f, 8f, -7f); lineTo(1f, -8f); quadTo(-5f, -13f, -10f, -13f); close() }, p)
        ink(0xFFEDE6D8.toInt()); poly(c, 10f, -24f, 13.5f, -23.5f, 12f, -9f, 7f, -7f)
        ink(0xFF23252B.toInt()); c.drawRoundRect(-21f, -23.5f, 0f, -19.5f, 2f, 2f, p)
        line(c, 1.6f, 11f, -27f, 6f, -30f); line(c, 1f, 10f, -28f, 8f, -35f)
        ink(0xFFFFE9B0.toInt()); c.drawCircle(13f, -26.5f, 2.6f, p)
    }

    /** Bàn ghế nhựa và ấm trà đá. */
    private fun teaStall(c: Canvas) {
        ground(c, 28f)
        fun stool(x: Float, color: Int) {
            ink(color); c.drawRoundRect(x - 6, -11f, x + 6, -8.5f, 1f, 1f, p)
            poly(c, x - 5.5f, -9f, x - 3f, -9f, x - 4.5f, 0f, x - 7f, 0f); poly(c, x + 3f, -9f, x + 5.5f, -9f, x + 7f, 0f, x + 4.5f, 0f)
            c.drawRect(x - 5, -5.5f, x + 5, -4f, p)
        }
        stool(-20f, 0xFFD23B34.toInt()); stool(20f, 0xFF2B6CB0.toInt())
        ink(0xFFD23B34.toInt()); c.drawRoundRect(-11f, -17f, 11f, -14f, 1f, 1f, p)
        poly(c, -9f, -14f, -6.5f, -14f, -8f, 1f, -10.5f, 1f); poly(c, 6.5f, -14f, 9f, -14f, 10.5f, 1f, 8f, 1f)
        ink(0xFFC9D0D4.toInt()); c.drawRoundRect(-7f, -25f, 1f, -17f, 2.5f, 2.5f, p); line(c, 1.2f, 1f, -20f, 4f, -24f)
        ink(0xFFC98A3A.toInt()); poly(c, 4.5f, -21f, 8.5f, -21f, 8f, -17f, 5f, -17f)
    }

    /** Cô bán hàng rong: nón lá, đòn gánh, hai thúng trái cây. */
    private fun vendor(c: Canvas) {
        ground(c, 30f)
        ink(0xFF2A2C35.toInt()); poly(c, -5f, -19f, 5f, -19f, 8f, -1f, 3.5f, -1f, 0.5f, -14f, -3f, -1f, -7.5f, -1f)
        ink(0xFF8C4A5E.toInt()); c.drawPath(Path().apply { moveTo(-5.5f, -17f); lineTo(-5f, -31f); quadTo(0f, -35f, 5f, -31f); lineTo(5.5f, -17f); close() }, p)
        ink(0xFFD9A27E.toInt()); c.drawCircle(1f, -36f, 4f, p)
        ink(0xFF8C4A5E.toInt()); line(c, 3f, 4f, -30f, 10f, -26f, 11f, -32f)
        ink(0xFF9A6B3A.toInt())
        p.style = Paint.Style.STROKE; p.strokeWidth = 1.8f
        c.drawPath(Path().apply { moveTo(-26f, -30f); quadTo(0f, -36f, 26f, -30f) }, p); p.style = Paint.Style.FILL
        for (x in floatArrayOf(-24f, 24f)) {
            ink(0xFF9A6B3A.toInt()); line(c, 0.8f, x - 8, -11f, x, -30f, x + 8, -11f)
            for ((i, k) in floatArrayOf(-5f, 0f, 5f).withIndex()) { ink(if (x < 0) 0xFFF08A2C.toInt() else if (i == 1) 0xFFD8463C.toInt() else 0xFF7DA843.toInt()); c.drawCircle(x + k, -12f, 3.2f, p) }
            ink(0xFFC79A5B.toInt()); c.drawPath(Path().apply { moveTo(x - 10, -11f); lineTo(x + 10, -11f); quadTo(x + 7, -2f, x, -2f); quadTo(x - 7, -2f, x - 10, -11f); close() }, p)
        }
        ink(0xFFEBD9AE.toInt()); poly(c, -9.5f, -37f, 1f, -46f, 11.5f, -37f)
        ink(0xFFCDB37F.toInt()); poly(c, 1f, -46f, 11.5f, -37f, 3f, -37f)
    }

    /** Cây phượng ở mép phải, tán xoè, lốm đốm hoa đỏ. */
    private fun tree(c: Canvas) {
        ground(c, 14f)
        ink(0xFF5E4A3E.toInt()); poly(c, -5f, 0f, 5f, 0f, 3f, -150f, -3f, -150f)
        line(c, 4f, 0f, -140f, -30f, -186f); line(c, 4f, 0f, -146f, 18f, -192f)
        val r = Random(6)
        fun leaves(n: Int, color: Int, rx: Float, ry: Float, cy: Float, min: Float, max: Float) = repeat(n) {
            val a = r.nextFloat() * 6.283f; val k = kotlin.math.sqrt(r.nextFloat())
            ink(color); c.drawCircle(-8 + cos(a) * k * rx, cy + sin(a) * k * ry, min + r.nextFloat() * (max - min), p)
        }
        leaves(60, 0xFF2F5E3C.toInt(), 74f, 15f, -188f, 6f, 11f)
        leaves(50, 0xFF4A8049.toInt(), 68f, 13f, -194f, 4f, 9f)
        leaves(150, 0xFFD8402E.toInt(), 76f, 14f, -199f, 1.6f, 4f)
        leaves(60, 0xFFF0694A.toInt(), 70f, 11f, -203f, 1.2f, 2.6f)
    }
}

/**
 * Một căn nhà phố trên trang chính (một mục). Được chọn thì cửa chớp mở ra, đèn trong nhà sáng
 * và hắt xuống đường. Toạ độ tính bằng dp, y = 0 là mặt đất, đi lên là số âm.
 */
class HouseDrawable(private val d: Float, private val kind: Int, private val sky: () -> Sky) : Drawable() {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)
    private var lit = 0f
    private var focused = false
    private var anim: ValueAnimator? = null

    override fun isStateful() = true
    override fun onStateChange(state: IntArray): Boolean {
        val f = android.R.attr.state_focused in state
        if (f == focused) return false
        focused = f
        anim?.cancel()
        anim = ValueAnimator.ofFloat(lit, if (f) 1f else 0f).apply {
            duration = 280
            addUpdateListener { lit = it.animatedValue as Float; invalidateSelf() }
            start()
        }
        return true
    }

    /** Màu dưới ánh sáng hiện tại; đèn nhà bật thì tường ấm lên. */
    private fun tone(c: Int) = mul(c, mix(sky().ambient, 0xFFFFE9C8.toInt(), lit * (1f - sky().light) * 0.75f))

    private fun rect(c: Canvas, l: Float, t: Float, r: Float, b: Float, color: Int) { p.color = color; c.drawRect(l, t, r, b, p) }
    private fun fade(c: Canvas, l: Float, t: Float, r: Float, b: Float, from: Int, to: Int) {
        p.color = WHITE
        p.shader = LinearGradient(0f, t, 0f, b, from, to, Shader.TileMode.CLAMP); c.drawRect(l, t, r, b, p); p.shader = null
    }
    private fun shadow(c: Canvas, l: Float, t: Float, r: Float, h: Float) = fade(c, l, t, r, t + h, 0x47101428, 0x00101428)

    override fun draw(c: Canvas) {
        val w = bounds.width() / d; val room = bounds.height() / d - STREET
        c.save(); c.translate(bounds.left.toFloat(), bounds.bottom - STREET * d); c.scale(d, d)
        val wall = WALL[kind]
        // Chừa chỗ cho mái; nhà cao thấp khác nhau
        val top = -(room - 46 - DROP[kind])
        val trim = tone(CREAM)

        roof(c, w, top, trim)
        fade(c, 0f, top, w, 0f, tone(wall), tone(mix(wall, 0xFF5A3A48.toInt(), 0.22f)))
        // Phào dưới mái và bóng đổ
        rect(c, -2f, top - 5, w + 2, top, trim); rect(c, 0f, top, w, top + 3, tone(mix(wall, CREAM, 0.5f))); shadow(c, 0f, top + 3, w, 14f)

        // Vệt rêu chảy từ phào xuống: tường vôi lâu năm
        val m = Random(kind + 20L)
        repeat(9) { val x = m.nextFloat() * (w - 8); fade(c, x, top + 3, x + 2 + m.nextFloat() * 5, top + 16 + m.nextFloat() * 34, 0x2B2F4436, 0x002F4436) }

        val shopTop = -SHOP - 24f
        val floors = if (shopTop - top > 130) 2 else 1
        val fh = (shopTop - top - 14) / floors
        for (f in 0 until floors) {
            val y = top + 14 + f * fh
            if (f > 0) { rect(c, 0f, y - 6, w, y - 3, trim); shadow(c, 0f, y - 3, w, 6f) }
            for (i in 0 until COLS[kind]) if (kind == 2 && i == 1) breeze(c, w / 2, y + 9, y + fh - 14) else window(c, w * (i + 0.5f) / COLS[kind], y + 9, y + fh - 14, trim)
            if (f == floors - 1) balcony(c, w, y + fh - 12)
        }
        // Rạp phim: ba nẹp đứng chạy suốt mặt tiền lên tới đỉnh
        if (kind == 3) for (i in -1..1) rect(c, w / 2 + i * 9 - 1.8f, top - 30 + 8 * i * i, w / 2 + i * 9 + 1.8f, shopTop - 14, trim)
        shop(c, w, trim)
        if (kind == 0) flag(c, 9f, shopTop + 4)
        if (kind == 1) for (x in floatArrayOf(30f, w - 30)) lantern(c, x, -SHOP + 6)
        // Khe tường giữa hai nhà
        rect(c, w - 1, top, w, 0f, 0x33101428)
        if (lit > 0f) {
            p.color = WHITE
            p.shader = RadialGradient(w / 2, 0f, w * 0.62f, alpha(LAMP, 0.75f * lit), alpha(LAMP, 0f), Shader.TileMode.CLAMP)
            c.drawPath(Path().apply { moveTo(MARGIN, 0f); lineTo(w - MARGIN, 0f); lineTo(w, STREET); lineTo(0f, STREET); close() }, p)
            p.shader = null
        }
        c.restore()
    }

    /** Cửa sổ có hai cánh chớp quay quanh bản lề ngoài: đóng khi chưa chọn, mở khi được chọn. */
    private fun window(c: Canvas, cx: Float, t: Float, b: Float, trim: Int) {
        val hw = 17f; val l = cx - hw; val r = cx + hw
        val arch = kind == 0
        fun shape(g: Float) = Path().apply {
            if (arch) { addRoundRect(l - g, t - g, r + g, b + g, floatArrayOf(hw + g, hw + g, hw + g, hw + g, 0f, 0f, 0f, 0f), Path.Direction.CW) }
            else addRect(l - g, t - g, r + g, b + g, Path.Direction.CW)
        }
        p.color = trim; c.drawPath(shape(3f), p)
        rect(c, l - 5, b + 3, r + 5, b + 6, trim)
        p.color = WHITE
        p.shader = LinearGradient(0f, t, 0f, b, mix(tone(0xFF33506A.toInt()), 0xFFFFE7AE.toInt(), lit), mix(tone(0xFF1F3347.toInt()), LAMP, lit), Shader.TileMode.CLAMP)
        c.drawPath(shape(0f), p); p.shader = null
        rect(c, cx - 0.7f, t, cx + 0.7f, b, trim); rect(c, l, t + (b - t) * 0.36f, r, t + (b - t) * 0.36f + 1.4f, trim)

        val leaf = tone(SHUTTER[kind]); val slat = mix(leaf, 0xFF101428.toInt(), 0.28f)
        val swing = hw * cos(Math.toRadians(150.0 * lit)).toFloat()
        // Vòm bo tròn chỉ cắt cánh lúc còn nằm trong khung
        c.save()
        if (arch && swing > 0) c.clipPath(shape(0f))
        for (side in intArrayOf(-1, 1)) {
            val hinge = cx + side * hw; val edge = hinge - side * swing
            val x0 = minOf(hinge, edge); val x1 = maxOf(hinge, edge)
            val ty = if (arch && swing <= 0) t + 8 else t
            rect(c, x0, ty, x1, b, leaf)
            var y = ty + 4
            while (y < b - 3) { rect(c, x0 + (x1 - x0) * 0.16f, y, x1 - (x1 - x0) * 0.16f, y + 1.3f, slat); y += 3.6f }
            rect(c, edge - 0.4f, ty, edge + 0.4f, b, slat)
        }
        c.restore()
    }

    private fun balcony(c: Canvas, w: Float, y: Float) {
        val iron = tone(0xFF2B3440.toInt())
        if (kind == 1) { // Giàn hoa giấy
            val r = Random(4)
            repeat(70) {
                val x = 10 + r.nextFloat() * (w - 20); val fall = 5f + 13f * (0.5f + 0.5f * sin(x * 0.075f + 1f))
                p.color = tone(if (r.nextInt(5) < 2) 0xFF4F7F4C.toInt() else if (r.nextBoolean()) 0xFFD6447C.toInt() else 0xFFEE7BA2.toInt())
                c.drawCircle(x, y - 12 + r.nextFloat() * fall, 2.2f + r.nextFloat() * 2.2f, p)
            }
        }
        rect(c, 8f, y - 17, w - 8, y - 15.4f, iron)
        if (kind != 1) { var x = 9f; while (x < w - 8) { rect(c, x, y - 16, x + 1, y, iron); x += 6.1f } }
        rect(c, 4f, y, w - 4, y + 4, tone(CREAM)); shadow(c, 4f, y + 4, w - 4, 9f)
    }

    /** Tầng trệt: cửa tiệm (chỗ đặt icon + tên mục) dưới mái hiên sọc. */
    private fun shop(c: Canvas, w: Float, trim: Int) {
        rect(c, MARGIN - 4, -SHOP, w - MARGIN + 4, 0f, trim)
        val dim = mul(mix(WALL[kind], 0xFF1C1830.toInt(), 0.78f), mix(sky().ambient, WHITE, 0.4f))
        fade(c, MARGIN, -SHOP, w - MARGIN, 0f, mix(dim, 0xFFFFEFC4.toInt(), lit), mix(dim, 0xFFFFCB73.toInt(), lit))
        shadow(c, MARGIN, -SHOP + 4, w - MARGIN, 12f)
        when (kind) {
            0, 1 -> tiles(c, 12f, w - 12, 2f, w - 2, -SHOP - 20, -SHOP + 3)
            2 -> { // Mái bạt sọc, mép thẳng
                val n = 14; val sw = (w - 12) / n
                for (i in 0 until n) {
                    val a = 6 + i * sw
                    fun up(x: Float) = w / 2 + (x - w / 2) * 0.94f
                    p.color = tone(if (i % 2 == 0) 0xFF2F6FA8.toInt() else CREAM)
                    c.drawPath(Path().apply { moveTo(up(a), -SHOP - 18); lineTo(up(a + sw), -SHOP - 18); lineTo(a + sw, -SHOP - 1); lineTo(a + sw, -SHOP + 5); lineTo(a, -SHOP + 5); lineTo(a, -SHOP - 1); close() }, p)
                }
                fade(c, 6f, -SHOP - 1, w - 6, -SHOP + 5, 0x30101428, 0x14101428)
            }
            else -> { // Mái đua rạp phim, viền bóng đèn
                rect(c, 2f, -SHOP - 14, w - 2, -SHOP + 3, tone(0xFFB23A34.toInt())); rect(c, 2f, -SHOP - 16, w - 2, -SHOP - 13, trim); rect(c, 2f, -SHOP + 2, w - 2, -SHOP + 5, trim)
                p.color = mix(tone(0xFFE8D9A8.toInt()), 0xFFFFE08A.toInt(), lit)
                var x = 10f; while (x < w - 6) { c.drawCircle(x, -SHOP - 5, 2.4f, p); x += 10f }
            }
        }
    }

    /** Ngói âm dương: từng luống ngói chạy dọc, đầu luống tròn ở mép dưới. */
    private fun tiles(c: Canvas, tl: Float, tr: Float, bl: Float, br: Float, t: Float, b: Float) {
        val tile = tone(0xFFA8553B.toInt()); val dark = tone(0xFF74382B.toInt()); val light = tone(0xFFC27050.toInt())
        p.color = dark
        c.drawPath(Path().apply { moveTo(tl, t); lineTo(tr, t); lineTo(br, b); lineTo(bl, b); close() }, p)
        val n = ((br - bl) / 7.4f).toInt()
        for (i in 0 until n) {
            fun x(l: Float, r: Float, k: Float) = l + (r - l) * (i + k) / n
            p.color = if (i % 5 == 3) light else tile
            c.drawPath(Path().apply { moveTo(x(tl, tr, 0.18f), t); lineTo(x(tl, tr, 0.78f), t); lineTo(x(bl, br, 0.78f), b); lineTo(x(bl, br, 0.18f), b); close() }, p)
            p.color = light; c.drawCircle(x(bl, br, 0.48f), b, 2.5f, p)
        }
    }

    /** Mảng gạch bông gió giữa mặt tiền nhà ống; đèn trong nhà lọt qua lỗ gạch. */
    private fun breeze(c: Canvas, cx: Float, t: Float, b: Float) {
        val hw = 21f; val rows = ((b - t) / 14).toInt().coerceAtLeast(1); val ch = (b - t) / rows; val cw = hw * 2 / 3
        rect(c, cx - hw - 2.5f, t - 2.5f, cx + hw + 2.5f, b + 2.5f, tone(CREAM))
        rect(c, cx - hw, t, cx + hw, b, mix(tone(0xFF2A3B44.toInt()), LAMP, lit))
        p.color = tone(0xFFE6DCC6.toInt()); p.style = Paint.Style.STROKE; p.strokeWidth = 1.7f
        for (i in 0..2) for (j in 0 until rows) {
            val x = cx - hw + i * cw; val y = t + j * ch; val mx = x + cw / 2; val my = y + ch / 2
            c.drawRect(x, y, x + cw, y + ch, p)
            c.drawPath(Path().apply { moveTo(mx, y); quadTo(mx, my, x + cw, my); quadTo(mx, my, mx, y + ch); quadTo(mx, my, x, my); quadTo(mx, my, mx, y); close() }, p)
        }
        p.style = Paint.Style.FILL
    }

    /** Cờ đỏ sao vàng treo trước nhà. */
    private fun flag(c: Canvas, x: Float, y: Float) {
        c.save(); c.translate(x, y); c.rotate(28f)
        rect(c, -0.8f, -46f, 0.8f, 6f, tone(0xFFE4D6B4.toInt()))
        rect(c, 0.8f, -45f, 34f, -23f, tone(0xFFDA251D.toInt()))
        p.color = tone(0xFFFFE300.toInt())
        c.drawPath(Path().apply {
            for (i in 0 until 10) { val a = Math.toRadians(-90.0 + i * 36); val r = if (i % 2 == 0) 6.6f else 2.52f
                val px = 17.4f + r * cos(a).toFloat(); val py = -34f + r * sin(a).toFloat(); if (i == 0) moveTo(px, py) else lineTo(px, py) }
            close()
        }, p)
        c.restore()
    }

    /** Đèn lồng Hội An. */
    private fun lantern(c: Canvas, x: Float, y: Float) {
        val glow = lit.coerceAtLeast(0.55f * (1 - sky().light))
        p.color = WHITE; p.shader = RadialGradient(x, y + 12, 24f, alpha(0xFFFF9A4A.toInt(), 0.5f * glow), alpha(0xFFFF9A4A.toInt(), 0f), Shader.TileMode.CLAMP)
        c.drawCircle(x, y + 12, 24f, p); p.shader = null
        val red = mix(tone(0xFFC8342C.toInt()), 0xFFF0553A.toInt(), glow); val gold = mix(tone(0xFFD9A441.toInt()), 0xFFFFD27A.toInt(), glow)
        rect(c, x - 0.5f, y - 4, x + 0.5f, y + 4, gold)
        p.color = red; c.drawOval(x - 9, y + 4, x + 9, y + 20, p)
        p.color = mix(red, 0xFFFFD27A.toInt(), 0.35f); c.drawOval(x - 4, y + 4, x + 4, y + 20, p)
        rect(c, x - 4, y + 3, x + 4, y + 5, gold); rect(c, x - 4, y + 19, x + 4, y + 21, gold); rect(c, x - 0.7f, y + 21, x + 0.7f, y + 29, red)
    }

    private fun roof(c: Canvas, w: Float, y: Float, trim: Int) {
        val wall = tone(WALL[kind])
        when (kind) {
            0 -> { // Trán tường cong kiểu Đông Dương
                val m = w / 2
                fun curve(g: Float) = Path().apply { moveTo(18 - g, y); quadTo(m - 50, y - 6 - g, m - 34, y - 22 - g); quadTo(m, y - 46 - g, m + 34, y - 22 - g); quadTo(m + 50, y - 6 - g, w - 18 + g, y); close() }
                p.color = trim; c.drawPath(curve(3.5f), p); p.color = wall; c.drawPath(curve(0f), p)
                p.color = trim; c.drawCircle(m, y - 17, 7f, p); p.color = mix(tone(0xFF33506A.toInt()), LAMP, lit); c.drawCircle(m, y - 17, 4.6f, p)
                for (x in floatArrayOf(7f, w - 7)) { rect(c, x - 5, y - 16, x + 5, y, trim); p.color = trim; c.drawCircle(x, y - 19, 4.5f, p) }
            }
            1 -> { // Mái ngói âm dương, bờ nóc cong hai đầu
                tiles(c, 16f, w - 16, 0f, w, y - 34, y - 2)
                p.color = tone(CREAM)
                c.drawPath(Path().apply { moveTo(4f, y - 45); quadTo(14f, y - 37, 32f, y - 37); lineTo(w - 32, y - 37); quadTo(w - 14, y - 37, w - 4, y - 45); quadTo(w - 10, y - 32, w - 30, y - 32); lineTo(30f, y - 32); quadTo(10f, y - 32, 4f, y - 45); close() }, p)
            }
            2 -> { // Sân thượng: chậu cây, ăng-ten tivi, bồn nước inox
                val iron = tone(0xFF2B3440.toInt()); val x = w * 0.56f
                val steel = tone(0xFFC9D1D6.toInt()); val l = w - 66
                for (lx in floatArrayOf(l + 8, l + 40)) rect(c, lx, y - 20, lx + 3, y, iron)
                p.color = steel; c.drawRoundRect(l, y - 42, l + 52, y - 18, 8f, 8f, p)
                rect(c, l + 5, y - 37, l + 47, y - 34, tone(WHITE)); for (k in 1..3) rect(c, l + k * 13, y - 42, l + k * 13 + 1, y - 18, tone(0xFF97A2AA.toInt()))
                rect(c, x - 0.9f, y - 44, x + 0.9f, y, iron)
                for ((t, l) in listOf(42f to 17f, 36f to 13f, 30f to 9f)) rect(c, x - l, y - t, x + l, y - t + 1.3f, iron)
                rect(c, 10f, y - 17, w - 10, y - 15.4f, iron); var bx = 10f; while (bx < w - 9) { rect(c, bx, y - 16, bx + 1, y, iron); bx += 9.95f }
                val r = Random(8)
                for (px in floatArrayOf(30f, 58f, 76f)) {
                    repeat(12) { p.color = tone(if (it % 2 == 0) 0xFF3F7350.toInt() else 0xFF62955C.toInt()); c.drawCircle(px - 8 + r.nextFloat() * 16, y - 14 - r.nextFloat() * 14, 3.5f + r.nextFloat() * 2, p) }
                    rect(c, px - 6, y - 11, px + 6, y, tone(0xFFB5654A.toInt()))
                }
            }
            else -> // Mặt tiền giật cấp kiểu rạp phim cũ
                for ((l, t) in listOf(0.14f to 13f, 0.27f to 26f, 0.4f to 39f)) {
                    rect(c, w * l, y - t - 3, w * (1 - l), y, trim); rect(c, w * l + 2.5f, y - t, w * (1 - l) - 2.5f, y, wall)
                }
        }
    }

    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(f: ColorFilter?) {}
    @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.TRANSLUCENT

    companion object {
        /** Phần đường trước nhà và chiều cao cửa tiệm (dp): MainActivity dùng để đặt tên mục vào giữa cửa tiệm. */
        const val STREET = 40f
        const val SHOP = 74f
        private const val MARGIN = 14f
        private val COLS = intArrayOf(3, 3, 3, 2)
        private val DROP = floatArrayOf(10f, 34f, 0f, 22f)
        private val WALL = intArrayOf(0xFFD8735C.toInt(), 0xFFEBB23E.toInt(), 0xFF9CBFA4.toInt(), 0xFF8FB0C4.toInt())
        private val SHUTTER = intArrayOf(0xFF2E6A62.toInt(), 0xFF6E4530.toInt(), 0xFF3D6B57.toInt(), 0xFF2F5575.toInt())
    }
}
