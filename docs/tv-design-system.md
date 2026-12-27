# MyTube TV Design System — YouTube on TV (Cobalt 2025/2026) Spec

Unified 10-foot UI specification for **MyTube** on **Android TV** (`androidx.tv:tv-material:1.1.0`) and **LG webOS** (React + Chromium 87–132). Designed for 1080p baseline scaling cleanly to 4K (`2×`), OLED longevity, minimal RAM, and locked 60 fps D-pad responsiveness.

---

## 1. Color Palette (OLED-first Dark + True Black Mode)

| Token | Dark (Default) | OLED Black | Role |
| :--- | :--- | :--- | :--- |
| `bg` | `#0F0F0F` | `#000000` | App canvas & page background |
| `surface` | `#212121` | `#121212` | Left rail (expanded), panels, sheets, dialogs |
| `surface2` | `#282828` | `#1A1A1A` | Elevated cards, chips hover, dropdown menus |
| `hover` | `#3A3A3A` | `#2A2A2A` | Focused/hovered neutral controls |
| `border` | `#303030` | `#262626` | Subtle hairline dividers (`1px` / `1.dp`) |
| `text` | `#F1F1F1` | `#F1F1F1` | Primary text (titles, labels, active icons) |
| `text2` | `#AAAAAA` | `#AAAAAA` | Secondary text (channel names, views, timestamps) |
| `text3` | `#717171` | `#717171` | Tertiary / disabled / hint text |
| `chip` | `#272727` | `#1E1E1E` | Unselected topic/filter pill |
| `chipActiveBg` | `#F1F1F1` | `#F1F1F1` | Selected pill & high-contrast focus button fill |
| `chipActiveFg` | `#0F0F0F` | `#000000` | Text/icon on `chipActiveBg` |
| `link` | `#3EA6FF` | `#3EA6FF` | Links, timestamps in descriptions/comments |
| `members` | `#2BA640` | `#2BA640` | Members-only badge |
| `live` | `#FF0033` | `#FF0033` | Live indicator pill / dot |
| `focusRing` | `#FFFFFF` | `#FFFFFF` | Crisp `2px` / `2.dp` focus border (with subtle glow) |
| `osdScrimTop` | `rgba(0,0,0,0.72) → transparent` | same | Top-left static title contrast fade |
| `osdScrimBottom` | `transparent → rgba(0,0,0,0.88)` | same | Seekbar + 3-cluster OSD readability |

### 7 Selectable Accent Colors
Used for active switches, progress/resume bars, seekbar played fill, active highlights, and selected indicators.

| Name | Hex |
| :--- | :--- |
| Red *(default)* | `#FF0033` |
| Pink | `#F0307E` |
| Purple | `#AB47BC` |
| Blue | `#3EA6FF` |
| Teal | `#00BFA5` |
| Green | `#2BA640` |
| Amber | `#FFA000` |

### Font Stack
- **Primary (clean Vietnamese diacritics):** `Roboto`, `"Noto Sans"`, `system-ui`, `sans-serif`
- **Monospace (Stats for Nerds, Device Code, IP/ports):** `"Roboto Mono"`, `ui-monospace`, `monospace`

---

## 2. Typography Scale (1080p Baseline — 10-foot Viewing Distance)

Scale linearly by `2×` on native 4K CSS/layout viewports (Android TV handles `sp`/`dp` automatically via screen density).

| Role | Size (1080p) | Line Height | Weight | Max Lines | Usage |
| :--- | :---: | :---: | :---: | :---: | :--- |
| `Display / Player Title` | `32px` / `sp` | `40px` | `700` | `2` | Static top-left video title in Watch OSD, Hero banner |
| `Screen Heading` | `28px` / `sp` | `36px` | `700` | `1` | Page titles (Search, Subscriptions, Library, Settings) |
| `Shelf Heading` | `22px` / `sp` | `28px` | `600` | `1` | Horizontal shelf row headers |
| `Card Title` | `18px` / `sp` | `24px` | `500` | `2` | Video/Playlist titles inside shelves & grids |
| `Body / Control` | `18px` / `sp` | `24px` | `500` | `1` | Buttons, nav labels, chips, comments body |
| `Metadata` | `15px` / `sp` | `20px` | `400` | `1` | Channel name, view count, relative time |
| `Badge / Micro` | `13px` / `sp` | `16px` | `600` | `1` | Duration pill, `LIVE`, `4K`, `HDR`, `SHORTS` |
| `OSD Timecode` | `16px` / `sp` | `20px` | `500` | `1` | `tabular-nums` current/total time near seekbar |

Minimum readable body size at 10 feet is **`15px`** (micro badges `13px` bold only on high-contrast pills).

