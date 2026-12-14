package com.tvnha.app

import android.app.Activity
import android.app.AlertDialog
import android.text.InputType
import android.widget.EditText
import android.widget.LinearLayout
import java.security.MessageDigest

/**
 * Mã PIN 4 số để TẮT "Ẩn phim 18+" (bật lại thì không cần).
 * Lần đầu tắt: đặt PIN (nhập 2 lần). Các lần sau: phải nhập đúng PIN.
 * Chỉ lưu bản băm của PIN. Quên PIN: xoá dữ liệu app (Cài đặt Android → Ứng dụng → TV Nhà → Xoá dữ liệu).
 */
object AdultPin {
    private const val MAX_FAILS = 5
    private const val LOCK_MS = 5 * 60 * 1000L
    /** Số lần sai liên tiếp (chỉ trong bộ nhớ; lần khoá thì lưu lại trong Prefs). */
    private var fails = 0

    private fun hash(pin: String): String =
        MessageDigest.getInstance("SHA-256").digest("tvnha-pin:$pin".toByteArray())
            .joinToString("") { "%02x".format(it) }

    private fun field(a: Activity, hint: String) = Ui.field(EditText(a)).apply {
        this.hint = hint
        inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
        filters = arrayOf(android.text.InputFilter.LengthFilter(4))
        setSingleLine()
    }

    private fun box(a: Activity, vararg fields: EditText): LinearLayout {
        val d = a.resources.displayMetrics.density
        return LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            val p = (20 * d).toInt()
            setPadding(p, (8 * d).toInt(), p, 0)
            fields.forEach { addView(it) }
        }
    }

    private fun toast(a: Activity, m: String) = Ui.toast(a, m)

    /** Hỏi PIN (hoặc đặt PIN lần đầu). [done] nhận true nếu được phép tắt. */
    fun request(a: Activity, done: (Boolean) -> Unit) {
        val saved = Prefs.adultPinHash
        if (saved.isEmpty()) {
            val p1 = field(a, "Mã PIN mới (4 số)")
            val p2 = field(a, "Nhập lại mã PIN")
            AlertDialog.Builder(a, R.style.Theme_TVNha_Dialog)
                .setTitle("Đặt mã PIN")
                .setMessage("Cần mã PIN để tắt \"Ẩn phim 18+\", tránh trẻ nhỏ tự tắt. Hãy ghi nhớ mã này.")
                .setView(box(a, p1, p2))
                .setPositiveButton("Lưu và tắt") { _, _ ->
                    val a1 = p1.text.toString()
                    when {
                        a1.length != 4 -> { toast(a, "Mã PIN phải đủ 4 số"); done(false) }
                        a1 != p2.text.toString() -> { toast(a, "Hai lần nhập không khớp"); done(false) }
                        else -> { Prefs.adultPinHash = hash(a1); toast(a, "Đã đặt mã PIN"); done(true) }
                    }
                }
                .setNegativeButton("Huỷ") { _, _ -> done(false) }
                .setOnCancelListener { done(false) }
                .show()
            return
        }
        val wait = Prefs.adultPinLockUntil - System.currentTimeMillis()
        if (wait > 0) {
            toast(a, "Nhập sai nhiều lần. Thử lại sau ${(wait + 59_999) / 60_000} phút")
            done(false)
            return
        }
        val p = field(a, "Mã PIN (4 số)")
        AlertDialog.Builder(a, R.style.Theme_TVNha_Dialog)
            .setTitle("Nhập mã PIN")
            .setMessage("Nhập mã PIN để tắt \"Ẩn phim 18+\".")
            .setView(box(a, p))
            .setPositiveButton("Tắt") { _, _ ->
                if (hash(p.text.toString()) == saved) { fails = 0; done(true) }
                else {
                    // Chặn đoán thử 10.000 mã: sai 5 lần liền thì khoá 5 phút
                    if (++fails >= MAX_FAILS) { fails = 0; Prefs.adultPinLockUntil = System.currentTimeMillis() + LOCK_MS }
                    toast(a, "Sai mã PIN"); done(false)
                }
            }
            .setNegativeButton("Huỷ") { _, _ -> done(false) }
            .setOnCancelListener { done(false) }
            .show()
    }
}
