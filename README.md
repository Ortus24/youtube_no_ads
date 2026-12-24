# VibeTube

Ứng dụng xem YouTube Android siêu nhẹ (~1.68 MB) viết bằng **Kotlin**, tối ưu hiệu năng mượt mà cho mọi thiết bị **Android 8.0 trở lên** (đặc biệt tối ưu cho các máy cấu hình phổ thông như chip Unisoc T606 / RAM thấp).

---

## Tính năng nổi bật

### 1. Chặn quảng cáo đa tầng & SponsorBlock
- **Tầng mạng ([AdBlocker.kt](app/src/main/java/com/vibecode/vibetube/adblock/AdBlocker.kt)):** Chặn các domain/endpoint quảng cáo và theo dõi trước khi tải, có danh sách cho qua nhanh O(1) cho luồng video và ảnh thumbnail để giữ tốc độ lướt mượt.
- **Tầng phát video & Shorts ([VibeScripts.kt](app/src/main/java/com/vibecode/vibetube/adblock/VibeScripts.kt)):**
  - Lọc sạch quảng cáo đầu video, giữa video (`adPlacements`, `playerAds`, `adSlots`) mà không ảnh hưởng tới tiêu đề, kênh, nút Đăng ký, Like/Dislike hay Bình luận.
  - Chặn banner tài trợ ngoài bảng tin và trong trang xem video.
  - Lọc bài tài trợ trong **YouTube Shorts** ngay từ API (`reel_watch_sequence`) kèm tự động bỏ qua tức thì nếu gặp bài quảng cáo.
- **SponsorBlock:** Tự động tua qua các đoạn đọc tài trợ/quảng cáo lồng trong nội dung video.

### 2. Đồng bộ 100% tài khoản & giao diện tối giản AMOLED
- Đăng nhập trực tiếp tài khoản Google/YouTube: đồng bộ đầy đủ **Lịch sử xem, Kênh đăng ký, Danh sách phát, Like/Dislike và Bình luận**.
- Giao diện nền đen thuần **AMOLED (`#000000`)**, thanh tiến độ đỏ YouTube đặc trưng, hiệu ứng **Skeleton Shimmer** tức thì khi chuyển tab/mở video/mở kênh giúp không bị cảm giác đơ màn hình.
- Hỗ trợ đầy đủ thao tác quen thuộc: **chạm đúp trái/phải tua ±10s**, **nhấn giữ màn hình tăng tốc 2x**, chỉnh chất lượng, phụ đề (CC), toàn màn hình ngang, kéo bảng Bình luận / Mô tả không bị cắt mép trên.

### 3. Thu nhỏ trong app & Cửa sổ nổi hệ thống (PiP)
- **Thu nhỏ video trong ứng dụng (Miniplayer):** Vuốt xuống trực tiếp từ khung video (hoặc bấm nút `v` góc trên trái / bấm vào kênh đang xem) để thu nhỏ video thành cửa sổ nổi góc dưới phải, vừa tiếp tục phát vừa lướt danh sách video hoặc xem trang kênh mà **không ngắt hình / không tải lại**.
- Chọn lại đúng video đang thu nhỏ ngoài danh sách sẽ **phóng to mượt về đúng giây đang xem dở**.
- **Cửa sổ nổi hệ thống (Picture-in-Picture):** Tự động thu nhỏ thành cửa sổ nổi 16:9 sắc nét khi thoát ra màn hình chính Android, tích hợp đủ 3 nút điều khiển **Lùi 10s / Phát-Tạm dừng / Tua 10s**.

### 4. Phát trong nền, Thông báo tiện ích & Hẹn giờ tắt
- **Phát âm thanh nền & khóa màn hình ([MediaPlaybackService.kt](app/src/main/java/com/vibecode/vibetube/service/MediaPlaybackService.kt)):** Giữ phát liên tục khi tắt màn hình, kèm thanh điều khiển đầy đủ trên màn hình khóa & thanh thông báo (**Lùi 10s · Phát/Dừng · Tua 10s · Nút `✕` tắt hẳn ứng dụng chạy ngầm**).
- **Hẹn giờ tắt ứng dụng (Sleep Timer):** Hỗ trợ **Tắt**, **Khi video kết thúc**, **15 / 30 / 45 / 60 phút (1 tiếng)** và **Tùy chỉnh giờ & phút**, hoạt động chính xác cả khi khóa màn hình.

### 5. Trò chuyện trực tiếp (Live Chat) thời gian thực
- Tự động nhận diện các buổi **Livestream** và hiển thị thẻ **Trò chuyện trực tiếp** ngay bên dưới tiêu đề kênh.
- Mở khung Live Chat nền đen AMOLED ngay dưới khung video 16:9, **chỉ hiển thị tin nhắn mới theo thời gian thực** (ẩn toàn bộ tin nhắn cũ khi mở) và hỗ trợ gửi bình luận trực tiếp bằng tài khoản đã đăng nhập.

### 6. Chế độ Mượt cho máy cấu hình phổ thông
- Chặn giải mã phần mềm AV1 (ưu tiên H.264 / VP9 phần cứng) và tắt hiệu ứng làm mờ / Ambient Mode nặng GPU.
- Quản lý bộ nhớ thông minh: tải lười các thành phần phụ (`Live Chat`, feed nền) và tự giải phóng RAM khi hệ thống thiếu bộ nhớ.

---

## Cấu trúc mã nguồn

```text
app/src/main/
├── AndroidManifest.xml
├── java/com/vibecode/vibetube/
│   ├── MainActivity.kt                  # Giao diện chính, Miniplayer, PiP, Live Chat, Hẹn giờ tắt
│   ├── adblock/
│   │   ├── AdBlocker.kt                 # Bộ lọc quảng cáo tầng mạng
│   │   └── VibeScripts.kt               # Script chặn quảng cáo, Shorts, Live Chat, cử chỉ & UI
│   ├── data/
│   │   └── AppPreferences.kt            # Lưu tùy chọn người dùng & bộ đếm quảng cáo
│   ├── service/
│   │   └── MediaPlaybackService.kt      # Dịch vụ phát nền & thông báo điều khiển media
│   └── ui/
│       └── VibeWebView.kt               # WebView hỗ trợ duy trì phát khi tắt màn hình
└── res/
    ├── layout/                          # Giao diện chính, Cài đặt, Hẹn giờ tắt
    ├── drawable/                        # Biểu tượng đơn sắc tối giản & khung Skeleton
    └── values/                          # Chuỗi ngôn ngữ, màu sắc AMOLED & theme
```

---

## Cài đặt nhanh (APK)

1. Tải file `VibeTube-v3.24.apk` ở mục **Releases**.
2. Mở file `.apk` trên điện thoại Android (Android 8.0+) và cấp quyền **Cài đặt ứng dụng không xác định** nếu hệ thống yêu cầu.
3. Hoặc cài qua cáp USB bằng ADB:
   ```powershell
   adb install -r VibeTube-v3.24.apk
   ```

---

## Tự build từ mã nguồn

Yêu cầu: **JDK 17** và **Android SDK (API 35)**.

```powershell
.\gradlew.bat assembleRelease
```

File APK thành phẩm nằm tại:
```text
app/build/outputs/apk/release/app-release.apk
```

---

## Quyền riêng tư & Bảo mật
- Ứng dụng không thu thập dữ liệu cá nhân, không gửi dữ liệu ra máy chủ bên thứ ba ngoài kết nối trực tiếp tới YouTube và API công khai của SponsorBlock (khi người dùng bật SponsorBlock).
- Toàn bộ phiên đăng nhập được lưu cục bộ trong `CookieManager` của thiết bị.
