package com.tvnha.app

import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.speech.RecognizerIntent
import android.widget.FrameLayout
import android.widget.ImageView
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.util.Calendar

/**
 * Hộp tìm phim nâng cao: từ khoá + Loại, Thể loại, Quốc gia, Năm, Ngôn ngữ, Sắp xếp
 * và các từ khoá tìm gần đây. Bấm "Tìm" -> [onSearch] với điều kiện đã chọn.
 */
class MovieSearchDialog(
    private val a: Activity,
    start: SearchFilter,
    private val focusFilters: Boolean,
    private val onSearch: (SearchFilter) -> Unit,
) {
    private var f = start
    private val d = a.resources.displayMetrics.density
    private fun dp(v: Int) = (v * d).toInt()
    private val theme = R.style.Theme_TVNha_Dialog_Prime
    /** Chữ trắng, chuyển tối khi nút được chọn (nền trắng). */
    @Suppress("DEPRECATION")
    private val fgColors = a.resources.getColorStateList(R.color.pv_btn_fg)

    private lateinit var input: EditText
    private lateinit var note: TextView
    private val buttons = HashMap<String, TextView>()
    private lateinit var dlg: AlertDialog

    fun show() {
        val box = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(8), dp(24), dp(4))
        }
        input = Ui.field(EditText(a)).apply {
            setBackgroundResource(R.drawable.pv_field_bg)
            setHintTextColor(0xFF6F8291.toInt())
            hint = "Tên phim — có dấu hay không dấu đều được"
            setSingleLine()
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            setText(f.keyword)
            setSelection(text.length)
            setOnEditorActionListener { _, _, _ -> submit(); true }
        }
        // Ô tên phim + nút micro (tìm bằng giọng nói; máy không hỗ trợ thì không hiện nút)
        val inputRow = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        inputRow.addView(input, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        if (voiceAvailable(a)) {
            val mic = FrameLayout(a).apply {
                setBackgroundResource(R.drawable.pv_round_bg)
                isFocusable = true
                isClickable = true
                contentDescription = "Tìm bằng giọng nói"
                setOnClickListener { startVoice() }
                addView(ImageView(a).apply {
                    setImageResource(R.drawable.ic_mic)
                    @Suppress("DEPRECATION")
                    imageTintList = a.resources.getColorStateList(R.color.pv_btn_fg)
                    isDuplicateParentStateEnabled = true
                }, FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER))
            }
            Ui.focusScale(mic)
            inputRow.addView(mic, LinearLayout.LayoutParams(dp(48), dp(48)).apply { marginStart = dp(10) })
        }
        box.addView(inputRow)

        // Tìm gần đây: bấm là tìm luôn
        val history = Prefs.searchHistory
        if (history.isNotEmpty()) {
            box.addView(label("Tìm gần đây"))
            val row = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL }
            history.forEach { h -> row.addView(chip(h) { input.setText(h); submit() }) }
            row.addView(chip("✕ Xoá lịch sử") {
                Prefs.searchHistory = emptyList()
                (row.parent as? View)?.visibility = View.GONE
                (box.getChildAt(box.indexOfChild(row.parent as View) - 1))?.visibility = View.GONE
                input.requestFocus()
            })
            box.addView(HorizontalScrollView(a).apply {
                isHorizontalScrollBarEnabled = false
                clipToPadding = false
                setPadding(0, dp(4), 0, dp(4))
                addView(row)
            })
        }

        box.addView(label("Bộ lọc"))
        val grid = listOf(
            listOf("type", "cat"),
            listOf("country", "year"),
            listOf("lang", "sort"),
        )
        grid.forEach { pair ->
            val line = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL }
            pair.forEach { id ->
                val b = filterButton(id)
                buttons[id] = b
                line.addView(b, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    .apply { setMargins(dp(4), dp(4), dp(4), dp(4)) })
            }
            box.addView(line)
        }
        note = TextView(a).apply {
            textSize = 12f
            setTextColor(0xFF8197A4.toInt())
            setPadding(dp(4), dp(8), dp(4), 0)
        }
        box.addView(note)
        refresh()

        dlg = AlertDialog.Builder(a, theme)
            .setTitle("Tìm phim")
            .setView(ScrollView(a).apply { addView(box) })
            .setPositiveButton("Tìm", null)
            .setNeutralButton("Xoá bộ lọc", null)
            .setNegativeButton("Đóng", null)
            .create()
        dlg.setOnShowListener {
            // Tự xử lý 2 nút để hộp không đóng khi chưa nhập gì / khi xoá bộ lọc
            dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener { submit() }
            dlg.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                f = SearchFilter(keyword = input.text.toString())
                refresh()
                buttons["type"]?.requestFocus()
            }
            if (focusFilters) buttons["type"]?.requestFocus() else input.requestFocus()
        }
        dlg.show()
    }

    /** Mở màn hình nghe giọng nói của máy; kết quả về qua Activity.onActivityResult -> [onVoice]. */
    fun startVoice() = listen(a, "Nói tên phim")

    /** Nhận câu vừa nói: điền vào ô tên phim rồi tìm luôn. */
    fun onVoice(text: String?) {
        if (text.isNullOrBlank() || !::dlg.isInitialized || !dlg.isShowing) return
        input.setText(text)
        input.setSelection(input.text.length)
        submit()
    }

    private fun submit() {
        val q = f.copy(keyword = input.text.toString().trim())
        if (q.isEmpty) {
            Ui.toast(a, "Nhập tên phim hoặc chọn ít nhất một bộ lọc")
            return
        }
        if (q.keyword.isNotEmpty()) Prefs.addSearch(q.keyword)
        dlg.dismiss()
        onSearch(q)
    }

    private fun refresh() {
        buttons["type"]?.text = "Loại: " + (f.type?.label ?: "Tất cả")
        buttons["cat"]?.text = "Thể loại: " + (f.category?.second ?: "Tất cả")
        buttons["country"]?.text = "Quốc gia: " + (f.country?.second ?: "Tất cả")
        buttons["year"]?.text = "Năm: " + (f.year?.toString() ?: "Tất cả")
        buttons["lang"]?.text = "Ngôn ngữ: " + (f.lang?.label ?: "Tất cả")
        buttons["sort"]?.text = "Sắp xếp: " + f.sort.label
        buttons.forEach { (id, b) -> b.isSelected = id != "sort" && !b.text.endsWith("Tất cả") || (id == "sort" && f.sort != SearchSort.UPDATED) }
        val text = if (f.basic) "" else
            "Khi có bộ lọc, kết quả lấy từ KKPhim. Mở phim ra vẫn thấy đủ các nguồn phát (VSMOV, BingeAPI…)."
        note.text = text
        note.visibility = if (text.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun filterButton(id: String) = TextView(a).apply {
        setBackgroundResource(R.drawable.pv_chip_bg)
        setTextColor(fgColors)
        textSize = 14f
        isSingleLine = true
        ellipsize = android.text.TextUtils.TruncateAt.END
        gravity = Gravity.CENTER
        setPadding(dp(14), dp(10), dp(14), dp(10))
        isFocusable = true
        isClickable = true
        setOnClickListener { pick(id) }
    }

    private fun pick(id: String) {
        when (id) {
            "type" -> choose("Loại phim", MovieType.values().map { it.label }, f.type?.ordinal ?: -1) {
                f = f.copy(type = MovieType.values().getOrNull(it)); refresh()
            }
            "year" -> {
                val now = Calendar.getInstance().get(Calendar.YEAR)
                val years = (now downTo 1970).toList()
                choose("Năm phát hành", years.map { it.toString() }, f.year?.let { years.indexOf(it) } ?: -1) {
                    f = f.copy(year = years.getOrNull(it)); refresh()
                }
            }
            "lang" -> choose("Ngôn ngữ", SearchLang.values().map { it.label }, f.lang?.ordinal ?: -1) {
                f = f.copy(lang = SearchLang.values().getOrNull(it)); refresh()
            }
            "sort" -> {
                val all = SearchSort.values()
                AlertDialog.Builder(a, theme).setTitle("Sắp xếp")
                    .setSingleChoiceItems(all.map { it.label }.toTypedArray(), f.sort.ordinal) { d, i ->
                        f = f.copy(sort = all[i]); refresh(); d.dismiss()
                    }.show()
            }
            "cat", "country" -> {
                val kind = if (id == "cat") BrowseKind.GENRE else BrowseKind.COUNTRY
                Bg.run({ KKPhimSource.browse(kind) }) { r ->
                    if (a.isFinishing || !dlg.isShowing) return@run
                    r.onSuccess { list ->
                        val cur = if (id == "cat") f.category else f.country
                        choose(kind.label, list.map { it.second }, list.indexOfFirst { it.first.substringAfter('/') == cur?.first }) { i ->
                            val v = list.getOrNull(i)?.let { it.first.substringAfter('/') to it.second }
                            f = if (id == "cat") f.copy(category = v) else f.copy(country = v)
                            refresh()
                        }
                    }.onFailure { Ui.toast(a, "Không tải được ${kind.label.lowercase()}: ${it.message}") }
                }
            }
        }
    }

    /** Danh sách chọn một, mục đầu là "Tất cả" (trả -1). [current] = -1 nếu đang là Tất cả. */
    private fun choose(title: String, items: List<String>, current: Int, done: (Int) -> Unit) {
        AlertDialog.Builder(a, theme).setTitle(title)
            .setSingleChoiceItems((listOf("Tất cả") + items).toTypedArray(), current + 1) { d, i ->
                done(i - 1); d.dismiss()
            }.show()
    }

    private fun label(t: String) = TextView(a).apply {
        text = t
        textSize = 13f
        setTextColor(0xFF8197A4.toInt())
        setPadding(dp(4), dp(16), 0, dp(4))
    }

    private fun chip(t: String, click: () -> Unit) = TextView(a).apply {
        text = t
        setBackgroundResource(R.drawable.pv_chip_bg)
        setTextColor(fgColors)
        textSize = 14f
        isSingleLine = true
        setPadding(dp(16), dp(9), dp(16), dp(9))
        isFocusable = true
        isClickable = true
        setOnClickListener { click() }
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            .apply { setMargins(dp(4), 0, dp(4), 0) }
    }

    companion object {
        const val REQ_VOICE = 4711

        private fun voiceIntent(prompt: String = "Nói tên phim") = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "vi-VN")
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "vi-VN")
            .putExtra(RecognizerIntent.EXTRA_PROMPT, prompt)
            .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)

        /** Mở màn hình nghe giọng nói của máy (dùng chung cho Phim và YouTube); kết quả về onActivityResult với [REQ_VOICE]. */
        fun listen(a: Activity, prompt: String) {
            try {
                @Suppress("DEPRECATION")
                a.startActivityForResult(voiceIntent(prompt), REQ_VOICE)
            } catch (_: ActivityNotFoundException) {
                Ui.toast(a, "Thiết bị chưa hỗ trợ tìm bằng giọng nói")
            }
        }

        fun voiceAvailable(a: Activity) = a.packageManager.queryIntentActivities(voiceIntent(), 0).isNotEmpty()

        /** Lấy câu nói từ kết quả trả về (null nếu huỷ / không nghe được). */
        fun voiceResult(resultCode: Int, data: Intent?): String? =
            if (resultCode != Activity.RESULT_OK) null
            else data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
    }
}
