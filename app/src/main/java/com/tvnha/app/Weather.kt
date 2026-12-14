package com.tvnha.app

import org.json.JSONObject

data class WeatherNow(
    val city: String,
    val temp: Int,
    val code: Int,      // mã thời tiết WMO
    val isDay: Boolean,
    val high: Int?,
    val low: Int?,
    val humidity: Int?,
)

/**
 * Thời tiết theo vị trí của mạng (IP), không cần quyền vị trí:
 *  - Vị trí: ipwho.is (dự phòng ipapi.co)
 *  - Thời tiết: Open-Meteo
 * Lưu tạm 30 phút để không gọi mạng liên tục.
 */
object WeatherRepo {
    private const val MAX_AGE = 30 * 60 * 1000L
    @Volatile private var cached: WeatherNow? = null
    @Volatile private var cachedAt = 0L

    fun peek(): WeatherNow? = cached

    /** Gọi cb trên luồng giao diện; null nếu tắt thời tiết hoặc lỗi mạng. */
    fun get(cb: (WeatherNow?) -> Unit) {
        if (!Prefs.weatherEnabled) { cb(null); return }
        val c = cached
        if (c != null && System.currentTimeMillis() - cachedAt < MAX_AGE) { cb(c); return }
        Bg.run({ fetch() }) { r ->
            val w = r.getOrNull()
            if (w != null) { cached = w; cachedAt = System.currentTimeMillis() }
            cb(w ?: cached)
        }
    }

    private class Loc(val city: String, val lat: Double, val lon: Double)

    private fun locate(): Loc {
        try {
            val j = JSONObject(Http.getText("https://ipwho.is/?fields=success,city,latitude,longitude"))
            if (j.optBoolean("success")) return Loc(j.optString("city"), j.getDouble("latitude"), j.getDouble("longitude"))
        } catch (_: Exception) { }
        // Dự phòng cũng qua https (ip-api.com bản miễn phí chỉ có http, lộ vị trí trên đường truyền)
        val j = JSONObject(Http.getText("https://ipapi.co/json/"))
        return Loc(j.optString("city"), j.getDouble("latitude"), j.getDouble("longitude"))
    }

    private fun fetch(): WeatherNow {
        val loc = locate()
        val url = "https://api.open-meteo.com/v1/forecast?latitude=${loc.lat}&longitude=${loc.lon}" +
            "&current=temperature_2m,relative_humidity_2m,weather_code,is_day" +
            "&daily=temperature_2m_max,temperature_2m_min&timezone=auto&forecast_days=1"
        val j = JSONObject(Http.getText(url))
        val cur = j.getJSONObject("current")
        val daily = j.optJSONObject("daily")
        fun day(k: String) = daily?.optJSONArray(k)?.optDouble(0)?.takeIf { !it.isNaN() }?.let { Math.round(it).toInt() }
        return WeatherNow(
            city = cityVi(loc.city),
            temp = Math.round(cur.getDouble("temperature_2m")).toInt(),
            code = cur.optInt("weather_code"),
            isDay = cur.optInt("is_day", 1) == 1,
            high = day("temperature_2m_max"),
            low = day("temperature_2m_min"),
            humidity = if (cur.has("relative_humidity_2m")) cur.optInt("relative_humidity_2m") else null,
        )
    }

    private fun cityVi(c: String) = when (c.trim()) {
        "Ho Chi Minh City", "Ho Chi Minh", "Saigon" -> "TP. Hồ Chí Minh"
        "Hanoi", "Ha Noi" -> "Hà Nội"
        "Da Nang", "Danang" -> "Đà Nẵng"
        "Haiphong", "Hai Phong" -> "Hải Phòng"
        "Can Tho" -> "Cần Thơ"
        "Bien Hoa" -> "Biên Hòa"
        "Nha Trang" -> "Nha Trang"
        "Hue" -> "Huế"
        "Vung Tau" -> "Vũng Tàu"
        "Thu Duc" -> "Thủ Đức"
        "Da Lat", "Dalat" -> "Đà Lạt"
        "Buon Ma Thuot" -> "Buôn Ma Thuột"
        "Quy Nhon" -> "Quy Nhơn"
        "Vinh" -> "Vinh"
        else -> c
    }

    /** Mô tả tiếng Việt theo mã WMO. */
    fun text(code: Int) = when (code) {
        0 -> "Trời quang"
        1 -> "Ít mây"
        2 -> "Có mây"
        3 -> "Nhiều mây"
        45, 48 -> "Sương mù"
        51, 53, 55, 56, 57 -> "Mưa phùn"
        61, 63, 66 -> "Mưa"
        65, 67 -> "Mưa to"
        71, 73, 75, 77, 85, 86 -> "Tuyết"
        80, 81 -> "Mưa rào"
        82 -> "Mưa rào lớn"
        95 -> "Dông"
        96, 99 -> "Dông, mưa đá"
        else -> "—"
    }

    fun icon(code: Int, isDay: Boolean) = when (code) {
        0 -> if (isDay) R.drawable.ic_w_sun else R.drawable.ic_w_moon
        1, 2 -> if (isDay) R.drawable.ic_w_partly else R.drawable.ic_w_moon
        3 -> R.drawable.ic_w_cloud
        45, 48 -> R.drawable.ic_w_fog
        95, 96, 99 -> R.drawable.ic_w_storm
        in 51..82 -> R.drawable.ic_w_rain
        else -> R.drawable.ic_w_cloud
    }
}
