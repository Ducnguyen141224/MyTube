# MyTube InnerTube & External Services Contract

Derived directly from `Stream-Tube-Desktop` commit `09b6101` (`src/api/streams.rs`, `src/api/innertube.rs`, `src/api/json.rs`, `src/api/services.rs`, `src/api/auth.rs`). Both **Android TV (`:core`)** and **LG webOS (`webos/service`)** MUST adhere to these exact client profiles, fallback ordering, ad-filtering rules, and external API contracts.

---

## 1. Base Endpoint & Visitor ID

- **InnerTube Base URL:** `https://www.youtube.com/youtubei/v1/{endpoint}?prettyPrint=false`
- **Anonymous Visitor ID endpoint:** `POST https://www.youtube.com/youtubei/v1/visitor_id?prettyPrint=false`
  - Payload: `{ "context": { "client": { "clientName": "WEB", "clientVersion": "2.20251120.01.00", "hl": "en", "gl": "US" } } }`
  - Response pointer: `/responseContext/visitorData`
  - Session cache TTL: **6 hours**.
- **Stream Resolution Cache TTL:** **4 hours** (never cache `is_live == true` manifests). Deduplicate in-flight requests per `videoId`.

---

## 2. Client Profiles

| Profile | `clientName` | `X-YouTube-Client-Name` | `clientVersion` | `User-Agent` | Purpose |
| :--- | :--- | :--- | :--- | :--- | :--- |
| **`WEB`** | `WEB` | `1` | `2.20251120.01.00` *(stream fallback uses `2.20260101.00.00`)* | Default | Browse, Search, Suggestions, Watch-Next, Comments, Live Chat, Visitor ID |
| **`VISIONOS`** | `VISIONOS` | `101` | `1.02` | `Mozilla/5.0 (Macintosh; Intel Mac OS X 15_7_3) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/26.0 Safari/605.1.15` | Primary HLS 4K client (no PO token required; sends `visitorData` + `X-Goog-Visitor-Id`) |
| **`IOS`** | `IOS` | `5` | `20.10.4` | `com.google.ios.youtube/20.10.4 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)` | HLS fallback (kids videos, live HLS); alternates kept `IOS_VISITOR` vs empty up to 5 attempts |
| **`ANDROID_VR`** | `ANDROID_VR` | `28` | `1.65.10` | `com.google.android.apps.youtube.vr.oculus/1.65.10 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip` | Adaptive DASH/MP4 formats including AV1/VP9/Opus/AAC |
| **`ANDROID`** | `ANDROID` | `3` | `20.10.38` | `com.google.android.youtube/20.10.38 (Linux; U; Android 11) gzip` | Last-resort muxed 360p fallback (e.g. YouTube Kids) |
| **`TVHTML5 v5`** | `TVHTML5` | `7` | `5.20251120` | `Mozilla/5.0 (SMART-TV; Linux; Tizen 2.4.0) AppleWebKit/538.1 (KHTML, like Gecko) Version/2.4.0 TV Safari/538.1` | Signed-in playback (age-restricted / bot-check bypass) & `n`/`signatureCipher` solving via `yt-dlp/ejs` |
| **`TVHTML5 v7`** | `TVHTML5` | `7` | `7.20251120.13.00` | `Mozilla/5.0 (ChromiumStylePlatform) Cobalt/25.lts.30.1034943-gold (unlike Gecko), Unknown_TV_Unknown_0/Unknown (Unknown, Unknown)` | OAuth 2.0 TV Device Code flow + authorized Browse/History/Playlists/Likes/Subscriptions |

### Extra `context.client` fields
- **`VISIONOS`:** `deviceMake: "Apple"`, `deviceModel: "RealityDevice17,1"`, `osName: "visionOS"`, `osVersion: "26.5.23O471"`, `userAgent`, `hl`, `gl`, `visitorData`
- **`IOS`:** `deviceMake: "Apple"`, `deviceModel: "iPhone16,2"`, `osName: "iPhone"`, `osVersion: "18.3.2.22D82"`, `userAgent`, `hl`, `gl` (alternate `visitorData`)
- **`ANDROID_VR`:** `deviceMake: "Oculus"`, `deviceModel: "Quest 3"`, `androidSdkVersion: 32`, `osName: "Android"`, `osVersion: "12L"`, `hl`, `gl`, `visitorData`
- **`ANDROID`:** `androidSdkVersion: 30`, `osName: "Android"`, `osVersion: "11"`, `hl`, `gl`, `visitorData`
- **`TVHTML5 v5`:** `deviceMake: "Samsung"`, `deviceModel: "UKS9800"`, `osName: "Tizen"`, `osVersion: "2.4.0"`, `userAgent`, `hl`, `gl` + `playbackContext.contentPlaybackContext.signatureTimestamp: <sts>` + optional `Authorization: Bearer <token>`

