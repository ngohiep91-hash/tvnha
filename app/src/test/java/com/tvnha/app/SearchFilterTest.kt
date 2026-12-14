package com.tvnha.app

import org.junit.Assert.assertEquals
import org.junit.Test

class SearchFilterTest {
    /** Trang 2+ của kết quả tìm đọc lại bộ lọc từ khoá hàng: key() và parse() phải khớp nhau. */
    @Test fun keyRoundTrip() {
        val full = SearchFilter(
            keyword = "Tom & Jerry, phần 2",
            type = MovieType.SERIES,
            category = "hanh-dong" to "Hành Động, Phiêu lưu",
            country = "han-quoc" to "Hàn Quốc",
            year = 2023,
            lang = SearchLang.DUB,
            sort = SearchSort.YEAR_ASC,
        )
        assertEquals(full, SearchFilter.parse(full.key()))
        assertEquals(SearchFilter(), SearchFilter.parse(SearchFilter().key()))
    }
}
