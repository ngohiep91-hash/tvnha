# Khoá ký APK

APK trên GitHub Releases được ký bằng một khoá cố định để bản mới **cài đè** được bản cũ.

- Khoá nằm trên máy: `~/tv-nha-signing/tvnha-release.p12` (alias `tvnha`, PKCS12), mật khẩu trong `password.txt`.
- **Không bao giờ** đưa các file này vào repo.
- **Mất khoá = không cập nhật được nữa** (phải gỡ app, cài lại, mất cài đặt). Hãy sao lưu thư mục `~/tv-nha-signing` vào nơi an toàn (trình quản lý mật khẩu, USB cất riêng…).

## GitHub Secrets cần có

Repo → **Settings → Secrets and variables → Actions → New repository secret**

| Tên secret | Giá trị |
|---|---|
| `TVNHA_KEYSTORE_BASE64` | toàn bộ nội dung `~/tv-nha-signing/keystore-base64.txt` |
| `TVNHA_KEYSTORE_PASSWORD` | nội dung `~/tv-nha-signing/password.txt` |

Thiếu secret thì bước build trên GitHub sẽ báo lỗi (cố ý, để không phát hành APK ký sai khoá).