### Common Request Headers
- `Origin: https://www.youtube.com` (for `WEB`, `VISIONOS`, `IOS`, `TVHTML5 v5`, `TVHTML5 v7`)
- `X-YouTube-Client-Name`, `X-YouTube-Client-Version`, `User-Agent`
- `X-Goog-Visitor-Id` when sending `visitorData`

---

## 3. Stream Extraction Waterfall (`mode = "auto"`)

1. **AV1 Probe (signed-out & `codec_pref == "av1"`):** Try `ANDROID_VR` first. Return immediately if it contains an AV1 video stream; otherwise retain the response/error as `av1_probe` to avoid calling twice.
2. **`VISIONOS` (HLS 4K):** Request player response with session `visitorData`. Clear adaptive `audio`/`muxed` (require PO token). Parse `#EXT-X-STREAM-INF` & `#EXT-X-MEDIA TYPE=AUDIO`. **Probe** the original/first audio playlist URL — if 404/error, reject and fall through so video never plays silently.
3. **`TVHTML5 v5` (if signed in):** Fetch player script (`player_id` + `sts` from `iframe_api` / `tv-player-ias.js`). Request player with `Authorization: Bearer <token>` + `signatureTimestamp`. Solve `n` and `signatureCipher` challenges via `yt-dlp/ejs` (`shared/ejs/yt.solver.{lib,core}.min.js`). Drop any format whose challenge fails to solve.
4. **`IOS` (HLS fallback):** Up to **5 attempts**, alternating kept `IOS_VISITOR` (even attempts `0, 2, 4`) with empty visitor (odd attempts `1, 3`). Cache the first visitor that returns `/streamingData/hlsManifestUrl`; clear kept visitor if it fails again on attempt `>= 2`. Apply the same HLS audio probe.
5. **`ANDROID` (muxed 360p holdout):** Keep only `muxed` formats (clear adaptive `video`/`audio`); hold as `android_low` fallback behind TV / ANDROID_VR / NewPipeExtractor. *(Note: `Stream-Tube-Desktop` returns immediately if non-empty, or holds if empty; MyTube prefers trying TV/`ANDROID_VR` for >360p before falling back to muxed 360p when higher quality is available.)*
6. **`TVHTML5 v5` (unsigned):** Run with `yt-dlp/ejs` if not already tried while signed in.
7. **`ANDROID_VR` (adaptive VP9/AV1/H.264):** Reuse `av1_probe` if present. Reject if video formats exist without audio/muxed/HLS.
8. **Optional last-resort fallback (Android TV only, GPLv3+):** `NewPipeExtractor v0.27.1`.
9. **Live stream guard:** If a winning result has `is_live == true` and `hls_url == null` (common on TV client), retry `VISIONOS` then `IOS` for an HLS manifest.
10. **Bot-check IPv4/IPv6 auto-flip:** On errors containing `"not a bot"` or `"login_required"` (case-insensitive), switch session IP family (IPv4 ↔ IPv6, unless using proxy) once with a mutex and retry. If the other family also fails, flip back.

### Explicit Mode Overrides
- `"visionos"` / `"innertube"`: `VISIONOS` → `IOS` → `ANDROID_VR`
- `"tv"`: `TVHTML5 v5` → `VISIONOS` → `IOS`
- `"android_vr"`: `ANDROID_VR` → `VISIONOS` → `IOS`

### Loopback HTTP Proxy Spec
- Bind: `127.0.0.1:0` with random **48-hex-character secret** path prefix; constant-time comparison; reject wrong secrets with HTTP `403`.
- Headers: `Cache-Control: no-store`, CORS header for local webOS origin (`webOS` only).
- Range proxy: `1 MB` initial chunk / `8 MB` streaming chunks; **6-second HTTP 403 retry window** for newly minted TV stream URLs.
- HLS master rewrite: select **1 video variant + 1 audio rendition**, rewrite segment/key/`#EXT-X-MAP` URIs through proxy.
- DASH MPD (Android TV & optional webOS Shaka): include **HDR signaling (`PQ`/`HLG`/`BT.2020`)**, `<Role>` tags, and deduplicate audio tracks by `(langCode, label, audioTrackId)` — **never** by display label alone.