---

## 3. Layout Grid, Safe Overscan & Navigation Rail

### Overscan Safe-Zone (5% baseline on 1920×1080)
- **Horizontal padding:** `48px` (`48.dp`) on both left & right edges (shifted past the `72px` collapsed rail for main content).
- **Vertical padding:** `27px` (`27.dp`) top & bottom safe inset.
- **Border Radius:** Cards `12px`, pills/chips/buttons `9999px` (or `20px`), panels/sheets `16px`, badges `6px`, QR container `16px` (with quiet white border padding!).

### Collapsible Left Navigation Rail
- **Collapsed width:** `72px` (`72.dp`) — icon-only, clean `#0F0F0F` / `#000000` (92% opacity overlay).
- **Expanded width:** `248px` (`248.dp`) — expands smoothly on D-pad Left / rail focus (`180ms cubic-bezier(0.2, 0, 0, 1)`), translucent backdrop scrim behind right side so main shelf never shifts/reflows layout!
- **Top-to-bottom item order:**
  1. Account Avatar / Sign-in
  2. Search
  3. Home
  4. Subscriptions
  5. Shorts
  6. Music
  7. Library (History / Watch Later / Liked / Playlists)
  8. Settings *(pinned bottom)*
  9. Incognito pill *(visible badge when active)*

### Horizontal Shelf & Card Geometry (1080p)
- **16:9 Video Card (Home / Shelves):** width `360px` (`360.dp`), thumbnail `360×202px`, horizontal gap `24px`, vertical shelf gap `36px`. Shows 4 full cards + partial peek of 5th card to cue horizontal scroll.
- **Adaptive Grid (Channel / Playlist / Search / Library):** 4 columns at 1080p (`360–400px`), `24px` gap.
- **9:16 Shorts Shelf Card:** width `220px`, thumbnail `220×391px`, horizontal gap `20px`.
- **Card Footer:** `36px` circular channel avatar (optional) + 2-line title + 1-line metadata (`Channel · 1,2 Tr lượt xem · 3 ngày trước`). Resume bar (`3px` accent height) anchored at bottom edge of thumbnail.

### GPU-Only Focus Motion (Locked 60 fps)
- **NEVER animate `width`, `height`, `padding`, `margin`, or `border-width`** on focus (causes TV layout thrashing!).
- Animate **ONLY `transform` and `opacity`**:
  - Resting card: `transform: scale(1)`, subtle border transparent.
  - Focused card: `transform: scale(1.06)`, `border: 2px solid #FFFFFF` (reserved space with `transparent` at rest so zero layout shift!), `box-shadow` / elevation only on focused card.
  - Transition: `160ms cubic-bezier(0.2, 0, 0, 1)` (Android TV: `graphicsLayer { scaleX; scaleY }`).
  - `will-change: transform` applied **ONLY** on focused / animating cards (webOS VRAM guard!).
- **Focus Memory:** Each shelf and nav tab remembers its last focused item index.

---

## 4. Watch Player OSD — Exact YouTube on TV 2025/2026 Layout

1. **Top-Left Static Header (NON-clickable):**
   - Video title (`32px` bold, max 2 lines) + subtle subtitle (`Channel Name · Views · Date · 4K HDR` if available).
   - Positioned inside overscan safe-zone (`top: 32px`, `left: 48px`).
   - Top-right optional status badge (Incognito / SponsorBlock status / Cast indicator / Sleep Timer).
2. **Seekbar-First D-pad Focus:**
   - Opening the OSD automatically focuses the **seekbar** immediately.
   - `Left` / `Right` scrubs `-10s` / `+10s` (holding accelerates step: `10s → 30s → 60s`).
   - **Above Seekbar:**
     - Storyboard preview thumbnail (`240×135px` rounded `8px`, backed by **bounded 16 MB LRU cache**), timestamp pill, active chapter name, and hovered SponsorBlock segment label.
     - **Most Replayed Heatmap** subtle translucent SVG/Canvas curve (`height: 28px`, white/gray opacity `0.35`).
   - **Inside Seekbar Track (`6px` rest, `10px` focused):**
     - Chapter gap dividers (`2px` `#0F0F0F` cuts).
     - **11 SponsorBlock color bands** (exact hex codes from `innertube-contract.md`).
     - Buffered track (`rgba(255,255,255,0.28)`) + played progress (active accent color) + `18px` thumb knob when focused.
   - Timecodes (`tabular-nums`): current time left, remaining/total right.
