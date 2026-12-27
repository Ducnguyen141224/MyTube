# Third-Party Notices & Attributions

MyTube is distributed under the **GNU General Public License v3.0 or later (GPLv3+)** — see [LICENSE](../LICENSE).

This project adapts logic, assets, and design references from the following open-source projects and libraries:

## 1. Stream-Tube-Desktop (MIT License)
- **Source:** https://github.com/Avaneesh-Inamdar/Stream-Tube-Desktop (commit `09b6101`)
- **Copyright:** Copyright (c) 2026 Avaneesh Inamdar
- **Usage in MyTube:** Reference architecture and ported logic for multi-client InnerTube waterfall (`streams.rs`), ad filtering (`json.rs`), SponsorBlock/DeArrow/RYD/RSS integration (`services.rs`), TV OAuth 2.0 device flow (`auth.rs`), local HTTP loopback proxy & HLS master rewriting (`proxy.rs`), caption normalization (`captions.rs`), LAN Cast (`lan_cast.rs`), import/export formats (`import.rs`), Vietnamese locale baseline (`src/i18n/locales/vi.json`), and color/accent design palette (`src/ui/mod.rs`, `src/ui/pages/settings.rs`).
- **License:** MIT

```text
MIT License

Copyright (c) 2026 Avaneesh Inamdar

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
```

## 2. SmartTube — Subtitle Deduplication (MIT License)
- **Source:** https://github.com/yuliskov/SmartTube
- **Copyright:** Copyright (c) 2020-present yuliskov
- **Usage in MyTube:** Repeated-line rolling caption deduplication logic ported from `Stream-Tube-Desktop`'s `src/player/captions.rs` (originally derived from SmartTube's subtitle normalizer).
- **License:** MIT

```text
MIT License

Copyright (c) 2020-present yuliskov

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
```

## 3. Google ExoPlayer — WebVTT Handling (Apache License 2.0)
- **Source:** https://github.com/google/ExoPlayer / https://github.com/androidx/media
- **Usage in MyTube:** WebVTT parsing/timestamp sanitization patterns referenced by `captions.rs` (`shared` contract) and Media3 ExoPlayer runtime on Android TV.
- **License:** Apache License 2.0 (http://www.apache.org/licenses/LICENSE-2.0)

## 4. `yt-dlp/ejs` Challenge Solver Bundle (`shared/ejs/`)
Files bundled at `shared/ejs/yt.solver.core.min.js` and `shared/ejs/yt.solver.lib.min.js` (copied verbatim from `Stream-Tube-Desktop/third_party/ejs/`):

| File | Bytes | SHA-256 |
| :--- | ---: | :--- |
| `yt.solver.core.min.js` | 6949 | `333F68FFF3AFA5761DB121A7AF203DD61DA8215CC1F58FFB6E4F3DF63DA224C5` |
| `yt.solver.lib.min.js` | 151612 | `4958F109843696FE5F7D38322E7390F23BAE46B0B7C082C4377F0DEFBC7FA31C` |

- **`yt-dlp/ejs`** (https://github.com/yt-dlp/ejs) — **Unlicense** (public domain dedication).
- **`meriyah`** (bundled inside `yt.solver.lib.min.js`, https://github.com/meriyah/meriyah) — **ISC License**.
- **`astring`** (bundled inside `yt.solver.lib.min.js`, https://github.com/davidbonnet/astring) — **MIT License**.

## 5. NewPipeExtractor (GPLv3+ — Optional Android TV Fallback)
- **Source:** https://github.com/TeamNewPipe/NewPipeExtractor (`v0.27.1`)
- **Usage in MyTube:** Optional last-resort stream extraction fallback in Android TV (`:core`), used only after the primary multi-client InnerTube waterfall + `yt-dlp/ejs` fails.
- **License:** GNU General Public License v3.0 or later (GPLv3+), matching MyTube's project license.

## 6. External Community APIs & Services
- **SponsorBlock** — https://sponsor.ajay.app (CC BY-NC-SA 4.0 data API)
- **DeArrow** — https://dearrow.ajay.app (community titles and thumbnails)
- **Return YouTube Dislike** — https://returnyoutubedislikeapi.com (community dislike estimates)
- **Android TV / webOS Libraries:** Jetpack Compose for TV (`androidx.tv`), AndroidX Media3, Room, DataStore, OkHttp, `kotlinx.serialization`, `quickjs-kt`, Coil 3, ZXing Core (`android-tv`); React 18, Shaka Player, `@webos-tools/cli` (`webos`).
