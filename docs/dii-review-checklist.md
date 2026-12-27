# Dii Independent Review — Master Verification Checklist

Trạng thái xử lý và bằng chứng kiểm chứng cho toàn bộ các mục rà soát độc lập (`W01–W19`, `A01–A25`, `R01–R08`, `U01`).

- **Quy ước trạng thái:** `FIXED` (đã sửa & có test/bằng chứng), `PARTIAL` (đã sửa một phần hoặc còn giới hạn phần cứng/cấu hình), `OPEN` (chưa đóng), `NOT REPRODUCED` (không tái hiện được / hợp lệ theo tài liệu gốc).
- **Tổng kết kiểm chứng độc lập (`#62`, cập nhật v1.0.1 `#85`):** **PASS — 0 lỗi CRITICAL/HIGH mở**. **116/116** kiểm thử tự động offline (`76` Android TV + `21` webOS service + `19` webOS app), `shared/i18n/check-parity.mjs` **1.260/1.260** khóa (0 cảnh báo).

---

## 0. Bản vá v1.0.1 (Kiểm chứng độc lập `#85`)

- **Android TV:** `versionCode=2`, `versionName=1.0.1` — `app-tv-debug.apk` (`32,898,513 B` / `31.37 MB`, SHA-256 `22EAE037F3CE063A34C5F3044FF48EE71CDD9873850EC577D6B2A996F4EE320A`), `app-tv-release-unsigned.apk` (`9,623,864 B` / `9.18 MB`, SHA-256 `D273C597175529AD565C6C45B46A94689815A5A35875C1A92114625B0ED28C39`); `:core:test` **38/38**, `:core-android:testDebugUnitTest` **10/10** (lint **0 errors, 4 warnings**), `:app-tv:testDebugUnitTest` **28/28** (lint **0 errors, 22 warnings, 1 hint**).
- **LG webOS:** `com.mytube.tv_1.0.1_all.ipk` (`596,824 B` / `0.57 MB`, SHA-256 `96DEC67453EFCF5B7A9B672B2B085EE34253D007FBADAEF6AFCEF200A5E08ECE`, `ares-package 3.2.6`, chứa đầy đủ `LICENSE`, `SOURCE.txt`, `THIRD_PARTY_NOTICES.md`); `webos/service` **21/21** (`check-node12.mjs` PASS, `+8.01 MB` net RSS), `webos/app` **19/19** (`chrome87`).

---

## 1. LG webOS (`W01–W19`)

