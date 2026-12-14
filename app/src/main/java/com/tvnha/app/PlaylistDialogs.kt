package com.tvnha.app

import android.app.Activity
import android.app.AlertDialog
import android.text.InputType
import android.widget.EditText
import android.widget.LinearLayout

/** Hộp thoại thêm / sửa danh sách kênh IPTV — dùng chung cho màn IPTV và Cài đặt. */
object PlaylistDialogs {

    /**
     * Thêm (i = -1) hoặc sửa danh sách kênh thứ [i].
     * [onSaved] nhận vị trí của danh sách vừa lưu.
     */
    fun edit(a: Activity, i: Int, onSaved: (index: Int) -> Unit) {
        val lists = Prefs.playlists.toMutableList()
        val old = lists.getOrNull(i)
        val d = a.resources.displayMetrics.density
        val box = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            val p = (20 * d).toInt()
            setPadding(p, (8 * d).toInt(), p, 0)
        }
        val name = Ui.field(EditText(a)).apply {
            hint = "Tên, ví dụ: Bóng đá"
            setSingleLine()
            setText(old?.name.orEmpty())
        }
        val link = Ui.field(EditText(a)).apply {
            hint = "Đường link M3U, ví dụ: https://…/list.m3u"
            setSingleLine()
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setText(old?.url.orEmpty())
        }
        if (a is IptvActivity) {
            name.setBackgroundResource(R.drawable.pv_field_bg); link.setBackgroundResource(R.drawable.pv_field_bg)
            name.setHintTextColor(0xFF6F8291.toInt()); link.setHintTextColor(0xFF6F8291.toInt())
        }
        box.addView(name); box.addView(link)
        val dlg = AlertDialog.Builder(a, theme(a))
            .setTitle(if (old == null) "Thêm danh sách kênh" else "Sửa danh sách kênh")
            .setView(box)
            .setPositiveButton("Lưu", null)
            .setNegativeButton("Huỷ", null)
            .show()
        // Gắn sau show(): link sai thì giữ hộp thoại mở, không mất chữ đã gõ
        dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val u = link.text.toString().trim()
            if (!u.startsWith("http://") && !u.startsWith("https://")) {
                toast(a, "Đường link phải bắt đầu bằng http:// hoặc https://")
                return@setOnClickListener
            }
            // Link đã có (ở danh sách khác) -> không thêm trùng
            val dup = lists.indexOfFirst { it.url == u }
            if (dup >= 0 && dup != i) {
                toast(a, "Link này đã có: ${lists[dup].name}")
                return@setOnClickListener
            }
            dlg.dismiss()
            val n = name.text.toString().trim().ifEmpty { "Danh sách ${lists.size + if (old == null) 1 else 0}" }
            val entry = Prefs.PlaylistEntry(n, u)
            val index = if (old == null) { lists.add(entry); lists.size - 1 } else { lists[i] = entry; i }
            Prefs.playlists = lists
            if (lists.size == 1) Prefs.activePlaylist = 0
            PlaylistRepo.invalidate()
            onSaved(index)
        }
    }

    /** Hỏi rồi xoá danh sách [i]; giữ đúng danh sách đang dùng. [onDeleted] nhận true nếu vừa xoá danh sách đang dùng. */
    fun delete(a: Activity, i: Int, onDeleted: (wasActive: Boolean) -> Unit) {
        val lists = Prefs.playlists.toMutableList()
        val p = lists.getOrNull(i) ?: return
        AlertDialog.Builder(a, theme(a))
            .setTitle("Xoá \"${p.name}\"?")
            .setMessage("Danh sách này sẽ bị xoá khỏi app.")
            .setPositiveButton("Xoá") { _, _ ->
                val wasActive = p == Prefs.activeEntry
                val active = Prefs.activePlaylist
                lists.removeAt(i)
                Prefs.playlists = lists
                Prefs.activePlaylist = when {
                    wasActive -> 0
                    i < active -> active - 1
                    else -> active
                }
                PlaylistRepo.invalidate()
                toast(a, "Đã xoá")
                onDeleted(wasActive)
            }
            .setNegativeButton("Huỷ", null)
            .show()
    }

    /** Menu Sửa / Xoá cho danh sách [i]. */
    fun manage(a: Activity, i: Int, onChanged: (activeChanged: Boolean) -> Unit) {
        val p = Prefs.playlists.getOrNull(i) ?: return
        val isActive = p == Prefs.activeEntry
        AlertDialog.Builder(a, theme(a))
            .setTitle(p.name)
            .setItems(arrayOf("Sửa tên / đường link", "Xoá")) { _, which ->
                if (which == 0) edit(a, i) { onChanged(isActive) }
                else delete(a, i) { wasActive -> onChanged(wasActive) }
            }
            .setNegativeButton("Huỷ", null)
            .show()
    }

    private fun toast(a: Activity, m: String) = Ui.toast(a, m)

    /** Mở từ màn IPTV: dùng kiểu Prime cho đồng bộ; từ Cài đặt: kiểu chung của app. */
    private fun theme(a: Activity) = if (a is IptvActivity) R.style.Theme_TVNha_Dialog_Prime else R.style.Theme_TVNha_Dialog
}
