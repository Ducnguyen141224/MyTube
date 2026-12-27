# MyTube

Ứng dụng xem YouTube **không quảng cáo** tối ưu cho màn hình lớn (10-foot UI, điều khiển remote/D-pad) trên **Android TV / Google TV** và **LG webOS TV (webOS 22–26 / Chromium 87–132)**, theo phong cách **YouTube on TV (Cobalt 2025/2026)**, siêu mượt, tiết kiệm RAM và bảo vệ màn hình OLED.

- **Giấy phép:** [GPLv3+](LICENSE) (cho phép tích hợp tùy chọn `NewPipeExtractor v0.27.1` làm nguồn dự phòng cuối cùng trên Android TV)
- **Phiên bản:** `1.0.1` (`versionCode = 2` Android TV, `com.mytube.tv` `1.0.1` LG webOS)
- **Ngôn ngữ:** Tiếng Việt (100%) & Tiếng Anh (`1.260` khóa song ngữ đồng bộ qua `shared/i18n/`)

---

## Tính năng chính

- **Không quảng cáo từ gốc:** Gọi trực tiếp InnerTube API theo chiến lược multi-client waterfall (`VISIONOS` HLS 4K → `TVHTML5 v5 + yt-dlp/ejs` → `IOS` xoay visitor → `ANDROID_VR` AV1/VP9 → `ANDROID` 360p fallback → tùy chọn `NewPipeExtractor`), lọc sạch 20 `AD_RENDERERS` & 5 `AD_MARKERS`.
- **Giao diện YouTube on TV 2025/2026:** Nền tối `#0F0F0F` + chế độ **Đen tuyền OLED `#000000`**, 7 màu nhấn (mặc định `#FF0033`), safe-zone overscan `48×27px`, thanh điều hướng trái thu gọn `72px` → mở rộng `248px`, focus animation chỉ dùng GPU `transform: scale(1.06)`.
- **Trình phát 4K mượt & tiết kiệm RAM:**
  - **Android TV:** 1 instance `Media3 ExoPlayer` dùng chung trên `SurfaceView` (không dùng `TextureView`), hỗ trợ HDR (`PQ`/`HLG`/`BT.2020`), `LocalStreamProxy` nội bộ.
  - **LG webOS:** **Shaka Player** (MSE) kèm Node.js Luna JS Service (`com.mytube.tv.service`) chạy `yt-dlp/ejs` trực tiếp trong V8 + loopback HTTP proxy có bí mật 48 hex & CORS bypass.
  - **OSD chuẩn 2025/2026:** Tiêu đề tĩnh góc trên trái, **ưu tiên focus seekbar** (trái/phải tua `-10s/+10s`, giữ để tăng tốc, Storyboard preview giới hạn LRU 16 MB, vạch màu 11 danh mục SponsorBlock, biểu đồ heatmap Most Replayed), thanh điều khiển 3 cụm (Kênh/Mô tả-Chương/Đăng ký · Trước/Phát/Tiếp · Thích/Không thích RYD/Bình luận/Lưu/CC/Cài đặt), giữ OK để tua nhanh **2×**.
- **Dịch vụ cộng đồng & Tiện ích:** SponsorBlock (11 danh mục + skip/mute/ask/show + Unskip + bình chọn), DeArrow (tiêu đề & thumbnail), Return YouTube Dislike, Phụ đề tùy biến kèm khử lặp dòng SmartTube, Ambient Glow nhẹ (tự tắt trên thiết bị RAM thấp), Shorts (1 player duy nhất), Live + Live Chat chỉ đọc, Music Mode + trình bảo vệ màn hình OLED dịch chuyển pixel, Đăng nhập **TV Device Code kèm mã QR**, **LAN Cast**, Chế độ ẩn danh, Tìm kiếm giọng nói (Android TV), Nhập/Xuất dữ liệu (Takeout/NewPipe/OPML/FreeTube/JSON), Kiểm tra cập nhật SHA-256.

---

## Cấu trúc dự án

```text
MyTube/
├── docs/
│   ├── innertube-contract.md   # Đặc tả client profiles, waterfall, 20 AD_RENDERERS, API ngoài
│   ├── tv-design-system.md     # Token màu OLED, typography 10-foot, OSD, bản đồ phím remote
│   ├── install-guide.md        # Hướng dẫn cài đặt Android TV & LG webOS (VN)
│   ├── dii-review-checklist.md # Bảng kiểm rà soát độc lập W01–W19, A01–A25, R01–R08, U01
│   └── THIRD_PARTY_NOTICES.md  # Ghi công bản quyền MIT / Apache-2.0 / Unlicense / ISC / GPLv3+
├── shared/
│   ├── ejs/                    # Bundle yt-dlp/ejs (yt.solver.{core,lib}.min.js + SHA-256)
│   ├── i18n/                   # en.json, vi.json (1.260 key) & check-parity.mjs
│   └── fixtures/               # JSON mẫu kiểm thử chéo 2 nền tảng
├── android-tv/
│   ├── core/                   # Pure JVM Kotlin: InnerTube, EJS (quickjs-kt), Proxy, Services
│   ├── core-android/           # Room DB, Keystore AES-256-GCM, DataStore, Backup, LAN Cast, Updater
│   └── app-tv/                 # Jetpack Compose for TV + Media3 SurfaceView 10-foot UI
├── webos/
│   ├── service/                # Node.js Luna JS Service (com.mytube.tv.service) + Proxy + V8 EJS
│   ├── app/                    # React 18 + Vite (chrome87) + Shaka Player + Spatial Nav
│   └── packaging/              # appinfo.json, assets PNG, build-ipk.mjs (.ipk via ares-package)
├── .github/workflows/          # android-tv.yml & webos.yml
└── tasks/                      # Kế hoạch & checklist triển khai (plan.md, todo.md)
```

---

## Build & Kiểm thử nhanh

### Kiểm tra từ điển song ngữ
```bash
node shared/i18n/check-parity.mjs
```

### Android TV (JDK 21, Android SDK 36)
```bash
cd android-tv
./gradlew :core:test :core-android:testDebugUnitTest :app-tv:testDebugUnitTest :app-tv:assembleDebug
```

### LG webOS (Node.js 22+, `@webos-tools/cli`)
```bash
# Service
cd webos/service && npm install && npm run typecheck && npm test && npm run build && npm run check-rss

# App
cd ../app && npm install && npm test && npm run build

# Đóng gói .ipk
node ../packaging/build-ipk.mjs
```

Xem hướng dẫn cài đặt chi tiết lên TV thật tại [docs/install-guide.md](docs/install-guide.md).

---

## Bản quyền & Ghi công

Phát hành theo giấy phép **GNU General Public License v3.0 or later (GPLv3+)** — xem [LICENSE](LICENSE) và [docs/THIRD_PARTY_NOTICES.md](docs/THIRD_PARTY_NOTICES.md).