| ID | Priority | Status | Evidence / File:Line | Regression Test |
| :--- | :---: | :---: | :--- | :--- |
| W01 | P1 | FIXED | `webos/service/scripts/build.mjs:17-42`, `tsconfig.json:3-4`, `scripts/check-node12.mjs`, `src/ejs.ts:28-55` — lowered to `node12`/`ES2019` w/ VM polyfills (`Object.hasOwn`, `replaceAll`, `.at`, `structuredClone`). *Lưu ý: host chạy Node v24.18.0; runtime Node 12.21/12.22 cần TV thật.* | `check-node12.mjs` PASS + `W01` unit test PASS |
| W02 | P1 | FIXED | `webos/app/src/components/VirtualizedShelf.tsx:101-162` — `VirtualizedGrid` có nút D-pad `<Focusable>` `Previous`/`Load more`; shelf trượt tự động khi `onFocusCapture` gần mép (26/26 item truy cập được bằng remote). | `webos/app` Vitest 17/17 PASS |
| W03 | P1 | FIXED | `webos/packaging/appinfo.json:12,17,19` (`handlesRelaunch: true`, `1920x1080`, `requiredACG: ["activity.operation"]`); `webos/app/src/lib/relaunch.ts`, `src/App.tsx:114-141` (`webOSRelaunch` + `PalmSystem.activate()` + validate deep-link). | `relaunchAndGuard.test.ts` PASS + CDP event test PASS |
| W04 | P2 | FIXED | `webos/app/src/App.tsx:157-196,431-440` — nối `queue`/`queueIndex` thực vào `WatchScreen` `onNextVideo` & `onPrevVideo` từ mọi màn hình. | `webos/app` build + Vitest PASS |
| W05 | P2 | FIXED | `webos/app/src/luna.ts:464-514`, `src/screens/ChannelScreen.tsx` — các tab `Videos`/`Shorts`/`Live`/`Playlists`/`About` trả dữ liệu tách biệt. | CDP verified (`videos=2, shorts=1, playlists=2`) |
| W06 | P2 | FIXED | `webos/app/src/lib/requestGuard.ts`, `src/screens/HomeScreen.tsx` — `RequestGuard` đơn điệu hủy phản hồi chip A trễ khi chuyển sang chip B; Retry thử lại `activeChip`. | `relaunchAndGuard.test.ts` PASS |
| W07 | P2 | FIXED | `webos/app/src/lib/localReactions.ts`, `WatchScreen.tsx`, `ShortsScreen.tsx` — Like/Dislike lưu cục bộ kèm thông báo đồng bộ; Watch Later/Favorites gọi `playlistAction("toggle")`; Shorts nối Like & Comments. | `webos/app` build + Vitest PASS |
| W08 | P2 | FIXED | `webos/service/src/watchReporter.ts:46-88`, `src/index.ts:199-243` — LRU `knownVideos`(64) fallback khi thiếu `video` metadata; tôn trọng nghiêm ngặt Incognito & `historyEnabled`. | `W08` unit test PASS |
| W09 | P2 | FIXED | `webos/app/src/screens/WatchScreen.tsx:419-462` — gỡ phụ đề giả; tải WebVTT thực qua `parseAndDedupVtt()` + `findActiveCue()`, báo `No captions available` khi không có. | `webos/app` build + Vitest PASS |
| W10 | P2 | FIXED | `webos/app/src/player/ShakaEngine.ts:218-246`, `WatchScreen.tsx:1442-1486` — chọn chất lượng gọi `selectQuality()` (tắt ABR hoặc về Auto); Audio-only gọi `setAudioOnly()`. | `webos/app` build + Vitest PASS |
| W11 | P2 | FIXED | `webos/service/src/innertube.ts:1168-1370`, `src/types.ts:98,127`; `webos/app/src/luna.ts`, `WatchScreen.tsx:768-776,1338-1365` — dùng token `sortTopToken`/`sortNewToken`/`sortTimedToken` thực từ máy chủ (nhận nhãn EN/VI). | `W11` unit test PASS |
| W12 | P2 | FIXED | `webos/app/src/App.tsx:266-277` — `ArrowUp`/`ArrowDown` cuộn `.watch-side-panel .scroll-y` khi chạm biên trong Comments/Live Chat. | `webos/app` build + CDP PASS |
| W13 | P2 | FIXED | `webos/app/src/screens/SettingsScreen.tsx:66-92,385-445` — Import thực bằng `<input type="file">` + `<textarea>` JSON dự phòng, gọi `importData()` và hiển thị số lượng nhập thực. | `webos/app` build + Vitest PASS |
| W14 | P2 | FIXED | `webos/app/src/screens/LanCastScreen.tsx:60-85` — không hiển thị QR IP giả khi service chưa sẵn sàng; hiện trạng thái tải/lỗi/không khả dụng trung thực. | `webos/app` build + Vitest PASS |
| W15 | P2 | FIXED | `webos/app/src/player/ShakaEngine.ts:249-299`, `src/components/StatsOverlay.tsx` — gỡ số liệu giả `4K`/`12400kbps`/`10260`, hiện `N/A` trung thực khi chưa có metric. | `dii-watch-stats-1080p-mock.png` verified (`#62`) |
| W16 | P2 | FIXED | `webos/service/src/store.ts:153-250` — ghi `.tmp` duy nhất (`0o600` + `fsyncSync` + rename retry 3× trên `EPERM`/`EBUSY`/`EACCES`), **không unlink file cũ trước**; file hỏng lưu sang `.corrupt.<ts>`. | `W16` fault-injection test PASS |
| W17 | P2 | FIXED | `webos/app/src/screens/SearchScreen.tsx` — `<input type="text">` trực tiếp hỗ trợ IME/dấu tiếng Việt, guard `isEditableFocused()`, debounce `280ms` + `RequestGuard`, `aria-label` cho phím chức năng. | `webos/app` build + Vitest PASS |
| W18 | P2 | FIXED | `webos/app/src/components/VirtualizedShelf.tsx`, `src/lib/spatialNav.ts:154-305` — trần DOM sliding-window (`10` shelf / `24` grid), cache `getBoundingClientRect()` (đo thực `1280×720`: `333` DOM, `2.8 MB` heap -> sau điều hướng `10.52 MB`). | `webos/app` Vitest + CDP measurements |
| W19 | P2 | FIXED | `webos/service/src/store.ts:242-249,642-655`, `src/auth.ts:198-203`, `src/index.ts:47` — `exportBackup()` xóa `oauthClientSecret`, `redactSecrets()` lọc log/lỗi, `signOut()` flush ngay, POSIX `chmod 0600` best-effort (*Windows NTFS ACL != POSIX `0600`*). | `W19` unit test PASS |

