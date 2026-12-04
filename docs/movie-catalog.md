# Mục Phim — lớp interface & định dạng dữ liệu

Giao diện mục Phim (`MoviesActivity`, `MovieDetailActivity`) chỉ làm việc với
interface `MovieSource` trong `app/src/main/java/com/tvnha/app/Movies.kt`:

```kotlin
interface MovieSource {
    val name: String
    fun home(): List<MovieRow>          // các hàng poster ở trang chính
    fun search(query: String): List<Movie>
    fun detail(id: String): MovieDetail // thông tin + danh sách tập
}
```

Các hàm chạy ở luồng nền, được phép gọi mạng và ném lỗi (giao diện tự báo lỗi).
Muốn thêm nguồn mới: viết một class implement `MovieSource`, rồi trả nó ra ở
`MovieSources.current()`.

## Cấu hình

**Cài đặt → Nguồn phim (Base URL)**, nằm trong phần ẩn: bấm OK 5 lần vào dòng phiên bản ở cuối trang Cài đặt.

- Link **không** kết thúc bằng `.json` → app coi là **Base URL** và gọi API bên dưới.
- Link kết thúc bằng `.json` → app đọc như **một file danh mục tĩnh** (xem cuối trang).

## API theo Base URL

Ví dụ Base URL `https://api.example.com/v1` (dấu `/` ở cuối được bỏ qua):

| Yêu cầu | Trả về |
|---|---|
| `GET {base}/home` | `{ "rows": [ { "title": "…", "items": [Movie, …] } ] }` |
| `GET {base}/search?q=<từ khoá>` | `{ "items": [Movie, …] }` |
| `GET {base}/movie/<id>` | một `Movie` đầy đủ (có `description`, `genres`, `url` hoặc `episodes`) |

`<id>` và từ khoá được mã hoá URL. Mọi phản hồi là JSON UTF-8, HTTP 200.

### Đối tượng `Movie`

```json
{
  "id": "phim-bo-a",
  "title": "Phim bộ A",
  "year": 2025,
  "badge": "Tập 12",
  "poster": "https://…/poster.jpg",
  "backdrop": "https://…/backdrop.jpg",
  "description": "Mô tả phim…",
  "genres": ["Tâm lý", "Gia đình"],
  "url": "https://…/phim-le.m3u8",
  "episodes": [
    { "name": "Tập 1", "url": "https://…/1.m3u8" },
    { "name": "Tập 2", "url": "https://…/2.m3u8", "referer": "https://…/", "userAgent": "…" }
  ]
}
```

| Trường | Bắt buộc | Ghi chú |
|---|---|---|
| `title` | ✔ | Tên phim |
| `id` | ✔ với API | Dùng để gọi `/movie/<id>` |
| `poster` / `backdrop` |  | Ảnh dọc 2:3 / ảnh ngang 16:9 |
| `year`, `badge`, `description` |  | Hiện ở banner và trang chi tiết |
| `genres` |  | Chỉ cần ở `/movie/<id>` |
| `url` |  | Phim lẻ: một link phát (HLS `.m3u8`, MP4, DASH) |
| `episodes[]` |  | Phim bộ: `name`, `url`, tuỳ chọn `referer`, `userAgent`. Có `episodes` thì bỏ qua `url` |

Trong `/home` và `/search` chỉ cần các trường hiển thị (`id`, `title`, `poster`, `backdrop`, `year`, `badge`, `description`).
Link phát chỉ cần có ở `/movie/<id>`.

## Danh mục tĩnh (.json)

Một file chứa tất cả, cùng dạng với `/home`. Mỗi `Movie` trong `items` đã kèm luôn `url` hoặc `episodes`.
App tự tìm kiếm theo tên trong file và tải lại sau mỗi 30 phút.

`samples/catalog-demo.json` là danh mục mẫu dùng phim mở (Blender Foundation, giấy phép CC-BY) để thử giao diện.