---

## 4. Ad Filtering Contract

### 20 `AD_RENDERERS` (skip entire subtree)
1. `adSlotRenderer`
2. `inFeedAdLayoutRenderer`
3. `adSlotAndLayoutMetadata`
4. `promotedVideoRenderer`
5. `compactPromotedVideoRenderer`
6. `promotedSparklesWebRenderer`
7. `promotedSparklesTextSearchRenderer`
8. `searchPyvRenderer`
9. `bannerPromoRenderer`
10. `statementBannerRenderer`
11. `brandVideoShelfRenderer`
12. `brandVideoSingletonRenderer`
13. `videoMastheadAdV3Renderer`
14. `mastheadAdV4Renderer`
15. `primetimePromoRenderer`
16. `playerLegacyDesktopWatchAdsRenderer`
17. `adBreakServiceRenderer`
18. `displayAdRenderer`
19. `actionCompanionAdRenderer`
20. `feedAdMetadataViewModel`

### 5 `AD_MARKERS` (reject regular renderers/lockups containing these keys)
1. `adSlotLoggingData`
2. `adLayoutLoggingData`
3. `adClientParams`
4. `adVideoId`
5. `promotedVideoRenderer`

### Additional Ad Badge Checks
- Key `style` or `badgeStyle` equals `"BADGE_STYLE_TYPE_AD"` or `"BADGE_STYLE_TYPE_AD_INFO"`
- Key `iconType` equals `"AD_BADGE"`

### Members-only Badge Detection
- Key `style` or `badgeStyle` equals `"BADGE_MEMBERS_ONLY"` or `"BADGE_STYLE_TYPE_MEMBERS_ONLY"`

---

## 5. InnerTube Browse & Account Endpoints

| Feature | Client | Endpoint | Key Payload |
| :--- | :--- | :--- | :--- |
| Home (signed out / topic) | `WEB` | `browse` | `browseId: "FEwhat_to_watch"` |
| Home (signed in) | `TVHTML5 v7` | `browse` | `browseId: "FEwhat_to_watch"` |
| Subscriptions Feed & Channels | `TVHTML5 v7` | `browse` | `browseId: "FEsubscriptions"` |
| Music Feed / Mixes | `TVHTML5 v7` | `browse` | `browseId: "FEtopics_music"` (wrap item `playlistId = "RD" + id`) |
| Account Playlists | `TVHTML5 v7` | `browse` | `browseId: "FEplaylist_aggregation"` |
| Account Playlist Detail | `TVHTML5 v7` | `browse` | `browseId: "VL{playlistId}"` |
| Account Info | `TVHTML5 v7` | `account/accounts_list` | `accountReadMask: { returnOwner: true }` |
| Edit Playlist | `TVHTML5 v7` | `browse/edit_playlist` | `playlistId`, `actions: [ACTION_ADD_VIDEO / ACTION_REMOVE_VIDEO_BY_VIDEO_ID]` |
| Save-to-playlist membership | `TVHTML5 v7` | `playlist/get_add_to_playlist` | `videoIds: [videoId]` |
| Like / Dislike / Clear | `TVHTML5 v7` | `like/{like\|dislike\|removelike}` | `target: { videoId }` |
| Subscribe / Unsubscribe | `TVHTML5 v7` | `subscription/{subscribe\|unsubscribe}` | `channelIds: [channelId]` |
| Search / Continuation | `WEB` | `search` | `query`, `params` or `continuation` |
| Search Suggestions (signed in) | Google Suggest | `GET https://suggestqueries-clients6.youtube.com/complete/search?client=youtube-lr&ds=yt&xhr=t&q={q}&hl={hl}` | Optional `Authorization: Bearer` |
| Watch Next / Chapters / Heatmap | `WEB` | `next` | `videoId`, optional `playlistId` |
| Live Chat (read-only) | `WEB` | `live_chat/get_live_chat` | `continuation` |

---

## 6. TV OAuth 2.0 Device Code Flow

- **Default Public TV OAuth Credentials** *(MUST be overridable via build config / user settings)*:
  - `CLIENT_ID`: `861556708454-d6dlm3lh05idd8npek18k6be8ba3oc68.apps.googleusercontent.com`
  - `CLIENT_SECRET`: `SboVhoG9s0rNafixCSGGKXAT`
  - `SCOPE`: `http://gdata.youtube.com https://www.googleapis.com/auth/youtube-paid-content`