---

## 2. Android TV (`A01–A25`)

| ID | Priority | Status | Evidence / File:Line | Regression Test |
| :--- | :---: | :---: | :--- | :--- |
| A01 | P1 | FIXED | `app-tv/.../RequestTracker.kt:23`, `WatchScreen.kt:239-275` — `PlayerKeyRouter.shouldInterceptHiddenOk()` tránh nuốt phím OK khi EndScreen/Skip/Unskip/Up Next/Retry đang focus. | `PlayerKeyRouterAndTrackerTest` PASS |
| A02 | P1 | FIXED | `app-tv/.../MainActivity.kt:38-55,108-112` — bind `MediaController` tới `PlaybackService` (`SessionToken`) trong `onCreate` & release trong `onDestroy`; 1 `ExoPlayer` dùng chung. | `:app-tv:testDebugUnitTest` + lint PASS |
| A03 | P1 | FIXED | `core/.../innertube/InnerTube.kt:704` (siết validate URL/scheme/`@`/traversal); `app-tv/.../MainActivity.kt:34-36,89-96,115-122`, `MyTubeTvRoot.kt:71` (`Channel.BUFFERED` giữ deep-link cold-start + `onNewIntent`). | `AccountAndLinkRegressionTest` PASS |
| A04 | P2 | FIXED | `SearchScreen.kt:120-123,372`, `ShortsAndMusicScreens.kt:103-105`, `TvSidePanel.kt:55-76` — `BackHandler` đóng filter/panel trước; `TvSidePanel` focus nút Close & trả `returnFocusRequester`. | `:app-tv:testDebugUnitTest` PASS |
| A05 | P2 | FIXED | `FocusMemory.kt:4-25`, `HomeScreen.kt:102-105,163-177,269-280` — khôi phục `lastShelfId`, vị trí cuộn & `restoreFocusRequester` khi quay lại Home. | `FocusMemoryTest` + `PlayerKeyRouterAndTrackerTest` PASS |
| A06 | P2 | FIXED | `RequestTracker.kt:9-20`, `HomeScreen.kt:98-158,250`, `SearchScreen.kt:112-199,264-275`, `ChannelScreen.kt:90-137` — hủy request cũ bằng `RequestTracker` + `Job`; Home Retry thử lại `activeChipToken`. | `PlayerKeyRouterAndTrackerTest` PASS |
| A07 | P2 | FIXED | `SearchScreen.kt:155-177,341-363`, `ChannelScreen.kt:119-138,269-290`, `PlaylistScreens.kt:76-92,185-204` — nối continuation pagination (`Load more`) & hiển thị số lượng loaded/total. | `:app-tv:assembleDebug` + lint PASS |
| A08 | P2 | FIXED | `ShortsAndMusicScreens.kt:173-176,214` — tính động tỷ lệ `9:16` bằng `BoxWithConstraints` thay `480dp` cố định. | `:app-tv:assembleDebug` + lint PASS |
| A09 | P2 | FIXED | `SearchScreen.kt:207-212`, `TvKeyboard.kt:45-120` — cột bàn phím `verticalScroll()` gọn (`41×36dp` keys, `5dp` gaps) vừa `960×540dp`. | `:app-tv:assembleDebug` + lint PASS |
| A10 | P2 | FIXED | `SearchScreen.kt:215-248`, `TvKeyboard.kt:64-156` — thêm `BasicTextField` (`ImeAction.Search`) cho IME/tiếng Việt có dấu + `contentDescription` cho Backspace/Clear/Search/Voice. | `:app-tv:lintDebug` 0 errors |
| A11 | P2 | FIXED | `TvPlayerManager.kt:202,324,424,572-598`, `MainActivity.kt:98-105` — cờ `@Volatile userPaused` giữ ý định tạm dừng khi buffering/prepare/`onStop()`. | `:app-tv:testDebugUnitTest` PASS |
| A12 | P2 | FIXED | `TvPlayerManager.kt:327-328,672-679`, `ShortsAndMusicScreens.kt:129-134` — tắt `REPEAT_MODE_ONE` trên Shorts, tôn trọng `shortsAutoAdvance`, đồng bộ `index`. | `:app-tv:testDebugUnitTest` PASS |
| A13 | P2 | FIXED | `TvPlayerManager.kt:69-75,759-838`, `WatchScreen.kt:805-816` — khớp biến thể chất lượng theo `height + HFR + HDR`. | `:app-tv:testDebugUnitTest` PASS |
| A14 | P2 | FIXED | `core-android/.../backup/Backup.kt:3,305-451` (`db.withTransaction` rollback nguyên tử + khử trùng playlist + SAF stream helpers); `SettingsScreen.kt:148-186,440-455` (`CreateDocument`/`OpenDocument`). | `BackupTest` 3/3 PASS (incl. double-restore & rollback) |
| A15 | P2 | FIXED | `core/.../account/AccountRepository.kt:217`, `WatchReporter.kt:48-157` — guard `accountEpoch` ngăn báo cáo cũ dùng token tài khoản mới. | `WatchReporterTest` 3/3 PASS |
| A16 | P2 | FIXED | `core/.../account/AccountRepository.kt:73,85`; `app-tv/.../AccountAndLanCastScreens.kt:103-112` — dừng poll ngay trên `access_denied`/`expired_token`/`invalid_grant`. | `AccountAndLinkRegressionTest` PASS |
| A17 | P2 | FIXED | `app-tv/.../TvConfirmDialog.kt`, `SubscriptionsAndLibraryScreens.kt:410-496` — hộp thoại xác nhận (focus Cancel mặc định) khi xóa toàn bộ/từng mục lịch sử + thanh Undo. | `:app-tv:assembleDebug` + lint PASS |
| A18 | P1 | FIXED | Xem mục **U01 (Android TV)** bên dưới (đã cứng hóa backend + nối UI hoàn chỉnh). | `AppUpdaterTest` 3/3 PASS |
| A19 | P2 | FIXED | `MainActivity.kt:61-69,98-100` — gỡ `FLAG_KEEP_SCREEN_ON` khi pause/stop/ended/error (bảo vệ OLED). | `:app-tv:lintDebug` 0 errors |
| A20 | P2 | FIXED | `ShortsAndMusicScreens.kt:107-125,183-197,310-374` — hiển thị thông báo lỗi thực + nút Retry trên Shorts và Music. | `:app-tv:assembleDebug` + lint PASS |
| A21 | P2 | FIXED | `SettingsScreen.kt:112-145,280-310,592-615` — tìm kiếm theo từng mục cài đặt/từ khóa (`HDR`, `SponsorBlock`, `OLED`, `màu`) + `TvConfirmDialog` trước khi Reset. | `:app-tv:assembleDebug` + lint PASS |
| A22 | P2 | FIXED | `WatchScreen.kt:310-335` — `AspectRatioFrameLayout` điều khiển động `FIT`/`FILL`/`ZOOM` theo `onVideoSizeChanged`. | `:app-tv:lintDebug` 0 errors |
| A23 | P2 | FIXED | `TvNavigationRail.kt:71-140` — thay `animateDpAsState` bằng container cố định + GPU-only `graphicsLayer { scaleX; alpha }`. | `:app-tv:assembleDebug` + lint PASS |
| A24 | P2 | FIXED | `WatchScreen.kt:597-610` — đổi nhãn RAM Stats for Nerds thành `Java heap` (`tr("Java heap")`), dùng `N/A` / `off (software)`. | `:app-tv:testDebugUnitTest` PASS |
| A25 | P2 | FIXED | `core-android/.../di/CoreContainer.kt:121,134,330-341`, `TvPlayerManager.kt:238,386,1084-1114`, `SettingsScreen.kt:398-406` — hợp nhất `saveWatchHistory && !incognito` cho cả ghi cục bộ và báo cáo YouTube. | `:core-android:testDebugUnitTest` PASS |

