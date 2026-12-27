# Kế hoạch tổng thể phát triển **MyTube** (Android TV & LG webOS)

> **Cơ sở nghiên cứu:** Mã nguồn [`Avaneesh-Inamdar/Stream-Tube-Desktop`](https://github.com/Avaneesh-Inamdar/Stream-Tube-Desktop) tại commit `09b6101` (`2026-12-27`, Desktop `v1.2.0` Rust/GPUI/libmpv, Android `v1.2.4` Kotlin/Compose/Media3/NewPipeExtractor, giấy phép MIT), kết hợp tài liệu mới nhất về **Android TV** (`androidx.tv:tv-material:1.1.0`, `Media3 1.11.x`), **LG webOS** (webOS 24/25/26 — Chromium 108/120/132, `@webos-tools/cli`, `Developer Mode`), và thực trạng YouTube **InnerTube / SABR / PO Token / `yt-dlp/ejs`** cuối năm 2026.

---

## 1. Tổng quan & Mục tiêu sản phẩm

**MyTube** là ứng dụng xem YouTube **không quảng cáo** tối ưu cho màn hình lớn (10-foot UI, điều khiển remote/D-pad) trên hai nền tảng:
1. **Android TV / Google TV** (API 26+, ưu tiên Box/TV 1–4 GB RAM, 4K60/HDR).
2. **LG webOS TV** (mục tiêu khuyến nghị: webOS 5.x → 26 / Chromium 68 → 132, cài qua Developer Mode hoặc Homebrew Channel).

**Nguyên tắc cốt lõi:**
- **Không quảng cáo từ gốc (không dùng Web AdBlocker vá víu):** Gọi trực tiếp InnerTube API để phát luồng video/audio (HLS/DASH/adaptive), lọc sạch 20 loại `AD_RENDERERS` ở feed/search/watch-next, kết hợp **SponsorBlock** để tự động bỏ qua đoạn tài trợ, **DeArrow** chống clickbait và **Return YouTube Dislike**.
- **Kế thừa điểm mạnh nhất của CẢ HAI bản Stream-Tube:** Dùng **chiến lược multi-client waterfall + `yt-dlp/ejs`** từ lõi Rust Desktop (`VISIONOS` → `TVHTML5 v5 + EJS` → `IOS` → `ANDROID_VR` → `ANDROID`) thay vì phụ thuộc đơn độc vào `NewPipeExtractor` như bản Android hiện tại.
- **UI/UX chuẩn 10-foot mang thẩm mỹ Stream Tube:** Nền tối `#0F0F0F`, surface `#212121`, 7 màu nhấn (mặc định đỏ `#FF0033`), bo góc mềm, chuyển động mượt 160–240 ms, **Ambient Glow**, **SponsorBlock nhiều màu trên seekbar**, **Most Replayed heatmap**, **Stats for Nerds**, và **bản địa hóa Tiếng Việt (100%) + Tiếng Anh** ngay từ đầu.
- **An toàn pháp lý & bản quyền:** Phát hành theo giấy phép **GPLv3+** (cho phép tích hợp tùy chọn `NewPipeExtractor v0.27.1` làm nguồn dự phòng cuối cùng trên Android TV, đồng thời giữ đầy đủ notice MIT / Apache-2.0 / Unlicense / ISC).

---

## 2. Kết quả nghiên cứu `Stream-Tube-Desktop` (Tóm tắt đối chiếu)

### 2.1 Kiến trúc hiện có trong repo gốc
| Thành phần | Desktop (`src/`, Rust `v1.2.0`) | Android (`Android/StreamTube-Android/`, Kotlin `v1.2.4`) |
| :--- | :--- | :--- |
| **UI / Render** | `gpui-kit 0.10` + patched `gpui-pre` (GPU) | Jetpack Compose (`BOM 2025.10.01`, Material 3, cảm ứng) |
| **Video Engine** | `libmpv` (runtime `libloading`, SW render `bgr0`, ≤60 fps) + **Local HTTP proxy** | `Media3 ExoPlayer 1.8.0` + `TextureView` (không có local proxy) |
| **Trích xuất luồng** | Multi-client InnerTube (`VISIONOS`, `TVHTML5 v5`, `IOS`, `ANDROID_VR`, `ANDROID`) + `yt-dlp/ejs` (Deno/Node/`rquickjs`) + fallback `yt-dlp` | **Chỉ dùng `NewPipeExtractor v0.27.1` (Mozilla Rhino)**, chưa có PO token / SABR / TV-EJS fallback |
| **Ghép video + audio** | `mpv` `edl://` & **HLS master rewrite** (`/h/<id>.m3u8` giảm 30+ biến thể xuống 1 video + 1 audio) | In-memory DASH MPD (`DashManifest.kt`) từ `PROGRESSIVE_HTTP` |
| **Chặn quảng cáo** | Không tải player web YouTube + lọc 20 `AD_RENDERERS` + `AD_MARKERS` | Không tải player web + lọc ad trong `Json.kt` |
| **Dịch vụ cộng đồng** | SponsorBlock (11 loại), DeArrow, RYD, YouTube Annotations Archive, RSS kênh | SponsorBlock, DeArrow, RYD, Call-to-action glow (đọc VTT) |
| **Đăng nhập & Sync** | Song song **TV OAuth Device Code** (`TVHTML5 v7`) + **Browser cookies** (`SAPISIDHASH`) | Song song **TV OAuth Device Code** + **WebView Sign-In** (AES-256-GCM trong `AndroidKeyStore`) |
| **Lưu trữ dữ liệu** | SQLite (`rusqlite 0.43`, WAL, tự phục hồi lỗi) + `settings.json` | Room `2.8.3` (9 bảng, v1, chưa có migration) + DataStore |
| **Ngôn ngữ (i18n)** | **16 ngôn ngữ** (`en` + 15 JSON, có `vi.json` 1.041 key — ~89,4% đã dịch) | Chỉ `en` & `ru` (**chưa có `vi`**, nhiều màn hình còn hardcode EN) |
| **Hỗ trợ TV sẵn có** | Phím tắt tốt, `lan_cast.rs`, `smarttube-subtitles` dedup | `FocusRing.kt`, `TvRippleConfiguration`, `GridCells.Adaptive(340.dp)`, TV Device Code OAuth |
| **Bản quyền** | Code MIT; binary đóng gói `libmpv`/`FFmpeg` **GPLv3+** | Code MIT; nhưng link **`NewPipeExtractor` GPLv3+** |

### 2.2 Các lỗi / rủi ro kỹ thuật phát hiện từ repo gốc (CẦN TRÁNH ở MyTube)
1. **Không có PO Token / SABR trên Android:** `EndScreen.kt` đã phải scrape HTML vì API `player` từ chối request thiếu PO Token; `NewPipeExtractor v0.27.1` đơn lẻ dễ gãy hàng loạt khi YouTube đổi thuật toán.
2. **Không xác thực khi lấy stream video:** `YouTubeRepository.video()` không truyền cookie/token nên video giới hạn tuổi, hội viên, hoặc bitrate cao (Premium) không phát được dù đã đăng nhập.
3. **`TextureView` trên Android:** Bản mobile dùng `texture_view` để animate mini-player; trên Android TV điều này gây tụt khung hình 4K60, mất HDR/hardware tunneling và tốn băng thông GPU. **MyTube TV bắt buộc dùng `SurfaceView`.**
4. **Thiếu HDR & lỗi audio:** `DashManifest.kt` thiếu tín hiệu `PQ`/`HLG`/`BT.2020`; `PlayerManager.kt:640` dùng `audio.distinctBy { it.label }` có thể làm rơi track âm thanh khác ngôn ngữ nếu trùng nhãn.
5. **Tràn RAM trên TV Box yếu (1–2 GB):** `Seekbar.kt` dùng `sheetCache` (`mutableStateMapOf`) không giới hạn kích thước → dễ OOM. Phải thay bằng `LruCache` có giới hạn MB.
6. **Hai `ExoPlayer` đồng thời ở Shorts:** `ShortsScreen.kt` tạo thêm `ExoPlayer` thứ hai không cấu hình buffer/codec/SponsorBlock.
7. **Hardcode OAuth `CLIENT_ID`/`CLIENT_SECRET` của SmartTube:** Dùng chung dễ chạm rate-limit hoặc bị Google thu hồi; cần tách thành cấu hình build-time có thể override.
8. **`third_party/ejs/` không được nhúng trực tiếp:** Desktop tải runtime từ GitHub Releases (cache 7 ngày). MyTube nên **bundle sẵn bản fallback** và tự cập nhật nền khi có SHA-256 hợp lệ.
9. **Chưa hỗ trợ RTL thực sự** và **thiếu `LEANBACK_LAUNCHER`, `banner`, `KeyEvent` D-pad, `FocusRequester`, Voice Search** trên Android.
10. **Kotlin/JVM và Rust/libmpv đều KHÔNG chạy trực tiếp trên LG webOS.**

---

## 3. Quyết định kiến trúc cho **MyTube**

### 3.1 Cấu trúc Monorepo (`d:\app\MyTube`)
```text
MyTube/
├── docs/
│   ├── architecture.md          # Thiết kế chi tiết 2 nền tảng & data flow
│   ├── innertube-contract.md    # Đặc tả client profiles, fallback, AD_RENDERERS, API ngoài
│   ├── tv-design-system.md      # Token màu, typography 10-foot, spacing, motion, D-pad rules
│   └── THIRD_PARTY_NOTICES.md   # Ghi công MIT / Apache-2.0 / Unlicense / ISC
├── shared/
│   ├── i18n/                    # Bộ chuỗi song ngữ vi.json / en.json (nguồn duy nhất + script kiểm parity)
│   └── fixtures/                # JSON mẫu InnerTube / SponsorBlock / DeArrow / RYD cho test đối chứng 2 nền tảng
├── android-tv/
│   ├── core/                    # Pure JVM/Kotlin: InnerTube multi-client, EJS QuickJS solver, Services, Auth, WatchReporter, DashManifest
│   ├── core-android/            # Room DB + migrations, KeystoreSecureStore, DataStore, OkHttp (IPv4/Proxy), Backup/Import
│   └── app-tv/                  # Jetpack Compose for TV (1.1.0), Media3 (1.11.x) SurfaceView, D-pad, Voice, QR Login, LAN Cast, Updater
├── webos/
│   ├── app/                     # Web 10-foot UI (React + TypeScript + Vite + Babel legacy + Norigin Spatial Navigation + Shaka Player)
│   ├── service/                 # Node.js Luna JS Service (com.mytube.tv.service): InnerTube, EJS native V8, HTTP loopback proxy, Services
│   └── packaging/               # appinfo.json, services.json, icon/splash, scripts build .ipk
└── tasks/
    ├── plan.md                  # Tài liệu kế hoạch này
    └── todo.md                  # Danh sách task theo vertical slice & checkpoint
```

### 3.2 Chiến lược trích xuất luồng & chặn quảng cáo (Dùng chung tư duy cho cả 2 nền tảng)

**Thứ tự ưu tiên Waterfall (chuyển thể từ `src/api/streams.rs`):**
1. Nếu chưa đăng nhập & người dùng ưu tiên `AV1`: thử **`ANDROID_VR`** (`1.65.10`, client `28`, Oculus Quest 3) trước (giữ kết quả làm cache nếu không có AV1).
2. **`VISIONOS`** (`1.02`, client `101`, `RealityDevice17,1`): ưu tiên số 1 cho HLS lên tới 4K, tách audio riêng, **không cần PO token** cho HLS manifest. Kiểm tra trước playlist audio (probe) tránh 404.
3. Nếu đã đăng nhập: **`TVHTML5 v5`** (`5.20251120`, client `7`, `sts` + `Authorization: Bearer` + **`yt-dlp/ejs`** giải `n` & `signatureCipher`): xử lý video giới hạn tuổi, "confirm you're not a bot", tài khoản Premium.
4. **`IOS`** (`20.10.4`, client `5`): retry tối đa 5 lần luân phiên `IOS_VISITOR` vs rỗng để né experiment SABR-only; tốt cho video trẻ em và live HLS fallback.
5. **`ANDROID_VR`** (`1.65.10`, client `28`): adaptive formats (VP9/AV1/H.264 + Opus/AAC).
6. Nếu chưa đăng nhập: thử **`TVHTML5 v5`** (với `yt-dlp/ejs`).
7. Phương án cuối: **`ANDROID`** (`20.10.38`, client `3`, giữ muxed 360p cho video kids).
8. **Retry IPv4/IPv6 tự động:** Khi gặp `"not a bot"` hoặc `login_required`, tự đổi họ IP (nếu không bật proxy) rồi thử lại.
9. **Giải JS challenge (`yt-dlp/ejs`):**
   - **Android TV:** Dùng **`io.github.dokar3:quickjs-kt`** chạy `yt.solver.lib.min.js` + `yt.solver.core.min.js` (bundle sẵn bản fallback + tùy chọn cập nhật có kiểm SHA-256).
   - **LG webOS:** Chạy **trực tiếp trong V8 của Node.js Luna JS Service** (không tốn RAM thêm engine JS thứ hai, tốc độ giải ~0,3–1 s!).

**Ghi chú quan trọng về `NewPipeExtractor`:**
- **Mặc định khuyến nghị:** Không link `NewPipeExtractor` để giữ toàn bộ dự án theo **MIT License sạch** và tránh điểm gãy đơn lẻ.
- **Tùy chọn mở rộng:** Nếu chấp nhận **GPLv3+**, có thể gắn `NewPipeExtractor` làm plugin fallback cuối cùng riêng cho Android TV.

### 3.3 Lựa chọn kiến trúc **Android TV**
| Hạng mục | Công nghệ lựa chọn | Lý do |
| :--- | :--- | :--- |
| **Ngôn ngữ & Build** | Kotlin `2.2+`, Gradle Kotlin DSL, JDK 17/21, `compileSdk/targetSdk = 36`, `minSdk = 26` | Đồng bộ với Android hiện đại & `StreamTube-Android` |
| **UI 10-foot** | `androidx.tv:tv-material:1.1.0` + `tv-foundation:1.0.0` + Compose BOM | Đã ổn định (05/2026), thiết kế sẵn focus zoom/border cho D-pad |
| **Video Player** | `androidx.media3` **`1.11.x`** (`exoplayer`, `dash`, `hls`, `session`, `ui`, `datasource-okhttp`, `ui-compose-material3`) | Hỗ trợ tốt `FocusRequester`, audio offload mới, DASH/HLS/HDR |
| **Surface & Codec** | **`SurfaceView`** (mặc định), probe `MediaCodecList` (AV1/VP9/HEVC/H.264/HDR10/HLG/Dolby Vision), hỗ trợ **in-memory DASH MPD + HDR signaling** | Mượt 4K60, HDR chuẩn, tiết kiệm RAM/pin/GPU trên TV box yếu |
| **Local HTTP Proxy (tùy chọn)** | Mini loopback server (`127.0.0.1:0/<48-hex-secret>`) | Rewrite HLS master (1 video + 1 audio), retry HTTP 403 trong 6 s cho URL TV mới, prefetch segment đầu |
| **Lưu trữ & Bảo mật** | Room (có `Migration` + `exportSchema`), DataStore, `AndroidKeyStore` AES-256-GCM | Giữ độ an toàn và hỗ trợ nâng cấp schema bền vững |
| **Đăng nhập TV** | OAuth 2.0 TV Device Code (`youtube.com/activate` + **mã QR** ngay trên màn hình TV) | Nhập remote cực khổ → quét QR bằng điện thoại đăng nhập trong 5 giây |
| **Định dạng phân phối** | APK có chữ ký (`LEANBACK_LAUNCHER`, `banner` 320×180), **in-app updater** (SHA-256 + GitHub Releases) | Cài dễ qua Downloader / ADB / USB trên Android TV & Google TV |

### 3.4 Lựa chọn kiến trúc **LG webOS** (So sánh 2 phương án)
| Tiêu chí | **Phương án A (KHUYẾN NGHỊ):** Custom MyTube UI + Shaka Player + Node.js Luna JS Service | **Phương án B (Nhanh/Nhẹ):** Wrapper YouTube Leanback + `userScript.js` (kiểu `webosbrew/youtube-webos`) |
| :--- | :--- | :--- |
| **Giao diện MyTube đồng nhất Android TV** | **Có** (chủ đề, màu nhấn, Ambient Glow, DeArrow, Most Replayed, Stats) | **Không** (bị khóa vào UI YouTube TV gốc) |
| **Độ bền trước thay đổi của YouTube** | Cao (dùng chung waterfall InnerTube + `yt-dlp/ejs` độc lập) | Trung bình (dễ vỡ khi YouTube đổi DOM/JS Leanback) |
| **Xử lý CORS & `User-Agent`/`Origin`** | Proxy loopback `127.0.0.1:0/<secret>` trong Node.js Luna Service (miễn CORS, giả header chuẩn) | Tự nhiên trong web app gốc |
| **4K60 / HDR / Account / Comment / Cast** | 4K/VP9/AV1/H.264 tốt qua Shaka MSE; HDR/casting cần test thực tế từng đời TV | Native 100% (ổn định nhất cho HDR/casting) |
| **RAM & Giới hạn webOS** | Cần tối ưu chặt (`service` < 35 MB RAM, bundle CJS/ES2017 gọn, `ActivityManager` keep-alive) | Rất nhẹ (~1–2 MB gói `.ipk`) |
| **Thời gian phát triển** | Dài hơn (6–8 tuần) | Ngắn hơn (1–2 tuần) |

> **Khuyến nghị thực tế:** Theo yêu cầu *"làm app xem YouTube không quảng cáo giống Stream-Tube-Desktop tên là MyTube"*, kế hoạch chính đi theo **Phương án A** (dựng **MyTube** thật sự trên cả Android TV và LG webOS). Ngoài ra, **nếu TV webOS quá cũ (webOS 3–4, RAM < 1 GB)**, có thể cân nhắc bổ sung chế độ *"Companion LAN Server"* (chạy `service` Node.js trên PC/NAS/Android TV box) hoặc dùng Phương án B như dự phòng.

**Chi tiết kỹ thuật bắt buộc cho webOS (Phương án A):**
- **Target trình duyệt:** Compile qua **Vite + Babel/core-js** xuống mức an toàn **Chromium 68+** (webOS 5.x–26), kiểm tra runtime `MediaCapabilities` để chọn AV1/VP9/H.264 phù hợp từng đời TV; ưu tiên **AAC** thay vì Opus trên webOS đời cũ nếu MSE Opus không ổn định.
- **Trình phát:** **Shaka Player** (vì **webOS không có native DASH parser** — tài liệu LG yêu cầu JS engine qua MSE!). Tùy chỉnh `bufferingGoal: 20–30s`, `rebufferingGoal: 2s`, `abr.defaultBandwidthEstimate` hợp lý để không tràn RAM TV.
- **Luna JS Service (`com.mytube.tv.service`):**
  - Dùng `com.palm.activitymanager` với `subscribe: true, start: true` để giữ HTTP loopback proxy không bị kill sau 5 giây idle (`idleTimeout`).
  - HTTP server bind `127.0.0.1:0` + secret path 48 ký tự hex (`Cache-Control: no-store`), `keepAliveTimeout = 60000`, `headersTimeout = 65000`.
  - Đóng gói bằng `esbuild` không kèm `node_modules` thừa → tổng `.ipk` giữ gọn **< 15–20 MB** (dưới trần an toàn ~64 MB của webOS).
  - Xác thực **tương thích Node.js** trên TV mục tiêu trước khi dùng cú pháp ES mới (compile về CJS/ES2017 an toàn).
- **Quản lý cài đặt trên LG TV:**
  - **Developer Mode (không root):** Phiên hết hạn sau **1.000 giờ (~41 ngày)** → sẽ tự xóa app nếu không gia hạn. Khuyên người dùng dùng **webOS Dev Manager** (có công cụ gia hạn tự động) hoặc **Homebrew Channel**.
  - Lưu ý webOS 26: Không ghi thủ công vào `/tmp` (chỉ đọc/execute-only), luôn cài bằng `@webos-tools/cli` (`ares-package`, `ares-install`, `ares-launch`).

### 3.5 Hệ thống thiết kế 10-foot & Bản đồ phím Remote dùng chung
- **Bảng màu (`tv-design-system.md`, lấy từ `src/ui/mod.rs`):**
  - Nền `#0F0F0F` (có tùy chọn **OLED Black `#000000`** cho LG OLED & TV MiniLED!), surface `#212121`, surface2 `#282828`, text `#F1F1F1`, text2 `#AAAAAA`, text3 `#717171`, 7 màu nhấn (`#FF0033`, `#F0307E`, `#AB47BC`, `#3EA6FF`, `#00BFA5`, `#2BA640`, `#FFA000`).
- **Safe-zone Overscan:** Padding tối thiểu **48px ngang / 27px dọc** (5% trên khung 1080p chuẩn); scale tỷ lệ theo 4K.
- **Bố cục điều hướng:** **Left Navigation Rail** thu gọn (mở rộng khi focus): `Trang chủ`, `Tìm kiếm`, `Kênh đăng ký`, `Shorts`, `Thư viện`, `Âm nhạc`, `Tài khoản`, `Cài đặt` + badge `Ẩn danh` nếu bật.
- **Bản đồ phím Remote thống nhất:**
  - `OK/Enter` (bấm ngắn): Phát/Tạm dừng (hoặc chọn item khi đang duyệt).
  - `OK/Enter` (giữ lâu khi xem): **Tua nhanh 2×** (giống Stream Tube!).
  - `Trái / Phải` (khi xem): Tua `-10s / +10s` (có preview thumbnail từ storyboard & mốc SponsorBlock), giữ để tua tăng tốc; `Ctrl/Ch+ / Ch-` (hoặc nút chuyên dụng): nhảy chương trước/sau.
  - `Lên / Xuống` (khi xem): Hiện thanh điều khiển / chuyển focus xuống nút Like, Dislike, Subscribe, Phụ đề, Chất lượng, Chương, Up Next, Stats for Nerds.
  - `Lên / Xuống` (ở Shorts): Chuyển Short trước/sau.
  - `Back / Return`: Theo stack chuẩn — ẩn overlay/menu → thoát player/dialog → về đầu trang/rail → hỏi xác nhận trước khi thoát app.
  - `Media Play/Pause/FF/RW` (Android TV + LG Magic Remote) và **nút màu Đỏ/Xanh lá/Vàng/Xanh dương** trên LG Remote: Đỏ (Chặn/Bỏ qua sponsor thủ công), Xanh lá (Mở menu cài đặt nhanh), Vàng (Bật/tắt phụ đề), Xanh dương (Stats for Nerds).
- **Tính năng nên ĐƯA lên TV:** Ambient Glow (tùy chọn, tắt mặc định trên TV yếu), SponsorBlock 11 danh mục + Unskip + Vote, DeArrow, RYD, Most Replayed heatmap + Jump Ahead, Chapters drawer + thumbnail, Storyboard scrub (giới hạn LRU RAM!), Phụ đề tùy biến + SmartTube dedup, Chế độ Chỉ âm thanh / Music mode (kèm screensaver tránh burn-in OLED!), End Screen & Autoplay countdown, LAN Cast (gửi link từ điện thoại quét QR cùng Wi-Fi!), Incognito mode, Lọc kênh/từ khóa, Import/Export (Takeout/NewPipe/OPML/Backup).
- **Tính năng desktop-only KHÔNG làm (hoặc hoãn):** Multi-tab bar & 3 tab phát song song, system tray, taskbar progress, PiP cửa sổ rời, hover video preview bằng mpv thứ 2, tải video offline dung lượng lớn trên TV bộ nhớ hẹp, `yt-dlp`/FFmpeg CLI nhúng.

---

## 4. Đồ thị phụ thuộc & Lộ trình triển khai

```mermaid
flowchart TD
    P0["Phase 0: Môi trường, Thiết kế & Hợp đồng dùng chung"] --> P1["Phase 1: Android TV Foundation (Core InnerTube + EJS + Proxy)"]
    P0 --> W1["Phase 1W: webOS Foundation (Luna Service + HTTP Proxy + EJS)"]
    P1 --> P2["Phase 2: Android TV 10-foot UI & Media3 SurfaceView MVP"]
    P2 --> P3["Phase 3: Android TV Tài khoản QR, Sync, Dịch vụ cộng đồng & LAN Cast"]
    W1 --> W2["Phase 2W: webOS 10-foot UI & Shaka Player MVP"]
    W2 --> W3["Phase 3W: webOS Tài khoản QR, Dịch vụ cộng đồng & Tối ưu RAM/OLED"]
    P3 --> P4["Phase 4: Kiểm thử TV thật, Việt hóa 100%, CI/CD & Đóng gói phát hành"]
    W3 --> P4
```

### Dự toán tiến độ theo giai đoạn (Vertical Slices)
| Giai đoạn | Mục tiêu bàn giao (chạy được đầu-cuối) | Ước tính |
| :--- | :--- | :--- |
| **Phase 0: Khởi tạo & Đặc tả** | Cài đặt toolchain (JDK 17/21, Android SDK 36, `@webos-tools/cli`), tạo repo structure, `innertube-contract.md`, `tv-design-system.md`, `shared/i18n/{vi,en}.json`, fixtures test. | 2–3 ngày |
| **Phase 1: Android TV Core** | Module `:core` (InnerTube multi-client waterfall, `quickjs-kt` + `yt-dlp/ejs`, ad-filter 20 renderers, local HTTP proxy/HLS rewrite, SponsorBlock/DeArrow/RYD) + `:core-android` (Room v1 + migration harness, Keystore, OkHttp IPv4/Proxy) chạy qua unit + live test. | 1–1,5 tuần |
| **Phase 2: Android TV MVP** | App `:app-tv` chạy trên Android TV Emulator/Box thật: Leanback launcher + banner, Home/Search/Channel/Playlist, Media3 `SurfaceView` phát 4K/VP9/AV1/HDR mượt, D-pad & Media keys, phụ đề VTT/dedup, Storyboard LRU. | 1,5–2 tuần |
| **Phase 3: Android TV Full Features** | QR TV OAuth Device Code + WatchReporter + AccountSync, PersonalFeed + Subscription RSS, SponsorBlock skip/toast/vote, DeArrow, RYD, Most Replayed, Chapters, Ambient Glow, Shorts (1 player duy nhất!), Live + Chat (chỉ đọc mặc định), Music/Audio-only + chống burn-in OLED, LAN Cast, Import/Export, Incognito, Voice Search, In-app Updater (SHA-256). | 2 tuần |
| **Phase 1W: webOS Service Core** | `webos/service` (Node.js Luna service): ActivityManager keep-alive, InnerTube waterfall + `yt-dlp/ejs` V8, loopback HTTP proxy (`127.0.0.1:0/<secret>`, HLS rewrite, CORS bypass, 403 retry), SponsorBlock/DeArrow/RYD, đóng gói `esbuild` gọn nhẹ. | 1–1,5 tuần |
| **Phase 2W: webOS MVP** | `webos/app` (React + TS + Vite/Babel Chromium 68+ + Norigin Spatial Navigation + Shaka Player MSE), đóng gói `.ipk` bằng `ares-package`, chạy được Home → Search → Watch không quảng cáo bằng Magic Remote & D-pad trên TV Simulator / TV thật. | 1,5–2 tuần |
| **Phase 3W: webOS Full Features** | QR TV OAuth + WatchReporter, Local Library (IndexedDB/service JSON) + Import/Export, SponsorBlock/DeArrow/RYD/Chapters/Storyboard (LRU)/Captions, Ambient Glow (CSS/canvas nhẹ cho TV yếu), OLED Black + screensaver, nút màu remote, LAN Cast, tối ưu RAM (<35 MB service, heap app ổn định). | 1,5–2 tuần |
| **Phase 4: QA, i18n, CI/CD & Release** | Đối chứng chất lượng 4K60/HDR/seek/memory leak trên thiết bị thật, hoàn thiện kiểm parity `vi.json`/`en.json` 100%, GitHub Actions build ký APK + build `.ipk` + `SHA256SUMS.txt` + attestation + hướng dẫn cài đặt (Android TV & webOS Dev Mode / Homebrew Channel). | 1 tuần |

---

## 5. Rủi ro & Biện pháp giảm thiểu

| Rủi ro | Mức độ | Biện pháp giảm thiểu |
| :--- | :---: | :--- |
| **YouTube siết PO Token / SABR làm lỗi 403** | **Cao** | Waterfall đa client (`VISIONOS` HLS → `TVHTML5 v5 + EJS` → `IOS` xoay visitor → `ANDROID_VR` → `ANDROID`), `proxy` retry 403 6 s, tự đổi IPv4/IPv6, hỗ trợ cập nhật `yt-dlp/ejs` động có SHA-256, gắn feature-flag dễ đổi version client qua config. |
| **Public OAuth `CLIENT_ID` (SmartTube) bị rate-limit / thu hồi** | **Trung bình** | Tách OAuth credentials khỏi code (build config / settings override cho người dùng tự điền client riêng nếu muốn); app vẫn hoạt động đầy đủ chế độ không đăng nhập (Local Subscriptions + PersonalFeed). |
| **Tràn RAM / Crash trên TV Box & webOS cũ** | **Cao** | Giới hạn nghiêm ngặt LRU cache thumbnail/storyboard (`16–32 MB`), 1 instance player duy nhất, Shaka `bufferingGoal` 20–30 s, tắt Ambient Glow mặc định trên TV RAM thấp, đóng gói `webos/service` không `node_modules` thừa (<35 MB RAM). |
| **webOS không có native DASH & lệch Chromium/Node.js** | **Cao** | Bắt buộc dùng Shaka Player (MSE); compile Vite + Babel xuống ES2017/Chromium 68+; kiểm tra runtime `MediaCapabilities` trước khi chọn AV1/VP9/Opus; verify phiên bản Node.js trên TV mục tiêu trước khi release. |
| **webOS Developer Mode hết hạn 1.000 giờ tự xóa app** | **Trung bình** | Ghi rõ hướng dẫn cài qua **webOS Dev Manager** (bật auto-renew) hoặc **Homebrew Channel**, hỗ trợ export/backup cài đặt & danh sách đăng ký để khôi phục nhanh. |
| **Xung đột bản quyền GPLv3 vs MIT** | **Trung bình** | Không link `NewPipeExtractor` (GPLv3+) hay bundle `libmpv`/`FFmpeg GPL`; tự chuyển thể lõi MIT của `Stream-Tube-Desktop` + `yt-dlp/ejs` (Unlicense) + ghi nhận notice đầy đủ trong `THIRD_PARTY_NOTICES.md`. |
| **Hiện tượng burn-in trên LG OLED khi nghe nhạc/pause** | **Trung bình** | Chế độ **OLED Black**, tự ẩn overlay sau 4–5 giây, trình bảo vệ màn hình dịch chuyển pixel nhẹ khi phát nhạc (Audio-only/Music mode) hoặc pause quá 2 phút. |
| **Môi trường dev Windows hiện chưa có JDK/SDK/Ares** | **Thấp** | Đã kiểm tra: máy có `git`, `node`, `npm`, `pnpm`, `python`; chưa có `java`, `adb`, `gradle`, `ares-package`. Đặt thành Task 1 của Phase 0 trước khi bắt đầu code. |

---

## 6. Quyết định đã chốt (Cập nhật triển khai)

1. **Chiến lược LG webOS:** **Phương án A** — giao diện **MyTube** riêng đồng bộ 100% với Android TV (**YouTube on TV Cobalt 2025/2026**), **React 18 + Vite (`chrome87`) + Shaka Player + Node.js Luna JS Service** (mục tiêu webOS 22–26 / Chromium 87–132).
2. **Giấy phép dự án:** **GPLv3+** (đầy đủ `LICENSE` + `docs/THIRD_PARTY_NOTICES.md`), cho phép gắn **`NewPipeExtractor v0.27.1`** làm fallback cuối cùng tùy chọn trên Android TV.
3. **Phạm vi tính năng:** **Full scope** ngay từ đầu (Home, Search + Voice trên Android TV, Channel, Playlist, Subscriptions, Library/History, 4K ad-free player, SponsorBlock 11 danh mục, DeArrow, RYD, SmartTube captions dedup, Storyboard LRU, Most Replayed heatmap, Ambient Glow nhẹ, Shorts 1 player, Live + Chat chỉ đọc, Music/OLED screensaver, QR TV Device Code, LAN Cast, Incognito, Import/Export, Tiếng Việt + Tiếng Anh 100%).
4. **Đăng nhập Google:** **OAuth 2.0 TV Device Code + mã QR** (`youtube.com/activate?user_code=...`), có tùy chọn ghi đè `CLIENT_ID`/`CLIENT_SECRET` tùy chỉnh.
5. **Môi trường build Windows:** Đã sẵn sàng OpenJDK 21 (`ms-21.0.13.1`), Android SDK 36 (`build-tools;36.0.0`, `adb`), Node.js `v24.18.0`, và `@webos-tools/cli` `3.2.6`.