- **Activation URL (QR target):** `https://www.youtube.com/activate?user_code={user_code}` (manual display: `youtube.com/activate`)
- **Step 1 — Request Device Code:** `POST https://www.youtube.com/o/oauth2/device/code`
  - Body: `{ "client_id", "scope", "device_id": "<32-hex>", "device_model": "ytlr::" }`
  - Header: `User-Agent: <TVHTML5 v7 UA>`
- **Step 2 — Poll Token:** `POST https://www.youtube.com/o/oauth2/token`
  - Body: `{ "client_id", "client_secret", "code": device_code, "grant_type": "http://oauth.net/grant_type/device/1.0" }`
  - Handle `authorization_pending`, `slow_down`, `expired_token`, `access_denied`.
- **Step 3 — Refresh Token:** `POST https://www.youtube.com/o/oauth2/token`
  - Body: `{ "client_id", "client_secret", "refresh_token", "grant_type": "refresh_token" }`
  - Refresh with **60-second safety margin** before `expires_at`. Clear session on HTTP `400`/`401`.
- **Incognito Guard:** When Incognito is enabled, `signed_in()` / `access_token()` / `session_identity()` MUST return `false`/`null` and `WatchReporter` MUST NOT send playback tracking pings.

---

## 7. External Community Services

### SponsorBlock (default server: `https://sponsor.ajay.app`)
- **SHA-256 Prefix:** First **2 bytes** (4 lowercase hex chars) of `SHA-256(videoId)`.
- **Fetch Segments:**
  - `GET {server}/api/skipSegments/{prefix4}?categories={urlEncodedJsonArray}&actionTypes=%5B%22skip%22,%22mute%22,%22poi%22,%22full%22%5D`
  - HTTP `404` → return `[]` (no error). Filter response entries where `videoID === requestedVideoId`. Sort ascending by `segment[0]`.
- **11 Categories & Exact Colors:**

| Category ID | Label | Hex Color |
| :--- | :--- | :--- |
| `sponsor` | Sponsor | `#00D400` |
| `selfpromo` | Unpaid/Self Promotion | `#FFFF00` |
| `interaction` | Interaction Reminder | `#CC00FF` |
| `intro` | Intermission/Intro | `#00FFFF` |
| `outro` | Endcards/Credits | `#0202ED` |
| `preview` | Preview/Recap | `#008FD6` |
| `hook` | Hook/Greetings | `#395699` |
| `music_offtopic` | Music: Non-Music | `#FF9900` |
| `filler` | Filler Tangent | `#7300FF` |
| `poi_highlight` | Highlight | `#FF1684` |
| `exclusive_access` | Exclusive Access | `#008A5C` |

- **Report Skip (viewed ping):** `POST {server}/api/viewedVideoSponsorTime?UUID={uuid}`
- **Vote:** `POST {server}/api/voteOnSponsorTime?UUID={uuid}&userID={userId}&type={1|0}`
- **User Info:** `GET {server}/api/userInfo?userID={privateId}` (404 → empty stats; clear `userName` if server echoes public `userID`).
- **Private User ID:** 36 random alphanumeric characters (`[A-Za-z0-9]`).

### DeArrow (`https://sponsor.ajay.app` & `https://dearrow-thumb.ajay.app`)
- **Branding:** `GET https://sponsor.ajay.app/api/branding/{prefix4}` (cache max 4000 entries).
  - Title: first entry with `!original && (locked || votes >= 0)`, strip `>` and trim.
  - Thumbnail time: rank `!original` / `original` entries with `votes >= 0 || locked` by `(locked DESC, votes DESC)`. If top is `original`, keep YouTube thumbnail (`null`). Else first finite `timestamp >= 1.0`. Else `randomTime * videoDuration` if `>= 1.0`.
- **Thumbnail URL:** `https://dearrow-thumb.ajay.app/api/v1/getThumbnail?videoID={videoId}&time={time}`

### Return YouTube Dislike
- `GET https://returnyoutubedislikeapi.com/votes?videoId={videoId}`
- Treat response where `likes == 0 && dislikes == 0 && viewCount == 0` as "no data" (fall back to YouTube's count).

### Channel RSS Feed
- `GET https://www.youtube.com/feeds/videos.xml?channel_id={channelId}`
- Parses `<entry>`: `<yt:videoId>`, `<title>`, `<published>` (ISO 8601), `<media:statistics views="...">`, `<link href="...">` (detect `/shorts/`).