---

## 3. Release, CI, Security & Legal (`R01–R08`)

| ID | Priority | Status | Evidence / File:Line | Regression Test |
| :--- | :---: | :---: | :--- | :--- |
| R01 | P1 | FIXED | `:core-android:lintDebug`: **0 errors, 4 warnings**; `:app-tv:lintDebug`: **0 errors, 25 warnings, 1 hint** (`#62`). | `./gradlew.bat :app-tv:lintDebug :core-android:lintDebug` |
| R02 | P1 | FIXED | `.github/workflows/android-tv.yml` + `android-tv/app-tv/build.gradle.kts:26-52` — `signingConfigs.release` đọc `ANDROID_KEYSTORE_PATH`/`ANDROID_STORE_PASSWORD`/`ANDROID_KEY_ALIAS`/`ANDROID_KEY_PASSWORD`, fallback unsigned khi chưa đặt. | Unsigned Release APK verified (`9.12 MB`, `#62`) |
| R03 | P1 | FIXED | `core-android/.../update/AppUpdater.kt` — `DEFAULT_REPO = ""`, HTTPS GitHub release only, `SHA256SUMS.txt` basename/tail, loại debug/wrong-ABI/unsigned/wrong-pkg/downgrade/wrong-cert (`GET_SIGNING_CERTIFICATES`), `StatFs`, `.part` atomic. | `AppUpdaterTest` 3/3 PASS |
| R04 | P2 | FIXED | `AndroidManifest.xml:24-27,42`, `res/xml/data_extraction_rules.xml` — `android.hardware.wifi required="false"`, loại dữ liệu riêng tư/token khỏi cloud backup & device transfer. | `:app-tv:lintDebug` 0 errors |
| R05 | P2 | FIXED | `webos/packaging/build-ipk.mjs:62-92` — đóng gói `LICENSE`, `THIRD_PARTY_NOTICES.md`, `SOURCE.txt` (app) và `LICENSE`, `SOURCE.txt` (service) vào `data.tar.gz`. | Verified inside `com.mytube.tv_1.0.0_all.ipk` (`#62`) |
| R06 | P2 | FIXED | `.github/workflows/webos.yml` — pin `@webos-tools/cli@3.2.6`, dùng strict `npm ci` (`webos/service/package-lock.json` & `webos/app/package-lock.json` đều có). | YAML validated |
| R07 | P2 | FIXED | `shared/i18n/{en,vi}.json` (**1.240 khóa**), `scripts/generate-i18n.mjs`, `UpdateErrorCode` (18 mã lỗi typed, không hardcode EN). | `check-parity.mjs` PASS + `StringsParityTest` PASS |
| R08 | P2 | FIXED | Kiểm chứng độc lập tổng hợp tại `#62` — **104/104** offline tests + **1.240/1.240** i18n + xác thực checksum 3 artifact (giới hạn phần cứng ghi rõ bên dưới). | `#62` sign-off |

