# VibeTube — Ứng dụng xem YouTube siêu nhẹ cho nubia V70 Design

Ứng dụng Android native siêu nhẹ viết bằng Kotlin, tối ưu riêng cho cấu hình **nubia V70 Design (MyOS 14 / Android 14, chip Unisoc T606 1.6GHz, màn hình 1600×720)**.

## Tính năng chính
- **Chặn quảng cáo đa tầng**:
  - Chặn tên miền & endpoint quảng cáo/theo dõi ngay ở tầng mạng (`AdBlocker.kt`) trước khi tải.
  - Lọc bỏ `adPlacements`, `playerAds`, `adSlots` và thẻ bài tài trợ ngay từ JSON API của YouTube.
  - Tự động bỏ qua đoạn quảng cáo tài trợ bên trong video (**SponsorBlock**).
- **Cửa sổ nổi (Picture-in-Picture Android 14)**:
  - Nhấn nút **Cửa sổ nổi** trên thanh công cụ để thu nhỏ video thành cửa sổ nổi full khung hình 16:9 không bị che chữ.
  - Hỗ trợ tự động thu nhỏ khi bấm Home + nút điều khiển **Lùi 10s / Phát-Tạm dừng / Tua 10s** trực tiếp trên cửa sổ nổi.
- **Phát trong nền & tắt màn hình**:
  - Dùng `MediaPlaybackService` chuẩn Android 14 (`mediaPlayback`) giúp nghe nhạc/video mượt khi khóa màn hình hoặc chuyển app khác.
- **Chế độ Mượt T606 (mặc định BẬT)**:
  - Chặn giải mã phần mềm AV1 (ép YouTube phát H.264/VP9 chạy bằng nhân phần cứng của chip Unisoc T606 để không giật lag/nóng máy).
  - Ưu tiên độ phân giải khớp màn hình HD+ 720p và tắt hiệu ứng làm mờ/ánh sáng nền (Ambient Mode) gây tụt FPS trên GPU Mali-G57 MP1.

## Cách cài đặt lên điện thoại
1. Copy file `VibeTube-v1.0-nubiaV70.apk` sang điện thoại (qua cáp USB, Zalo/Telegram gửi file, hoặc Google Drive).
2. Mở file APK trên điện thoại và cho phép **Cài đặt ứng dụng không xác định** nếu MyOS hỏi.
3. Nếu muốn cài trực tiếp qua cáp USB (bật Gỡ lỗi USB trên điện thoại):
   ```powershell
   adb install -r VibeTube-v1.0-nubiaV70.apk
   ```

## Build lại từ mã nguồn
```powershell
.\gradlew.bat assembleRelease
```
File APK xuất ra tại `app\build\outputs\apk\release\app-release.apk`.
