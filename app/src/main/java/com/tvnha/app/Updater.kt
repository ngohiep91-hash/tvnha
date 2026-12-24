package com.tvnha.app

import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File

/**
 * Tự cập nhật: mỗi lần build trên GitHub đăng một bản lên Releases (tag build-<số>, kèm file .apk).
 * Số build lớn hơn versionCode đang cài thì hỏi; đồng ý thì tải APK rồi mở trình cài của máy
 * (cùng khoá ký nên cài đè được, không mất cài đặt).
 */
object Updater {
    private const val LATEST = "https://api.github.com/repos/ngohiep91-hash/tvnha/releases/latest"
    /** Đã tự kiểm tra trong lần mở app này: bấm "Để sau" thì tới lần mở app sau mới hỏi lại. */
    private var checked = false

    private class Release(val build: Int, val apk: String)

    private fun latest(): Release? {
        val o = JSONObject(Http.getText(LATEST))
        val build = o.optString("tag_name").removePrefix("build-").toIntOrNull() ?: return null
        val assets = o.optJSONArray("assets") ?: return null
        val apk = (0 until assets.length()).map { assets.getJSONObject(it) }
            .firstOrNull { it.optString("name").endsWith(".apk") }
            ?.optString("browser_download_url")?.takeIf { it.isNotBlank() } ?: return null
        return Release(build, apk)
    }

    @Suppress("DEPRECATION")
    private fun current(a: Activity) = a.packageManager.getPackageInfo(a.packageName, 0).versionCode

    /** [manual] = bấm trong Cài đặt: báo cả khi đã là bản mới nhất hoặc không kết nối được. */
    fun check(a: Activity, manual: Boolean = false) {
        if (!manual) {
            // Bản build trên máy (khoá debug) không cài đè được bằng bản phát hành -> không tự hỏi
            if (checked || (a.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0) return
            checked = true
        } else Ui.toast(a, "Đang kiểm tra bản mới…")
        Bg.run({ latest() }) { r ->
            if (a.isFinishing) return@run
            val rel = r.getOrNull()
            when {
                rel != null && rel.build > current(a) -> ask(a, rel)
                !manual -> Unit
                r.isFailure -> Ui.toast(a, "Không kiểm tra được bản mới · kiểm tra kết nối mạng")
                else -> Ui.toast(a, "Đang dùng bản mới nhất")
            }
        }
    }

    private fun ask(a: Activity, rel: Release) {
        AlertDialog.Builder(a, R.style.Theme_TVNha_Dialog)
            .setTitle("Có bản mới 1.0.${rel.build}")
            .setMessage("Cập nhật ngay? Bản mới cài đè lên bản đang dùng, không mất cài đặt, danh sách kênh và phim đã lưu.")
            .setPositiveButton("Cập nhật") { _, _ -> download(a, rel) }
            .setNegativeButton("Để sau", null)
            .show()
    }

    private fun download(a: Activity, rel: Release) {
        val dlg = AlertDialog.Builder(a, R.style.Theme_TVNha_Dialog)
            .setTitle("Đang tải bản mới…").setMessage("0 MB").setCancelable(false).show()
        // Android 7+: trao file qua FileProvider (thư mục riêng của app);
        // máy cũ hơn trình cài phải tự đọc được file -> để ở bộ nhớ ngoài
        val base = if (Build.VERSION.SDK_INT >= 24) a.cacheDir else a.externalCacheDir ?: a.cacheDir
        val file = File(File(base, "update").apply { mkdirs() }, "tvnha.apk")
        val main = Handler(Looper.getMainLooper())
        // Luồng riêng: file vài chục MB, không giữ chỗ luồng nền chung (Bg) đang tải danh sách phim
        Thread {
            val r = runCatching {
                Http.stream(rel.apk) { input ->
                    file.outputStream().use { out ->
                        val buf = ByteArray(64 * 1024)
                        var total = 0L
                        var shown = 0L
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            total += n
                            val mb = total shr 20
                            if (mb != shown) { shown = mb; main.post { dlg.setMessage("$mb MB") } }
                        }
                    }
                }
            }
            main.post {
                if (a.isFinishing || a.isDestroyed) return@post
                dlg.dismiss()
                r.onSuccess { install(a, file) }
                    .onFailure { Ui.toast(a, "Không tải được bản mới: ${it.message ?: it.javaClass.simpleName}", long = true) }
            }
        }.start()
    }

    private fun install(a: Activity, f: File) {
        val uri = if (Build.VERSION.SDK_INT >= 24) FileProvider.getUriForFile(a, "${a.packageName}.files", f) else Uri.fromFile(f)
        val i = Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        // Lần đầu máy sẽ hỏi cho phép TV Nhà cài ứng dụng (nguồn không xác định)
        try { a.startActivity(i) } catch (_: ActivityNotFoundException) {
            Ui.toast(a, "Máy không mở được trình cài ứng dụng", long = true)
        }
    }
}