3. **3-Cluster Bottom Control Bar (D-pad Down from Seekbar):**
   - **Left Cluster:**
     - Channel Avatar button (opens Channel screen)
     - **Description** button (opens **unified right-side panel** with tabs: *Description*, *Chapters* w/ thumbnails, *Metadata*)
     - Permanent **Subscribe / Subscribed** (+ Notify bell when subscribed)
   - **Center Cluster:**
     - `Previous` | `Play / Pause` (larger `56px` circular primary pill) | `Next`
   - **Right Cluster:**
     - `Like` (with count)
     - `Dislike` (RYD count)
     - `Comments` (opens right-side panel w/ Top / Timed / Newest + replies)
     - `Save / Playlist`
     - `CC` (styled captions toggle/picker)
     - `Settings` gear (popover/panel: Quality, Codec, HDR, Speed, Audio track, Aspect ratio, Ambient Glow toggle, Audio-only, Stats for Nerds, Loop, Sleep timer)
4. **Auto-hide:** Controls fade out after configurable delay (default `4s`, pause when interacting with seekbar/panels).
5. **Back Stack Order (strictly deterministic):**
   1. Dismiss open toast/modal/popover (e.g. Settings gear menu)
   2. Close side panel (Description/Chapters/Comments/Live Chat)
   3. Hide Watch OSD if visible (while playing)
   4. Exit Player / Shorts back to previous screen
   5. Return focus from content to expanded Left Rail
   6. Show exit confirmation ("Press Back again to exit" on Android TV / exit modal on webOS)

---

## 5. Side Panels & OLED Protection
- **Side Panel Width:** `460px` (`460.dp`) anchored right, `#181818` / `#0A0A0A` (`94%` opacity), smooth `translateX` slide (`200ms`). Video stays visible and slightly dimmed or squeezed cleanly on left without recreating the player surface!
- **Ambient Glow:** Optional, low-cost radial gradient / downsampled edge tint behind player or cards; **default OFF on low-RAM devices** (≤ 2 GB RAM).
- **OLED Black Screensaver:** Activates after **2 minutes** of Pause or during **Music / Audio-only Mode** — true `#000000` background with minimal clock / album info drifting gently every 30s (pixel shift ±24px) to eliminate burn-in.

---

## 6. Remote Key Mapping (Android TV & LG webOS)

| Physical Key | Android TV (`KeyEvent`) | LG webOS (`keyCode`) | Browse Action | Watch / Player Action | Shorts Action |
| :--- | :--- | :--- | :--- | :--- | :--- |
| **Up** | `KEYCODE_DPAD_UP` | `38` | Move focus up | Show OSD / Seekbar ↔ Controls | Previous Short |
| **Down** | `KEYCODE_DPAD_DOWN` | `40` | Move focus down | Show OSD / Seekbar → 3-cluster bar | Next Short |
| **Left** | `KEYCODE_DPAD_LEFT` | `37` | Move left / expand rail | Scrub `-10s` (hold accelerates) when seekbar/hidden | Open channel / back |
| **Right** | `KEYCODE_DPAD_RIGHT` | `39` | Move right / collapse rail | Scrub `+10s` (hold accelerates) when seekbar/hidden | Focus side actions |
| **OK / Enter (tap)** | `KEYCODE_DPAD_CENTER` / `ENTER` | `13` | Activate item | Play / Pause (or click focused OSD button) | Play / Pause |
| **OK / Enter (hold ≥450ms)** | Long-press | Long-press | Context menu (Save/Block) | **2× Speed Boost** (release restores speed) | Hold pause / info |
| **Back / Return** | `KEYCODE_BACK` | `461` (`Escape` on PC) | Strict back stack | Hide overlay → panel → exit player | Exit Shorts |
| **Play / Pause** | `KEYCODE_MEDIA_PLAY_PAUSE` | `19` / `415` / `179` | — | Toggle Play / Pause | Toggle Play / Pause |
| **Fast Forward / Rewind** | `MEDIA_FAST_FORWARD` / `REWIND` | `417` / `412` | — | Seek `+30s` / `-30s` | Next / Prev Short |
| **Next / Previous** | `MEDIA_NEXT` / `PREVIOUS` | `424` / `425` (or Ch+/−) | — | Next / Prev video or chapter | Next / Prev Short |
| **Red** *(LG)* | — | `403` | — | Manual skip / upvote active SponsorBlock segment | — |
| **Green** *(LG)* | — | `404` | — | Toggle quick Player Settings | — |
| **Yellow** *(LG)* | — | `405` | — | Toggle Subtitles / CC | Toggle CC |
| **Blue** *(LG)* | — | `406` | — | Toggle Stats for Nerds | Toggle Stats |
| **Search / Voice** | `KEYCODE_SEARCH` / `VOICE_ASSIST` | Magic Remote mic | Open Search (+ Voice on Android TV) | — | — |
