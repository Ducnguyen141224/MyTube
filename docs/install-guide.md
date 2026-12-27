# Hướng dẫn cài đặt **MyTube** (Android TV & LG webOS)

Tài liệu này hướng dẫn từng bước cài đặt **MyTube** lên **Android TV / Google TV** và **LG webOS TV (2022–2026 / webOS 22–26)** kèm cách gia hạn ứng dụng tự động để không bị xóa sau 1.000 giờ Developer Mode.

---

## 1. Cài đặt trên Android TV / Google TV

Yêu cầu: **Android 8.0+ (API 26+)**, khuyến nghị TV/Box từ 1 GB RAM trở lên (chế độ tiết kiệm RAM sẽ tự động tắt hiệu ứng ánh sáng viền trên thiết bị ≤ 2 GB RAM).

### Cách 1: Cài bằng Downloader (nhanh nhất trên TV)
1. Trên TV, mở **Cài đặt → Ứng dụng → Bảo mật & hạn chế → Nguồn không xác định** (trên Google TV: **Hệ thống → Giới thiệu → Nhấn 7 lần vào “Bản dựng OS Android TV”**, sau đó bật **Cài đặt ứng dụng không rõ nguồn gốc** cho ứng dụng *Downloader*).
2. Cài **Downloader by AFTVnews** từ Google Play Store.
3. Mở *Downloader*, nhập đường dẫn tải tệp **`MyTube-tv-v*.apk`** từ trang GitHub Releases của dự án.
4. Nhấn **Cài đặt** → mở **MyTube** ngay từ màn hình chính Android TV (Leanback).

### Cách 2: Cài qua ADB từ máy tính Windows / macOS / Linux
1. Trên Android TV: **Cài đặt → Tùy chọn thiết bị → Giới thiệu → nhấn 7 lần vào Số bản dựng**.
2. Vào **Tùy chọn nhà phát triển**, bật **Gỡ lỗi USB / Gỡ lỗi qua mạng (ADB debugging)** và ghi lại địa chỉ IP của TV (ví dụ `192.168.1.50`).
3. Trên máy tính đã cài `adb` (Android SDK Platform-Tools), chạy:
   ```powershell
   adb connect 192.168.1.50:5555
   adb install -r path\to\MyTube-tv-debug.apk
   adb shell am start -n com.mytube.tv/.MainActivity
   ```
   *(Với bản phát hành đã ký: thay tên tệp thành APK release và kiểm chứng trước bằng `apksigner verify --print-certs <file.apk>`).*

### Cách 3: Cài qua USB
1. Chép tệp APK vào USB định dạng FAT32/exFAT.
2. Cắm vào TV, mở trình quản lý tệp (như *FX File Explorer* hoặc *X-Plore*), chọn tệp APK và nhấn **Cài đặt**.

### Cập nhật phiên bản mới
MyTube tích hợp bộ kiểm tra cập nhật qua GitHub Releases (**Cài đặt → Giới thiệu → Kiểm tra cập nhật**). Ứng dụng bắt buộc xác minh mã kiểm tra **SHA-256** trước khi cho phép cài đặt; mọi tệp sai mã băm sẽ tự động bị từ chối.

---

## 2. Cài đặt trên LG webOS TV (webOS 22–26)

> **Lưu ý quan trọng về Developer Mode:** Ứng dụng cài qua Developer Mode trên LG TV (chưa root) sẽ tự hết hạn sau **1.000 giờ (~41 ngày)** và bị TV xóa nếu không gia hạn. Hãy dùng **webOS Dev Manager** (bật tự gia hạn) hoặc **Homebrew Channel** để dùng lâu dài.