---

## 4. In-App Updater (`U01`)

| ID | Priority | Status | Evidence / File:Line | Regression Test |
| :--- | :---: | :---: | :--- | :--- |
| U01 (Android TV) | P1 | PARTIAL | **Code & unit test hoàn chỉnh** (`AppUpdater.kt`, `SettingsScreen.kt:69-88,456-590`, `MyTubeTvRoot.kt:327-350`): `DEFAULT_REPO=""`, kiểm tra HTTPS/SHA-256/ABI/package/versionCode/signing-cert/PlayStore, tiến trình tải, Hủy/Thử lại, throttle 6h, thông báo hộp thoại xác nhận hệ thống Android OS. *Còn giới hạn phần cứng: chưa test `PackageInstaller` / `REQUEST_INSTALL_PACKAGES` / Play Store detection trên Android TV thật.* | `AppUpdaterTest` 3/3 PASS |
| U01 (LG webOS) | P1 | FIXED | `webos/service/src/updater.ts` (`updateCheck`, `updateRepo: ""`, HTTPS GitHub API, throttle 6h, SemVer, `installMode: "store_or_devmode"`, `canSelfInstall: false`) + `webos/app/src/screens/SettingsScreen.tsx:448-578` (thông báo chính thức LG Content Store / `webOS Dev Manager` / `ares-install`, không tự cài ngầm). | `U01-webOS` unit test PASS + `dii-settings-about-1080p-mock.png` verified (`#62`) |

