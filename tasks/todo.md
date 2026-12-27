# Danh sách công việc chi tiết — **MyTube** (Android TV & LG webOS)

> Liên kết kế hoạch tổng thể: [plan.md](file:///d:/app/MyTube/tasks/plan.md)
> Quy ước kích thước: **XS** (1 file), **S** (1–2 files), **M** (3–5 files), **L** (tách nhỏ nếu >5 files).

---

## Phase 0: Môi trường, Cấu trúc Monorepo & Đặc tả dùng chung

- [x] **Task 0.1: Thiết lập môi trường build Android TV & webOS** (`S`)
  - **Mô tả:** Cài đặt và xác minh Temurin JDK 17/21, Android SDK 36 + Build-Tools + `adb` (Android Studio hoặc commandlinetools), và `@webos-tools/cli` (`ares-package`, `ares-setup-device`, `ares-install`, `ares-launch`).
  - **Tiêu chí nghiệm thu:**
    - `java -version` trả về JDK 17 hoặc 21; `adb version` và `ares-package --version` chạy exit code 0.
    - Biến môi trường `ANDROID_HOME` và `JAVA_HOME` được cấu hình đúng.
  - **Kiểm chứng:** `java -version; adb version; ares-package --version; node -v; npm -v`
  - **Phụ thuộc:** Không.
  - **Files:** Cấu hình môi trường hệ thống + `docs/dev-setup.md`.

- [x] **Task 0.2: Khởi tạo Git, cấu trúc Monorepo & Notice bản quyền** (`S`)
  - **Mô tả:** Tạo skeleton thư mục `docs/`, `shared/`, `android-tv/`, `webos/`, `.gitignore`, `LICENSE` (MIT hoặc GPLv3+ sau khi chốt), và `docs/THIRD_PARTY_NOTICES.md` ghi công `Stream-Tube-Desktop` (MIT), `SmartTube` captions dedup (MIT), `ExoPlayer` WebVTT (Apache-2.0), `yt-dlp/ejs` (Unlicense).
  - **Tiêu chí nghiệm thu:**
    - `git status` sạch với initial commit đúng chuẩn Conventional Commits tiếng Việt có dấu.
    - `THIRD_PARTY_NOTICES.md` liệt kê đầy đủ license của các nguồn tham khảo.
  - **Kiểm chứng:** `git log -1; Test-Path docs/THIRD_PARTY_NOTICES.md`
  - **Phụ thuộc:** Task 0.1.
  - **Files:** `.gitignore`, `LICENSE`, `docs/THIRD_PARTY_NOTICES.md`, `README.md`.

- [x] **Task 0.3: Viết đặc tả InnerTube, Design Tokens & Bộ từ điển `vi`/`en`** (`M`)
  - **Mô tả:** Chuẩn hóa `docs/innertube-contract.md` (client profiles `WEB`, `VISIONOS`, `IOS`, `ANDROID_VR`, `ANDROID`, `TVHTML5 v5/v7`, thứ tự fallback, 20 `AD_RENDERERS`, endpoint SponsorBlock/DeArrow/RYD/RSS), `docs/tv-design-system.md` (bảng màu Dark/OLED, 7 accent, overscan 48×27px, remote key map), và tạo `shared/i18n/en.json` + `shared/i18n/vi.json` kế thừa các key chuẩn từ Stream-Tube (dịch bổ sung ~75 key tiếng Việt còn thiếu).
  - **Tiêu chí nghiệm thu:**
    - Script kiểm parity báo 0 key thiếu, 0 chuỗi rỗng, khớp placeholder `{0}`, `{1}` giữa `en.json` và `vi.json`.
    - `shared/fixtures/` có tối thiểu 4 file JSON mẫu (home, search, player response, SponsorBlock).
  - **Kiểm chứng:** `node shared/i18n/check-parity.mjs`
  - **Phụ thuộc:** Task 0.2.
  - **Files:** `docs/innertube-contract.md`, `docs/tv-design-system.md`, `shared/i18n/en.json`, `shared/i18n/vi.json`, `shared/i18n/check-parity.mjs`.

### Checkpoint 0: Sẵn sàng thi công
- [x] Đủ toolchain JDK, Android SDK 36, `adb`, `@webos-tools/cli`, Node.js.
- [x] Đã chốt 5 câu hỏi mở trong `plan.md` (GPLv3+, Phương án A webOS, Full Scope, YouTube on TV 2025/2026, QR TV Device Code).
- [x] `check-parity.mjs` pass 100% (1.260 key, 0 warning).

---

## Phase 1: Android TV Core (`android-tv/core` & `core-android`)

- [ ] **Task 1.1: Khởi tạo Gradle multi-module Android TV (`:core`, `:core-android`, `:app-tv`)** (`M`)
  - **Mô tả:** Thiết lập `settings.gradle.kts`, `gradle/libs.versions.toml` (Kotlin 2.2+, Compose BOM mới nhất, `androidx.tv:tv-material:1.1.0`, `androidx.tv:tv-foundation:1.0.0`, `media3 1.11.x`, Room, DataStore, OkHttp, `kotlinx-serialization`, `quickjs-kt`). Cấu hình build variant & override OAuth credentials qua `local.properties` / CI secrets.
  - **Tiêu chí nghiệm thu:**
    - `./gradlew :core:test :core-android:testDebugUnitTest :app-tv:compileDebugKotlin` thành công không lỗi.
    - `:core` không phụ thuộc `android.*` (pure JVM).
  - **Kiểm chứng:** `./gradlew projects :core:test`
  - **Phụ thuộc:** Checkpoint 0.
  - **Files:** `android-tv/settings.gradle.kts`, `android-tv/gradle/libs.versions.toml`, `*/build.gradle.kts`.

- [ ] **Task 1.2: Tầng mạng OkHttp (IPv4/Proxy) & InnerTube Browse/Search/Ad-Filter** (`M`)
  - **Mô tả:** Chuyển thể `Http.kt` (`SettingsDns` IPv4-only, `SettingsProxySelector` HTTP/SOCKS5) và `InnerTube.kt` + `Json.kt` (lọc 20 `AD_RENDERERS` và `AD_MARKERS`, parser số/thời gian đa ngôn ngữ gồm Tiếng Việt) sang `:core` (dùng `java.util.Base64`).
  - **Tiêu chí nghiệm thu:**
    - Unit test xác nhận lọc bỏ 100% ad renderer/marker từ fixture JSON.
    - Test parser đọc đúng chuỗi `"1,2 Tr lượt xem"`, `"3 ngày trước"`, `"1:05:12"`.
  - **Kiểm chứng:** `./gradlew :core:test --tests "*AdFilter*" --tests "*LocaleParse*"`
  - **Phụ thuộc:** Task 1.1.
  - **Files:** `core/src/main/kotlin/.../net/Http.kt`, `.../innertube/InnerTube.kt`, `.../innertube/JsonParser.kt`, `.../innertube/AdFilter.kt`.

- [ ] **Task 1.3: Trình giải JS `yt-dlp/ejs` bằng `quickjs-kt`** (`M`)
  - **Mô tả:** Tích hợp `io.github.dokar3:quickjs-kt` chạy `yt.solver.lib.min.js` + `yt.solver.core.min.js` (bundle bản fallback trong resources + bộ tải cập nhật có kiểm SHA-256). Lấy & cache `player_id` + `sts` từ `iframe_api` / `tv-player-ias.js`, giải `n`-param và `signatureCipher`.
  - **Tiêu chí nghiệm thu:**
    - Giải thành công test vector `n` & `sig` trong QuickJS với timeout an toàn và cache theo `(playerId, isSig, challenge)`.
    - Không crash nếu không có mạng khi cập nhật script (fallback bản bundle).
  - **Kiểm chứng:** `./gradlew :core:test --tests "*EjsSolver*"`
  - **Phụ thuộc:** Task 1.1, Task 1.2.
  - **Files:** `core/src/main/kotlin/.../player/EjsSolver.kt`, `core/src/main/resources/ejs/*.min.js`.

- [ ] **Task 1.4: Multi-client Stream Extractor Waterfall** (`M`)
  - **Mô tả:** Port `src/api/streams.rs` sang Kotlin: `VISIONOS` (HLS 4K), `TVHTML5 v5` (auth + `sts` + `EjsSolver`), `IOS` (xoay vòng `IOS_VISITOR` né SABR-only), `ANDROID_VR` (AV1/VP9 adaptive), `ANDROID` (360p fallback kids). Hỗ trợ probe audio HLS, cache 4 giờ (khử trùng request đang bay), tự đổi IPv4/IPv6 khi gặp bot-check.
  - **Tiêu chí nghiệm thu:**
    - Unit test kiểm tra đúng thứ tự fallback theo từng mode (`auto`, `tv`, `visionos`, `android_vr`) và nhánh HDR/SDR/AV1.
    - Opt-in live test phát hiện được luồng playable cho video thường, live stream và video kids.
  - **Kiểm chứng:** `./gradlew :core:test --tests "*StreamResolver*"`
  - **Phụ thuộc:** Task 1.2, Task 1.3.
  - **Files:** `core/src/main/kotlin/.../innertube/StreamResolver.kt`, `.../innertube/ClientProfiles.kt`.

- [ ] **Task 1.5: Local Loopback Proxy (HLS rewrite, 403 retry) & `DashManifest` (có HDR)** (`M`)
  - **Mô tả:** Dựng HTTP proxy cục bộ (`127.0.0.1:0/<48-hex-secret>`) viết lại HLS master (chọn 1 video + 1 audio), prefetch đoạn đầu, retry 403 trong 6 giây cho URL TV mới. Nâng cấp `DashManifest.kt` bổ sung tín hiệu `PQ`/`HLG`/`BT.2020`, `Role`, và sửa bug `distinctBy { it.label }` của audio tracks.
  - **Tiêu chí nghiệm thu:**
    - Request sai secret trả 403; HLS master 20+ variant được rút gọn đúng 1 video + 1 audio.
    - MPD sinh ra chứa đầy đủ metadata màu HDR khi stream có `colorInfo` HDR.
  - **Kiểm chứng:** `./gradlew :core:test --tests "*LocalProxy*" --tests "*DashManifest*"`
  - **Phụ thuộc:** Task 1.4.
  - **Files:** `core/src/main/kotlin/.../proxy/LocalStreamProxy.kt`, `.../player/DashManifest.kt`.

- [ ] **Task 1.6: Dịch vụ SponsorBlock, DeArrow, RYD, RSS & Lưu trữ `:core-android`** (`M`)
  - **Mô tả:** Port `Services.kt` (hash prefix SHA-256 cho SponsorBlock/DeArrow, RYD, Channel RSS) + chuyển thể `Database.kt` (Room v1 kèm khung migration), `KeystoreSecureStore` (AES-256-GCM), `SettingsRepository` (DataStore), và `Backup.kt` (Takeout/NewPipe/OPML/FreeTube/FullBackup).
  - **Tiêu chí nghiệm thu:**
    - DAO test pass (history, subscriptions, playlists, blocked channels, feed cache).
    - Round-trip export → import `FullBackup` không mất dữ liệu.
  - **Kiểm chứng:** `./gradlew :core:test --tests "*Services*" :core-android:testDebugUnitTest`
  - **Phụ thuộc:** Task 1.1, Task 1.2.
  - **Files:** `core/.../services/Services.kt`, `core-android/.../db/AppDatabase.kt`, `.../account/KeystoreSecureStore.kt`, `.../backup/Backup.kt`.

### Checkpoint 1: Lõi Android TV hoàn chỉnh
- [ ] Toàn bộ test `:core` và `:core-android` pass.
- [ ] Resolve & rewrite stream video thật thành công bằng waterfall không cần `NewPipeExtractor`.

---

## Phase 2: Android TV 10-foot UI & Media3 `SurfaceView` MVP

- [ ] **Task 2.1: Manifest Leanback, Banner, Theme 10-foot & Navigation Rail** (`M`)
  - **Mô tả:** Cấu hình `LEANBACK_LAUNCHER`, `leanback required="false"`, `touchscreen required="false"`, banner 320×180, `usesCleartextTraffic="false"`, `networkSecurityConfig`. Dựng `MyTubeTheme` (Dark/OLED Black + 7 accent), `NavigationDrawer`/Rail bên trái, overscan 48×27px, focus zoom/border rõ ràng, tích hợp chuỗi `vi`/`en`.
  - **Tiêu chí nghiệm thu:**
    - App xuất hiện trên màn hình chính Android TV Launcher (Leanback).
    - Di chuyển 4 hướng D-pad qua toàn bộ mục Rail và nhớ đúng vị trí focus.
  - **Kiểm chứng:** `./gradlew :app-tv:assembleDebug` + kiểm tra trên Android TV Emulator/Box.
  - **Phụ thuộc:** Checkpoint 1.
  - **Files:** `app-tv/src/main/AndroidManifest.xml`, `.../ui/theme/Theme.kt`, `.../ui/TvShell.kt`.

- [ ] **Task 2.2: Các màn hình duyệt nội dung (Trang chủ, Tìm kiếm + Voice, Kênh, Playlist)** (`M`)
  - **Mô tả:** Dựng Home (chips + lưới thẻ 16:9 thích ứng + Shorts shelf), Search (bàn phím TV + gợi ý + Voice `RecognizerIntent` + filter), Channel (tabs + sort), Playlist. Cache Home và ảnh Coil giới hạn RAM cho TV 1–2 GB.
  - **Tiêu chí nghiệm thu:**
    - Cuộn vô hạn mượt, ảnh sắc nét, không kẹt focus ở mép lưới.
    - Nhấn nút micro/tìm bằng giọng nói trả về kết quả đúng (trên TV có Voice service).
  - **Kiểm chứng:** Test thủ công với D-pad trên Emulator API 34/36 TV.
  - **Phụ thuộc:** Task 2.1.
  - **Files:** `app-tv/.../ui/screens/HomeScreen.kt`, `SearchScreen.kt`, `ChannelScreen.kt`, `PlaylistScreen.kt`.

- [ ] **Task 2.3: Trình phát Media3 `1.11.x` (`SurfaceView`) & Điều khiển Remote đầy đủ** (`M`)
  - **Mô tả:** Khởi tạo **1 `ExoPlayer` duy nhất** gắn `SurfaceView` (hỗ trợ probe hardware codec `MediaCodecList` cho AV1/VP9/HEVC/HDR10/HLG), kết nối `LocalStreamProxy`/`DashManifest`, `MediaSessionService` xử lý phím Media remote & `FLAG_KEEP_SCREEN_ON`. Thiết kế overlay điều khiển D-pad (OK play/pause, giữ OK 2×, Left/Right ±10s, Back stack chuẩn, menu chất lượng/tốc độ/audio/phụ đề).
  - **Tiêu chí nghiệm thu:**
    - Phát mượt 1080p60/4K60 không quảng cáo, chuyển chất lượng & tốc độ không sập app.
    - Không bị kẹt focus hoặc thoát nhầm app khi bấm `Back` trong lúc mở overlay.
  - **Kiểm chứng:** Build + kiểm tra Stats for Nerds trên TV Emulator/Box (`droppedFrames`, `hwdec`).
  - **Phụ thuộc:** Task 2.1, Task 1.5.
  - **Files:** `app-tv/.../player/TvPlayerManager.kt`, `.../player/PlaybackService.kt`, `.../ui/screens/WatchScreen.kt`.

- [ ] **Task 2.4: Phụ đề tùy biến (SmartTube dedup) & Storyboard Seekbar (LRU RAM)** (`S`)
  - **Mô tả:** Port bộ chuẩn hóa WebVTT + loại lặp dòng tự động (`captions.rs` MIT/Apache-2.0), cho phép chỉnh cỡ/màu/nền phụ đề. Dựng `TvSeekbar` hiển thị preview thumbnail từ Storyboard với **`LruCache` giới hạn 16 MB** (khắc phục lỗi OOM của `StreamTube-Android`).
  - **Tiêu chí nghiệm thu:**
    - Phụ đề tự động không bị lặp dòng liên tục.
    - Tua video liên tục trong 5 phút bộ nhớ ảnh storyboard không vượt trần LRU.
  - **Kiểm chứng:** Unit test `CaptionNormalizerTest` + Android Studio Profiler kiểm RAM.
  - **Phụ thuộc:** Task 2.3.
  - **Files:** `app-tv/.../player/CaptionNormalizer.kt`, `.../ui/components/TvSeekbar.kt`.

### Checkpoint 2: Android TV MVP hoạt động đầu-cuối
- [ ] Duyệt Home → Search → Watch 4K không quảng cáo bằng D-pad 100%, không cần chuột/touch.
- [ ] RAM ổn định, chuyển video/seek/back mượt.

---

## Phase 3: Android TV Tính năng nâng cao

- [ ] **Task 3.1: Đăng nhập Google TV Device Code kèm mã QR, `AccountSync` & `WatchReporter`** (`M`)
  - **Mô tả:** Màn hình tài khoản sinh mã kích hoạt + **mã QR** (`youtube.com/activate?user_code=...`), auto-poll refresh token lưu trong `KeystoreSecureStore`. Port `AccountSync` (đăng ký, lịch sử xem, lịch sử tìm kiếm) và `WatchReporter` (báo vị trí xem 10/20/30s/40s/pause/final).
  - **Tiêu chí nghiệm thu:**
    - Quét QR trên điện thoại đăng nhập xong TV tự chuyển trạng thái và tải Home cá nhân.
    - Tắt/mở lại giữ phiên đăng nhập; xem dở đồng bộ về YouTube History (bị tắt khi bật Incognito).
  - **Kiểm chứng:** Test thủ công + `WatchReporterTest` / `AccountSyncTest`.
  - **Phụ thuộc:** Checkpoint 2.
  - **Files:** `core/.../account/*`, `app-tv/.../ui/screens/AccountScreen.kt`.

- [ ] **Task 3.2: SponsorBlock, DeArrow, Return YouTube Dislike, Chapters & Most Replayed** (`M`)
  - **Mô tả:** Vẽ vạch màu 11 danh mục SponsorBlock + biểu đồ heatmap Most Replayed + phân đoạn Chapters trên `TvSeekbar`. Tự skip/ask/mute kèm toast `Unskip` (bấm OK/Back) và vote. Bật/tắt DeArrow tiêu đề/thumbnail và hiển thị dislike từ RYD.
  - **Tiêu chí nghiệm thu:**
    - Video có segment sponsor tự bỏ qua đúng mốc và bấm Unskip quay lại ngay.
    - Heatmap, Chapters drawer (có thumbnail), và dislike count hiển thị chính xác.
  - **Kiểm chứng:** Unit test + test thực tế trên 3 video có SponsorBlock/DeArrow.
  - **Phụ thuộc:** Task 2.4.
  - **Files:** `app-tv/.../ui/components/SponsorBlockOverlay.kt`, `ChaptersDrawer.kt`, `UpNextOverlay.kt`.

- [ ] **Task 3.3: Ambient Glow, Stats for Nerds, Shorts (1 player), Live Chat & Music Mode** (`M`)
  - **Mô tả:** Tích hợp Ambient Glow (tắt mặc định trên TV RAM thấp), bảng Stats for Nerds (bấm menu/nút info), Shorts dùng chung 1 `ExoPlayer` (Lên/Xuống đổi bài, tự chuyển), Live stream + Live Chat chỉ đọc cạnh player, Music Mode / Audio-only có screensaver chống burn-in OLED.
  - **Tiêu chí nghiệm thu:**
    - Chuyển giữa video thường và Shorts không rò rỉ `ExoPlayer` thứ hai.
    - Screensaver/dimming kích hoạt sau thời gian chờ ở Music Mode.
  - **Kiểm chứng:** Test chuyển đổi Watch ↔ Shorts ↔ Music ↔ Live liên tục.
  - **Phụ thuộc:** Task 3.2.
  - **Files:** `app-tv/.../ui/screens/ShortsScreen.kt`, `MusicScreen.kt`, `.../ui/components/LiveChatPanel.kt`, `StatsOverlay.kt`.

- [ ] **Task 3.4: PersonalFeed, LAN Cast, Incognito, Import/Export, Cài đặt & Self-Updater** (`M`)
  - **Mô tả:** Port `PersonalFeed` (cho người dùng không đăng nhập) + RSS feed kênh + lọc từ khóa/kênh. Dựng `LanCastServer` (`http://<ip>:<port>/<secret>` kèm QR để bắn link YouTube từ điện thoại lên TV), chế độ Incognito, Import/Export (Takeout/NewPipe/OPML/Backup), màn Cài đặt (có tìm kiếm), và `AppUpdater` kiểm SHA-256 GitHub Releases.
  - **Tiêu chí nghiệm thu:**
    - Quét QR LAN Cast từ điện thoại gửi URL `youtu.be/...` mở đúng video trên TV.
    - Incognito không ghi lịch sử/token; `AppUpdater` từ chối APK sai SHA-256.
  - **Kiểm chứng:** `AppUpdaterTest`, `LanCastTest`, `PersonalFeedTest`.
  - **Phụ thuộc:** Task 3.1.
  - **Files:** `core/.../feed/*`, `app-tv/.../lan/LanCastServer.kt`, `.../ui/screens/SettingsScreen.kt`, `.../update/AppUpdater.kt`.

### Checkpoint 3: Android TV hoàn chỉnh tính năng
- [ ] Pass toàn bộ unit test Android TV + chạy ổn định trên thiết bị TV thật >= 2 giờ không crash/OOM.

---

## Phase 1W: LG webOS Foundation (`webos/service` — Node.js Luna Service)

- [ ] **Task 1W.1: Khởi tạo project webOS (`appinfo.json`, `services.json`, `esbuild`)** (`S`)
  - **Mô tả:** Tạo skeleton `webos/app/` và `webos/service/` (`com.mytube.tv` & `com.mytube.tv.service`), cấu hình `esbuild` bundle CJS/ES2017 không kéo `node_modules` thừa. Kiểm tra phiên bản Node.js thực tế trên TV/Simulator mục tiêu.
  - **Tiêu chí nghiệm thu:**
    - `ares-package` đóng gói ra file `.ipk` thành công (< 5 MB cho khung rỗng).
    - Cài và gọi ping Luna method `luna://com.mytube.tv.service/ping` thành công.
  - **Kiểm chứng:** `npm run build:service && ares-package webos/dist/app webos/dist/service`
  - **Phụ thuộc:** Checkpoint 0.
  - **Files:** `webos/packaging/appinfo.json`, `webos/service/services.json`, `webos/service/package.json`, `webos/service/src/index.ts`.

- [ ] **Task 1W.2: `ActivityManager` Keep-Alive & Local HTTP Loopback Proxy** (`M`)
  - **Mô tả:** Đăng ký `com.palm.activitymanager` (`subscribe: true, start: true`) giữ service sống khi đang phát video; mở HTTP server `127.0.0.1:0/<48-hex-secret>` với `keepAliveTimeout = 60000`, `Cache-Control: no-store`, bypass CORS (`Access-Control-Allow-Origin`), giả `User-Agent`/`Origin`, rewrite HLS master (1 video + 1 audio), chunked range & retry HTTP 403 trong 6 giây.
  - **Tiêu chí nghiệm thu:**
    - Service không tự tắt sau 60 giây idle khi còn phiên phát active.
    - Request sai secret trả 403; proxy truyền stream có Header tùy chỉnh chuẩn xác.
  - **Kiểm chứng:** Node unit/integration test gọi proxy cục bộ bằng `curl`/Node `http`.
  - **Phụ thuộc:** Task 1W.1.
  - **Files:** `webos/service/src/proxy.ts`, `webos/service/src/keepAlive.ts`.

- [ ] **Task 1W.3: InnerTube Multi-client Waterfall, `yt-dlp/ejs` V8 & Dịch vụ cộng đồng** (`M`)
  - **Mô tả:** Port bộ client (`WEB`, `VISIONOS`, `IOS`, `ANDROID_VR`, `ANDROID`, `TVHTML5 v5/v7`), lọc 20 `AD_RENDERERS`, tích hợp **`yt-dlp/ejs` chạy thẳng trên V8 của Node.js**, và endpoints Luna cho SponsorBlock/DeArrow/RYD/RSS/Search Suggestions/OAuth TV Device Code. Lưu settings/history JSON gọn (ghi atomic `.tmp`).
  - **Tiêu chí nghiệm thu:**
    - RAM RSS của `webos/service` giữ **< 35–40 MB** sau 20 lần resolve video liên tiếp.
    - Pass bộ test đối chứng dùng chung `shared/fixtures/` khớp kết quả với Android TV `:core`.
  - **Kiểm chứng:** `npm test --workspace=webos/service` + đo `process.memoryUsage().rss`.
  - **Phụ thuộc:** Task 1W.2.
  - **Files:** `webos/service/src/innertube.ts`, `streams.ts`, `ejs.ts`, `services.ts`, `auth.ts`, `store.ts`.

### Checkpoint 1W: webOS Service Core hoàn chỉnh
- [ ] Gọi Luna + HTTP loopback proxy phát thành công URL video thật qua trình duyệt cục bộ mà không bị CORS/403.

---

## Phase 2W: LG webOS 10-foot UI & Shaka Player MVP

- [ ] **Task 2W.1: Khởi tạo Web App (React + TS + Vite/Babel Chromium 68+ + Spatial Nav)** (`M`)
  - **Mô tả:** Thiết lập `webos/app/` dùng React + TypeScript, Vite + `@vitejs/plugin-legacy` / Babel (`core-js`) target **Chromium 68+**, tích hợp `@noriginmedia/norigin-spatial-navigation` (hoặc Enact Sandstone nếu chốt) cho D-pad 5 chiều + tương thích **con trỏ Magic Remote** + nút `Back` webOS (`keyCode 461`). Áp dụng token thiết kế từ `docs/tv-design-system.md` & `shared/i18n/{vi,en}.json`.
  - **Tiêu chí nghiệm thu:**
    - Không lỗi cú pháp JS trên webOS Simulator / Chromium cũ.
    - D-pad, chuột Magic Remote, và nút Back hoạt động tự nhiên không xung đột.
  - **Kiểm chứng:** `npm run build:app` + kiểm tra bundle size + test trên webOS Simulator.
  - **Phụ thuộc:** Checkpoint 1W.
  - **Files:** `webos/app/vite.config.ts`, `webos/app/src/App.tsx`, `webos/app/src/luna.ts`, `webos/app/src/styles/tokens.css`.

- [ ] **Task 2W.2: Màn hình Home, Search, Channel, Playlist** (`M`)
  - **Mô tả:** Dựng các trang duyệt 10-foot khớp thiết kế Android TV: Left Rail thu gọn, Home chips + lưới 16:9 ảo hóa (windowing tiết kiệm DOM trên TV), Search + bàn phím TV/gợi ý, Channel, Playlist. Giới hạn cache ảnh thumbnail tránh ngốn RAM.
  - **Tiêu chí nghiệm thu:**
    - Di chuyển D-pad mượt >= 30–60 fps trên TV thật/Simulator khi cuộn 100+ video card.
    - Gọi `luna://com.mytube.tv.service` tải dữ liệu có trạng thái loading/error/retry rõ ràng.
  - **Kiểm chứng:** Build `.ipk` + test trên Simulator / LG TV thật.
  - **Phụ thuộc:** Task 2W.1.
  - **Files:** `webos/app/src/pages/Home.tsx`, `Search.tsx`, `Channel.tsx`, `Playlist.tsx`.

- [ ] **Task 2W.3: Trình phát Shaka Player (MSE/DASH/HLS) & Điều khiển LG Remote** (`M`)
  - **Mô tả:** Tích hợp **Shaka Player** chạy qua `webos/service` loopback proxy (`bufferingGoal: 25s`, `rebufferingGoal: 2s`, kiểm tra `MediaCapabilities` để chọn AV1/VP9/H.264/AAC phù hợp từng đời TV, fallback audio AAC nếu MSE Opus lỗi). Gắn phím OK/2× hold, Left/Right ±10s, Play/Pause/FF/RW, Back, và **4 nút màu remote** (Đỏ/Xanh lá/Vàng/Xanh dương).
  - **Tiêu chí nghiệm thu:**
    - Phát mượt 1080p/4K không quảng cáo, tua/đổi chất lượng/tốc độ ổn định trên webOS.
    - Không bị crash `MSE appendBuffer` hay OOM khi xem video dài > 1 giờ.
  - **Kiểm chứng:** Đóng gói `.ipk`, `ares-install`, kiểm tra playback + Remote Inspector.
  - **Phụ thuộc:** Task 2W.2.
  - **Files:** `webos/app/src/player/ShakaEngine.ts`, `webos/app/src/pages/Watch.tsx`, `webos/app/src/components/PlayerControls.tsx`.

### Checkpoint 2W: webOS MVP hoạt động đầu-cuối
- [ ] Gói `.ipk` < 20 MB, cài qua Developer Mode chạy trơn Home → Search → Watch bằng cả D-pad và Magic Remote.

---

## Phase 3W: LG webOS Tính năng nâng cao & Tối ưu TV

- [ ] **Task 3W.1: Tài khoản QR TV Device Code, Library & Import/Export** (`M`)
  - **Mô tả:** Tích hợp đăng nhập OAuth Device Code kèm mã QR (`youtube.com/activate`), `WatchReporter`, đồng bộ Home/Subscriptions/History/Playlists, lưu local JSON (qua Luna service) + nhập/xuất file backup.
  - **Tiêu chí nghiệm thu:**
    - Đăng nhập giữ nguyên sau khi tắt/mở lại TV; bật Incognito tắt ghi lịch sử.
  - **Kiểm chứng:** Test thủ công vòng đời mở lại app & reset phiên.
  - **Phụ thuộc:** Checkpoint 2W.
  - **Files:** `webos/app/src/pages/Account.tsx`, `Library.tsx`, `Subscriptions.tsx`, `webos/service/src/watchReporter.ts`.

- [ ] **Task 3W.2: SponsorBlock, DeArrow, RYD, Chapters, Phụ đề Dedup & Storyboard** (`M`)
  - **Mô tả:** Dựng seekbar TV với 11 màu SponsorBlock + skip/ask/mute + Unskip, Chapters panel, DeArrow, RYD, phụ đề tùy chỉnh VTT (kèm khử lặp SmartTube), preview thumbnail từ Storyboard có giới hạn LRU bộ nhớ.
  - **Tiêu chí nghiệm thu:**
    - SponsorBlock skip chính xác theo `video.currentTime`; phụ đề không lặp dòng.
  - **Kiểm chứng:** Test với 3 video có SponsorBlock/DeArrow/phụ đề tự động.
  - **Phụ thuộc:** Task 2W.3.
  - **Files:** `webos/app/src/components/TvSeekbar.tsx`, `Captions.tsx`, `ChaptersDrawer.tsx`, `StatsOverlay.tsx`.

- [ ] **Task 3W.3: OLED Protection, Ambient Glow nhẹ, LAN Cast & Tối ưu RAM** (`M`)
  - **Mô tả:** Thêm OLED Black, screensaver dịch chuyển pixel nhẹ khi Music Mode/pause lâu, Ambient Glow CSS nhẹ (tự tắt nếu cấu hình chế độ tiết kiệm), trang LAN Cast (QR HTTP server từ `webos/service` có secret token), và tinh chỉnh GC/thumbnail/DOM để tránh webOS OOM killer.
  - **Tiêu chí nghiệm thu:**
    - Screensaver bật đúng lịch khi pause/nghe nhạc; gửi URL qua LAN Cast mở video tức thì.
    - Memory footprint ổn định sau 2 giờ sử dụng liên tục.
  - **Kiểm chứng:** Chrome Remote Inspector (Heap snapshot + Performance profile) qua `ares-inspect`.
  - **Phụ thuộc:** Task 3W.1, Task 3W.2.
  - **Files:** `webos/service/src/lanCast.ts`, `webos/app/src/components/OledScreensaver.tsx`, `Settings.tsx`.

### Checkpoint 3W: webOS hoàn chỉnh tính năng
- [ ] Pass đầy đủ kiểm thử chức năng + memory profiling qua `ares-inspect` trên TV/Simulator.

---

## Phase 4: Kiểm thử Thiết bị thật, Việt hóa 100%, CI/CD & Phát hành

- [ ] **Task 4.1: Hoàn thiện i18n Tiếng Việt & Kiểm tra UI 10-foot trên TV thật** (`M`)
  - **Mô tả:** Đảm bảo 0 chuỗi hardcode ở cả `android-tv` và `webos`, rà soát độ dễ đọc từ khoảng cách 3 m, độ tương phản WCAG, safe-zone overscan, và xử lý lỗi mạng/geo-block/bot-check bằng thông báo tiếng Việt dễ hiểu.
  - **Tiêu chí nghiệm thu:**
    - Script kiểm tra parity + grep chuỗi UI cứng không còn lỗi chính.
    - Chạy nghiệm thu thực tế trên TV/Box Android TV và LG webOS.
  - **Kiểm chứng:** `node shared/i18n/check-parity.mjs` + checklist QA TV thật.
  - **Phụ thuộc:** Checkpoint 3, Checkpoint 3W.
  - **Files:** `shared/i18n/*.json`, `android-tv/app-tv/src/main/res/values*/strings.xml`, `webos/app/src/i18n/*`.

- [ ] **Task 4.2: GitHub Actions CI/CD, Ký bản phát hành & Tài liệu cài đặt** (`M`)
  - **Mô tả:** Tạo workflow build/test tự động (`android-tv.yml` chạy unit test + ký release APK + `apksigner verify`; `webos.yml` chạy test + build `.ipk` bằng `@webos-tools/cli`), xuất `SHA256SUMS.txt` + `attest-build-provenance`. Viết hướng dẫn cài chi tiết (ADB/Downloader/USB cho Android TV; Developer Mode + **webOS Dev Manager** auto-renew + Homebrew Channel cho LG webOS).
  - **Tiêu chí nghiệm thu:**
    - CI xanh cho cả 2 nền tảng; artifact có checksum SHA-256 kiểm chứng được.
    - README hướng dẫn cài đặt từng bước dễ hiểu bằng tiếng Việt.
  - **Kiểm chứng:** Push tag test hoặc chạy workflow dispatch thành công.
  - **Phụ thuộc:** Task 4.1.
  - **Files:** `.github/workflows/android-tv.yml`, `.github/workflows/webos.yml`, `README.md`, `docs/install-guide.md`.

### Checkpoint 4: Phát hành v1.0.0
- [ ] Tất cả tiêu chí nghiệm thu của cả 2 nền tảng đạt.
- [ ] Kiểm chứng nâng cấp phiên bản (`AppUpdater` trên Android TV & ghi đè `.ipk` trên webOS) không mất dữ liệu người dùng.