### Bước 1: Bật Developer Mode trên TV LG
1. Tạo tài khoản miễn phí tại [LG Developer](https://webostv.developer.lge.com/).
2. Trên TV LG, mở **LG Content Store / Apps**, tìm và cài ứng dụng **Developer Mode**.
3. Mở *Developer Mode*, đăng nhập tài khoản LG Developer của bạn.
4. Gạt **Dev Mode Status** sang **ON** (TV sẽ yêu cầu khởi động lại).
5. Sau khi TV bật lại, mở *Developer Mode*, bật **Key Server** sang **ON** và ghi lại:
   - **IP Address** (ví dụ `192.168.1.60`)
   - **Passphrase** (6 ký tự chữ/số)

### Cách A: Cài bằng **webOS Dev Manager** (Khuyên dùng — có gia hạn tự động!)
1. Tải **webOS Dev Manager** (desktop app mã nguồn mở từ `webosbrew/dev-manager-desktop`) về máy tính.
2. Mở ứng dụng → **Add Device** → nhập tên, **IP Address**, cổng `9922`, tên người dùng `prisoner` và **Passphrase** ở Bước 1.
3. Chọn thiết bị vừa thêm → **Install** → trỏ tới tệp **`com.mytube.tv_*.ipk`**.
4. **Cài đặt gia hạn tự động (Auto-renew):**
   - Trong *webOS Dev Manager*, bật tùy chọn **Auto-renew Developer Mode session** (hoặc tạo lịch chạy định kỳ `extend` mỗi 2–3 tuần) để phiên 1.000 giờ luôn được reset tự động trước khi hết hạn.
5. Nếu muốn sao lưu đề phòng TV reset, vào **MyTube → Cài đặt → Nhập / xuất → Xuất bản sao lưu (JSON)**.

### Cách B: Cài qua dòng lệnh `@webos-tools/cli`
1. Cài CLI trên máy tính:
   ```powershell
   npm install -g @webos-tools/cli
   ```
2. Đăng ký TV và lấy SSH key:
   ```powershell
   ares-setup-device -a lgtv -i "host=192.168.1.60" -i "port=9922" -i "username=prisoner"
   ares-novacom --device lgtv --getkey
   ```
   *(Nhập **Passphrase** 6 ký tự khi được hỏi).*
3. Cài đặt và khởi chạy MyTube:
   ```powershell
   ares-install --device lgtv path\to\com.mytube.tv_1.0.0_all.ipk
   ares-launch --device lgtv com.mytube.tv
   ```
4. Xem log gỡ lỗi (nếu cần):
   ```powershell
   ares-inspect --device lgtv --app com.mytube.tv
   ```

> **Lưu ý webOS 26:** Không ghi thủ công tệp thực thi vào `/tmp` (trên webOS 26 phân vùng này bị giới hạn quyền). Luôn cài gói `.ipk` bằng `ares-install` hoặc *webOS Dev Manager*.

### Cách C: Cài qua **Homebrew Channel** (Cho TV đã root / RootMyTV / crashd)
1. Nếu TV LG của bạn đã cài **webOS Homebrew Channel**, ứng dụng được duy trì vĩnh viễn và **không bị giới hạn 1.000 giờ**.
2. Cài tệp `.ipk` thông qua *webOS Dev Manager* (mục Homebrew Channel) hoặc `ares-install`, hoặc thêm repository URL của MyTube (khi đã phát hành) vào Homebrew Channel để tự động cập nhật.

---

## 3. Thiết lập lần đầu trên TV

1. **Đăng nhập Google (tùy chọn):** Mở thanh trái → **Tài khoản** → dùng camera điện thoại quét **mã QR** trên màn hình TV (hoặc truy cập `youtube.com/activate` và nhập mã 8 ký tự). Ứng dụng vẫn xem YouTube không quảng cáo đầy đủ nếu không đăng nhập (dùng danh sách đăng ký cục bộ + RSS).
2. **Bảo vệ màn hình OLED:** Trên TV LG OLED hoặc OLED Android TV, bật **Cài đặt → Giao diện → Đen tuyền OLED** và giữ **Trình bảo vệ màn hình OLED** (mặc định bật sau 2 phút).
3. **Phím tắt điều khiển LG Magic Remote / hồng ngoại:**
   - **Đỏ:** Bỏ qua thủ công / bình chọn đoạn SponsorBlock hiện tại
   - **Xanh lá:** Mở menu cài đặt phát nhanh
   - **Vàng:** Bật/tắt phụ đề (CC)
   - **Xanh dương:** Bật/tắt Thống kê chi tiết (*Stats for Nerds*)
   - **Giữ nút OK khi xem:** Tua nhanh **2×**
4. **LAN Cast:** Vào **Cài đặt / Thanh trái → LAN Cast** → quét mã QR trên điện thoại (cùng Wi-Fi) để gửi link YouTube thẳng lên TV.