---

## 5. Artifact cuối cùng & Chữ ký SHA-256 (`#62`)

| Artifact | Size | Timestamp | SHA-256 | Verify |
| :--- | ---: | :--- | :--- | :--- |
| `android-tv/app-tv/build/outputs/apk/debug/app-tv-debug.apk` | `34,093,008 B` (`32.51 MB`) | `2026-12-27 11:08:55` | `D1BEEFF8BEFED8BD617B41008520B83EDE7E3809B801A9A46A2F6AF8953E6B8A` | `apksigner verify` exit 0 |
| `android-tv/app-tv/build/outputs/apk/release/app-tv-release-unsigned.apk` | `9,565,048 B` (`9.12 MB`) | `2026-12-27 11:10:26` | `F7DD8E91A2A771F087B8CD57E5970C2F3D599FD2279CD06F6D732351338E2D41` | R8 shrunk; unsigned khi thiếu env keystore |
| `webos/packaging/dist/com.mytube.tv_1.0.0_all.ipk` | `588,378 B` (`0.56 MB`) | `2026-12-27 11:10:59` | `EACD693F9B26BB98426A298F36259101C54497A4083641C760447CA02489BFD6` | `ares-package 3.2.6` exit 0 + `R05` verified |

## 6. Giới hạn phần cứng còn lại (chưa thể kiểm thử cục bộ)

- Không có Android TV/Box thật hoặc Android TV AVD/system image (máy chỉ có AVD điện thoại `Pixel_7`/`Pixel_10`).
- Không có TV LG webOS 22–26 thật để chạy runtime **Node 12.21/12.22**, bộ giải mã phần cứng 4K60 HDR10/HLG/Dolby Vision, con trỏ/bánh xe Magic Remote, và POSIX `0600` (NTFS ACL trên Windows khác Linux).
- APK release chưa ký (chờ keystore của người dùng); `updateRepo` mặc định `""` (`NotConfigured`) cho tới khi người dùng cấu hình kho GitHub thật.
