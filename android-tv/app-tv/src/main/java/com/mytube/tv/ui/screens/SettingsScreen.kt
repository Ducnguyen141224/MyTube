package com.mytube.tv.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.util.UnstableApi
import androidx.tv.material3.Text
import com.mytube.tv.BuildConfig
import com.mytube.tv.MyTubeApp
import com.mytube.tv.core.backup.FullBackup
import com.mytube.tv.core.model.CodecPref
import com.mytube.tv.core.model.SegmentAction
import com.mytube.tv.core.model.SponsorCategory
import com.mytube.tv.core.prefs.SettingKeys
import com.mytube.tv.core.prefs.TvAccent
import com.mytube.tv.core.update.UpdateErrorCode
import com.mytube.tv.core.update.UpdateState
import com.mytube.tv.i18n.LocalTvStrings
import com.mytube.tv.i18n.TvStrings
import com.mytube.tv.i18n.tr
import com.mytube.tv.ui.components.TvChoiceRow
import com.mytube.tv.ui.components.TvConfirmDialog
import com.mytube.tv.ui.components.TvSearchKeyboard
import com.mytube.tv.ui.components.TvToggleRow
import com.mytube.tv.ui.components.tvFocusablePill
import com.mytube.tv.ui.theme.MyTubeTheme
import com.mytube.tv.ui.theme.TvTokens
import kotlinx.coroutines.launch

/** Maps hardened [UpdateErrorCode] values strictly to localized strings (R07/U01). */
fun mapUpdateErrorText(code: UpdateErrorCode, detail: String, strings: TvStrings): String = when (code) {
    UpdateErrorCode.NOT_CONFIGURED -> strings.get("No update source configured")
    UpdateErrorCode.DEBUG_BUILD -> strings.get("Debug builds do not self-update")
    UpdateErrorCode.PLAY_STORE_MANAGED -> strings.get("This copy was installed from Google Play. Please update via Google Play Store")
    UpdateErrorCode.OFFLINE -> strings.get("You are offline. Check your connection and try again")
    UpdateErrorCode.HTTP_ERROR -> strings.get("Could not check for updates: {0}", detail)
    UpdateErrorCode.INVALID_MANIFEST -> strings.get("Invalid update URL (HTTPS GitHub release required)")
    UpdateErrorCode.LOW_STORAGE -> strings.get("Not enough storage space to download this update")
    UpdateErrorCode.CANCELLED -> strings.get("Download cancelled by user")
    UpdateErrorCode.DOWNLOAD_FAILED -> strings.get("Could not check for updates: {0}", detail)
    UpdateErrorCode.MISSING_CHECKSUM, UpdateErrorCode.CHECKSUM_MISMATCH -> strings.get("SHA-256 verification failed — update rejected")
    UpdateErrorCode.INVALID_PACKAGE -> strings.get("No compatible Android TV release APK found")
    UpdateErrorCode.PACKAGE_MISMATCH -> strings.get("Package ID mismatch — update rejected")
    UpdateErrorCode.DOWNGRADE_REJECTED -> strings.get("Downgrade blocked — installed version is newer")
    UpdateErrorCode.SIGNATURE_MISSING -> strings.get("Update file is unsigned or unreadable — rejected")
    UpdateErrorCode.SIGNATURE_MISMATCH -> strings.get("Signing certificate mismatch — update rejected")
    UpdateErrorCode.PERMISSION_REQUIRED -> strings.get("Allow install from unknown apps if prompted by Android TV")
    UpdateErrorCode.INSTALL_LAUNCH_FAILED -> strings.get("Something went wrong")
}

private data class SettingSearchIndex(
    val categoryIndex: Int,
    val label: String,
    val keywords: String,
)

@UnstableApi
@Composable
fun SettingsScreen(
    app: MyTubeApp,
    initialCategory: String? = null,
    onOpenLanCast: () -> Unit,
) {
    val colors = MyTubeTheme.colors
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val strings = LocalTvStrings.current
    val settings by app.core.settings.settings.collectAsState()
    val updateState by app.core.appUpdater.state.collectAsState()

    val categories = listOf(
        tr("Theme"),
        tr("Player"),
        tr("SponsorBlock & DeArrow"),
        tr("Content filters"),
        tr("Network"),
        tr("Import / export"),
    )

    // A21: keyword index so searching "HDR", "SponsorBlock", "OLED", "màu", etc. matches real settings items
    val searchItems = remember(settings.language) {
        listOf(
            SettingSearchIndex(0, strings.get("OLED Black"), "oled black dark theme màu tối"),
            SettingSearchIndex(0, strings.get("Accent color"), "accent color colour màu nhấn"),
            SettingSearchIndex(0, strings.get("App language"), "language tiếng việt english ngôn ngữ"),
            SettingSearchIndex(0, strings.get("Ambient mode"), "ambient glow đèn nền"),
            SettingSearchIndex(0, strings.get("OLED screensaver delay"), "screensaver burn-in bảo vệ màn hình"),
            SettingSearchIndex(1, strings.get("Default quality"), "quality resolution 4k 1080p chất lượng"),
            SettingSearchIndex(1, strings.get("Preferred codec"), "codec av1 vp9 h264"),
            SettingSearchIndex(1, strings.get("HDR"), "hdr hdr10 hlg"),
            SettingSearchIndex(1, strings.get("Autoplay next video"), "autoplay tự động phát"),
            SettingSearchIndex(1, strings.get("Captions on by default"), "captions subtitles phụ đề cc"),
            SettingSearchIndex(1, strings.get("Most replayed graph"), "heatmap replayed biểu đồ"),
            SettingSearchIndex(1, strings.get("Seek bar preview thumbnails"), "storyboard thumbnail preview"),
            SettingSearchIndex(1, strings.get("NewPipeExtractor fallback"), "newpipe fallback"),
            SettingSearchIndex(2, strings.get("Enable SponsorBlock"), "sponsorblock skip tài trợ"),
            SettingSearchIndex(2, strings.get("DeArrow titles"), "dearrow title clickbait"),
            SettingSearchIndex(2, strings.get("DeArrow thumbnails"), "dearrow thumbnail"),
            SettingSearchIndex(2, strings.get("Return YouTube Dislike"), "ryd dislike không thích"),
            SettingSearchIndex(3, strings.get("Incognito"), "incognito ẩn danh"),
            SettingSearchIndex(3, strings.get("Save watch history on this device and YouTube"), "history lịch sử"),
            SettingSearchIndex(3, strings.get("Hide Shorts"), "shorts"),
            SettingSearchIndex(3, strings.get("Hide live streams"), "live trực tiếp"),
            SettingSearchIndex(3, strings.get("Hide upcoming / premieres"), "upcoming premiere sắp chiếu"),
            SettingSearchIndex(3, strings.get("Hide watched videos in feeds"), "watched đã xem"),
            SettingSearchIndex(4, strings.get("Force IPv4 for new requests. Turn this off if YouTube flags your IPv4 connection."), "ipv4 dns"),
            SettingSearchIndex(4, strings.get("Proxy"), "proxy socks http mạng"),
            SettingSearchIndex(4, strings.get("LAN Cast"), "lan cast qr điện thoại"),
            SettingSearchIndex(5, strings.get("Export full backup"), "export backup xuất sao lưu json"),
            SettingSearchIndex(5, strings.get("Import backup (JSON)"), "import backup nhập khôi phục json"),
            SettingSearchIndex(5, strings.get("Check for updates"), "update cập nhật apk"),
            SettingSearchIndex(5, strings.get("Update source repository"), "github repo owner"),
            SettingSearchIndex(5, strings.get("Reset to defaults"), "reset đặt lại mặc định"),
        )
    }

    var selectedCat by remember {
        mutableIntStateOf(
            when (initialCategory?.lowercase()) {
                "player" -> 1
                "sponsorblock" -> 2
                "filters" -> 3
                "network" -> 4
                "backup", "updates" -> 5
                else -> 0
            },
        )
    }
    var searchQuery by remember { mutableStateOf("") }
    var showSearchBox by remember { mutableStateOf(false) }
    var statusNotice by remember { mutableStateOf<String?>(null) }
    var confirmReset by remember { mutableStateOf(false) }
    var repoDraft by remember(settings.updateRepo) { mutableStateOf(settings.updateRepo) }

    // A14: Android SAF Document Pickers for Export & Import JSON backup
    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            runCatching {
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    FullBackup.exportToStream(app.core.db, app.core.settings, out)
                } ?: error(strings.get("Export failed: storage picker unavailable"))
            }.onSuccess {
                statusNotice = strings.get("Backup exported successfully")
            }.onFailure {
                statusNotice = strings.get("Export failed: {0}", it.message.orEmpty())
            }
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            runCatching {
                val res = context.contentResolver.openInputStream(uri)?.use { input ->
                    FullBackup.importFromStream(input, app.core.db, app.core.settings)
                } ?: error(strings.get("Import failed: file picker unavailable"))
                res
            }.onSuccess { res ->
                statusNotice = strings.get(
                    "Imported {0} subscriptions, {1} history entries, {2} playlists",
                    res.subscriptions,
                    res.history,
                    res.playlists,
                )
            }.onFailure {
                statusNotice = strings.get("Import failed: {0}", it.message.orEmpty())
            }
        }
    }

    // Throttled auto-check once Settings > Updates opens if configured & enabled
    LaunchedEffect(selectedCat, settings.checkUpdates, settings.updateRepo) {
        if (selectedCat == 5 && settings.checkUpdates && settings.updateRepo.isNotBlank()) {
            app.core.appUpdater.checkForUpdate(manual = false)
        }
    }

    val matchedSearchItems = remember(searchQuery, searchItems) {
        val q = searchQuery.trim()
        if (q.isEmpty()) emptyList()
        else searchItems.filter {
            it.label.contains(q, ignoreCase = true) || it.keywords.contains(q, ignoreCase = true)
        }
    }

    Box(Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = TvTokens.OverscanHorizontal, vertical = TvTokens.OverscanVertical),
            horizontalArrangement = Arrangement.spacedBy(28.dp),
        ) {
            // Left category rail
            Column(
                modifier = Modifier
                    .width(268.dp)
                    .fillMaxHeight(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(tr("Settings"), color = colors.textPrimary, fontSize = 28.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(6.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .tvFocusablePill(shape = RoundedCornerShape(12.dp), focusedScale = 1.02f, onClick = { showSearchBox = !showSearchBox })
                        .background(colors.chipBg)
                        .padding(horizontal = 14.dp, vertical = 9.dp),
                ) {
                    Text(
                        text = searchQuery.ifBlank { tr("Search settings") },
                        color = if (searchQuery.isBlank()) colors.textSecondary else colors.textPrimary,
                        fontSize = 14.sp,
                    )
                }
                Spacer(Modifier.height(4.dp))
                categories.forEachIndexed { idx, label ->
                    val active = idx == selectedCat && searchQuery.isBlank()
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .tvFocusablePill(shape = RoundedCornerShape(14.dp), focusedScale = 1.02f, onClick = {
                                searchQuery = ""
                                showSearchBox = false
                                selectedCat = idx
                            })
                            .background(if (active) Color.White.copy(alpha = 0.16f) else Color.Transparent)
                            .padding(horizontal = 16.dp, vertical = 11.dp),
                    ) {
                        Text(
                            text = label,
                            color = if (active) colors.textPrimary else colors.textSecondary,
                            fontSize = 16.sp,
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                        )
                    }
                }
                Spacer(Modifier.weight(1f))
                Text(
                    text = "MyTube v${BuildConfig.VERSION_NAME}",
                    color = colors.textTertiary,
                    fontSize = 13.sp,
                )
                if (app.core.isLowRamDevice) {
                    Text(
                        text = tr("Low-RAM mode"),
                        color = Color(0xFFFFA000),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }

            // Right settings pane
            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxHeight(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(bottom = 40.dp),
            ) {
                if (showSearchBox) {
                    item(key = "settings_search_kb") {
                        TvSearchKeyboard(
                            spaceLabel = tr("Space"),
                            backspaceLabel = tr("Backspace"),
                            clearLabel = tr("Clear search"),
                            searchLabel = tr("Done"),
                            voiceLabel = tr("Speak your search"),
                            voiceAvailable = false,
                            onChar = { searchQuery += it },
                            onBackspace = { if (searchQuery.isNotEmpty()) searchQuery = searchQuery.dropLast(1) },
                            onClear = { searchQuery = "" },
                            onSearch = { showSearchBox = false },
                            onVoice = {},
                        )
                    }
                }

                if (!statusNotice.isNullOrBlank()) {
                    item(key = "status_notice") {
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(colors.accent.copy(alpha = 0.22f))
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                        ) {
                            Text(statusNotice!!, color = colors.textPrimary, fontSize = 14.sp)
                        }
                    }
                }

                // A21: Show matching individual setting rows when searching
                if (searchQuery.isNotBlank()) {
                    if (matchedSearchItems.isEmpty()) {
                        item(key = "no_match") {
                            Text(tr("No settings match your search"), color = colors.textSecondary, fontSize = 16.sp)
                        }
                    } else {
                        items(matchedSearchItems, key = { "${it.categoryIndex}_${it.label}" }) { hit ->
                            TvChoiceRow(
                                label = hit.label,
                                subtitle = categories.getOrNull(hit.categoryIndex),
                                onClick = {
                                    selectedCat = hit.categoryIndex
                                    searchQuery = ""
                                    showSearchBox = false
                                },
                            )
                        }
                    }
                    return@LazyColumn
                }

                when (selectedCat) {
                    // Appearance / Theme / OLED Black / 7 Accents / Language
                    0 -> {
                        item(key = "oled") {
                            TvToggleRow(
                                label = tr("OLED Black"),
                                subtitle = "#000000",
                                checked = settings.isOled,
                                onToggle = {
                                    scope.launch { app.core.settings.set(SettingKeys.theme, if (settings.isOled) "dark" else "oled") }
                                },
                            )
                        }
                        item(key = "accent_row") {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(colors.surfaceElevated.copy(alpha = 0.65f))
                                    .padding(16.dp),
                            ) {
                                Text(tr("Accent color"), color = colors.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                                Spacer(Modifier.height(12.dp))
                                Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                                    TvAccent.entries.forEach { preset ->
                                        val selected = preset.id == settings.accentId
                                        Box(
                                            modifier = Modifier
                                                .size(40.dp)
                                                .tvFocusablePill(shape = CircleShape, focusedScale = 1.15f, onClick = {
                                                    scope.launch { app.core.settings.set(SettingKeys.accentId, preset.id) }
                                                })
                                                .background(Color(preset.argb))
                                                .border(
                                                    width = if (selected) 3.dp else 1.dp,
                                                    color = if (selected) Color.White else Color.White.copy(alpha = 0.2f),
                                                    shape = CircleShape,
                                                ),
                                        )
                                    }
                                }
                            }
                        }
                        item(key = "lang") {
                            TvChoiceRow(
                                label = tr("App language"),
                                subtitle = if (settings.language == "vi") "Tiếng Việt" else "English",
                                onClick = {
                                    scope.launch {
                                        val next = if (settings.language == "vi") "en" else "vi"
                                        app.core.settings.set(SettingKeys.language, next)
                                        app.core.settings.set(SettingKeys.region, if (next == "vi") "VN" else "US")
                                    }
                                },
                            )
                        }
                        item(key = "ambient") {
                            TvToggleRow(
                                label = tr("Ambient mode"),
                                subtitle = if (app.core.isLowRamDevice) tr("Ambient glow disabled on low-RAM devices") else tr("Soft glow of the video's colors around the player"),
                                checked = settings.ambientGlow,
                                onToggle = {
                                    scope.launch { app.core.settings.set(SettingKeys.ambientGlow, !settings.ambientGlow) }
                                },
                            )
                        }
                        item(key = "screensaver") {
                            TvChoiceRow(
                                label = tr("OLED screensaver delay"),
                                subtitle = if (settings.screensaverDelaySec == 0) tr("Off") else "${settings.screensaverDelaySec}s",
                                onClick = {
                                    val steps = listOf(120, 180, 300, 0)
                                    val next = steps[(steps.indexOf(settings.screensaverDelaySec) + 1) % steps.size]
                                    scope.launch { app.core.settings.set(SettingKeys.screensaverDelaySec, next) }
                                },
                            )
                        }
                    }

                    // Playback
                    1 -> {
                        item(key = "quality") {
                            TvChoiceRow(
                                label = tr("Default quality"),
                                subtitle = if (settings.qualityMaxHeight == 0) tr("Auto") else "${settings.qualityMaxHeight}p",
                                onClick = {
                                    val steps = listOf(0, 2160, 1440, 1080, 720, 480)
                                    val next = steps[(steps.indexOf(settings.qualityMaxHeight) + 1) % steps.size]
                                    scope.launch { app.core.settings.set(SettingKeys.qualityMaxHeight, next) }
                                },
                            )
                        }
                        item(key = "codec") {
                            TvChoiceRow(
                                label = tr("Preferred codec"),
                                subtitle = settings.preferredCodec.id.uppercase(),
                                onClick = {
                                    val list = CodecPref.entries
                                    val next = list[(list.indexOf(settings.preferredCodec) + 1) % list.size]
                                    scope.launch { app.core.settings.set(SettingKeys.preferredCodec, next.id) }
                                },
                            )
                        }
                        item(key = "hdr") {
                            TvToggleRow(
                                label = tr("HDR"),
                                checked = settings.preferHdr,
                                onToggle = { scope.launch { app.core.settings.set(SettingKeys.preferHdr, !settings.preferHdr) } },
                            )
                        }
                        item(key = "autoplay") {
                            TvToggleRow(
                                label = tr("Autoplay next video"),
                                checked = settings.autoplayNext,
                                onToggle = { scope.launch { app.core.settings.set(SettingKeys.autoplayNext, !settings.autoplayNext) } },
                            )
                        }
                        item(key = "captions_default") {
                            TvToggleRow(
                                label = tr("Captions on by default"),
                                checked = settings.captionsByDefault,
                                onToggle = { scope.launch { app.core.settings.set(SettingKeys.captionsByDefault, !settings.captionsByDefault) } },
                            )
                        }
                        item(key = "heatmap") {
                            TvToggleRow(
                                label = tr("Most replayed graph"),
                                checked = settings.seekbarHeatmap,
                                onToggle = { scope.launch { app.core.settings.set(SettingKeys.seekbarHeatmap, !settings.seekbarHeatmap) } },
                            )
                        }
                        item(key = "storyboard") {
                            TvToggleRow(
                                label = tr("Seek bar preview thumbnails"),
                                checked = settings.seekbarThumbnails,
                                onToggle = { scope.launch { app.core.settings.set(SettingKeys.seekbarThumbnails, !settings.seekbarThumbnails) } },
                            )
                        }
                        item(key = "newpipe") {
                            TvToggleRow(
                                label = tr("NewPipeExtractor fallback"),
                                checked = settings.enableNewPipeFallback,
                                onToggle = { scope.launch { app.core.settings.set(SettingKeys.enableNewPipeFallback, !settings.enableNewPipeFallback) } },
                            )
                        }
                    }

                    // SponsorBlock (11 categories) + DeArrow + RYD
                    2 -> {
                        item(key = "sb_enable") {
                            TvToggleRow(
                                label = tr("Enable SponsorBlock"),
                                checked = settings.sbEnabled,
                                onToggle = { scope.launch { app.core.settings.set(SettingKeys.sbEnabled, !settings.sbEnabled) } },
                            )
                        }
                        item(key = "da_titles") {
                            TvToggleRow(
                                label = tr("DeArrow titles"),
                                checked = settings.daTitles,
                                onToggle = { scope.launch { app.core.settings.set(SettingKeys.daTitles, !settings.daTitles) } },
                            )
                        }
                        item(key = "da_thumbs") {
                            TvToggleRow(
                                label = tr("DeArrow thumbnails"),
                                checked = settings.daThumbnails,
                                onToggle = { scope.launch { app.core.settings.set(SettingKeys.daThumbnails, !settings.daThumbnails) } },
                            )
                        }
                        item(key = "ryd") {
                            TvToggleRow(
                                label = tr("Return YouTube Dislike"),
                                checked = settings.rydEnabled,
                                onToggle = { scope.launch { app.core.settings.set(SettingKeys.rydEnabled, !settings.rydEnabled) } },
                            )
                        }
                        items(SponsorCategory.entries, key = { "sb_${it.key}" }) { cat ->
                            val currentAction = settings.sbAction(cat)
                            TvChoiceRow(
                                label = cat.displayName,
                                subtitle = currentAction.name,
                                onClick = {
                                    val acts = SegmentAction.entries
                                    val next = acts[(acts.indexOf(currentAction) + 1) % acts.size]
                                    scope.launch { app.core.settings.setSbAction(cat, next) }
                                },
                            )
                        }
                    }

                    // Content Filters & Privacy (A25: saveWatchHistory unified)
                    3 -> {
                        item(key = "incognito") {
                            TvToggleRow(
                                label = tr("Incognito"),
                                subtitle = if (settings.incognito) tr("Incognito mode is on") else tr("Incognito mode is off"),
                                checked = settings.incognito,
                                onToggle = { scope.launch { app.core.settings.setIncognito(!settings.incognito) } },
                            )
                        }
                        item(key = "save_history") {
                            TvToggleRow(
                                label = tr("Save watch history on this device and YouTube"),
                                subtitle = tr("When disabled, neither local nor remote watch history is recorded"),
                                checked = settings.saveWatchHistory,
                                onToggle = { scope.launch { app.core.settings.set(SettingKeys.saveWatchHistory, !settings.saveWatchHistory) } },
                            )
                        }
                        item(key = "hide_shorts") {
                            TvToggleRow(
                                label = tr("Hide Shorts"),
                                checked = settings.hideShorts,
                                onToggle = { scope.launch { app.core.settings.set(SettingKeys.hideShorts, !settings.hideShorts) } },
                            )
                        }
                        item(key = "hide_live") {
                            TvToggleRow(
                                label = tr("Hide live streams"),
                                checked = settings.hideLive,
                                onToggle = { scope.launch { app.core.settings.set(SettingKeys.hideLive, !settings.hideLive) } },
                            )
                        }
                        item(key = "hide_upcoming") {
                            TvToggleRow(
                                label = tr("Hide upcoming / premieres"),
                                checked = settings.hideUpcoming,
                                onToggle = { scope.launch { app.core.settings.set(SettingKeys.hideUpcoming, !settings.hideUpcoming) } },
                            )
                        }
                        item(key = "hide_watched") {
                            TvToggleRow(
                                label = tr("Hide watched videos in feeds"),
                                checked = settings.hideWatched,
                                onToggle = { scope.launch { app.core.settings.set(SettingKeys.hideWatched, !settings.hideWatched) } },
                            )
                        }
                    }

                    // Network & LAN Cast
                    4 -> {
                        item(key = "ipv4") {
                            TvToggleRow(
                                label = tr("Force IPv4 for new requests. Turn this off if YouTube flags your IPv4 connection."),
                                checked = settings.ipv4Only,
                                onToggle = { scope.launch { app.core.settings.set(SettingKeys.ipv4Only, !settings.ipv4Only) } },
                            )
                        }
                        item(key = "proxy_type") {
                            TvChoiceRow(
                                label = tr("Proxy"),
                                subtitle = settings.proxyType.uppercase(),
                                onClick = {
                                    val list = listOf("none", "http", "socks")
                                    val next = list[(list.indexOf(settings.proxyType) + 1) % list.size]
                                    scope.launch { app.core.settings.set(SettingKeys.proxyType, next) }
                                },
                            )
                        }
                        item(key = "lan_cast_entry") {
                            TvChoiceRow(
                                label = tr("LAN Cast"),
                                subtitle = tr("Send a YouTube link from your phone"),
                                onClick = onOpenLanCast,
                            )
                        }
                    }

                    // Import / Export (SAF) & Hardened In-App Updater (A14/A18/U01)
                    else -> {
                        item(key = "export_backup") {
                            TvChoiceRow(
                                label = tr("Export full backup"),
                                onClick = {
                                    runCatching { exportLauncher.launch("mytube-backup.json") }
                                        .onFailure { statusNotice = strings.get("Export failed: storage picker unavailable") }
                                },
                            )
                        }
                        item(key = "import_backup") {
                            TvChoiceRow(
                                label = tr("Import backup (JSON)"),
                                onClick = {
                                    runCatching { importLauncher.launch(arrayOf("application/json", "text/plain", "*/*")) }
                                        .onFailure { statusNotice = strings.get("Import failed: file picker unavailable") }
                                },
                            )
                        }
                        item(key = "upd_header") {
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = tr("Current version: {0}", BuildConfig.VERSION_NAME),
                                color = colors.textSecondary,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                        item(key = "upd_repo") {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(colors.surfaceElevated.copy(alpha = 0.65f))
                                    .padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(tr("Update source repository"), color = colors.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(colors.background)
                                            .padding(horizontal = 12.dp, vertical = 10.dp),
                                    ) {
                                        if (repoDraft.isEmpty()) {
                                            Text(tr("GitHub repository (owner/repo)"), color = colors.textTertiary, fontSize = 14.sp)
                                        }
                                        BasicTextField(
                                            value = repoDraft,
                                            onValueChange = { repoDraft = it.trim() },
                                            singleLine = true,
                                            textStyle = TextStyle(color = colors.textPrimary, fontSize = 14.sp),
                                            cursorBrush = SolidColor(colors.accent),
                                            modifier = Modifier.fillMaxWidth(),
                                        )
                                    }
                                    Box(
                                        modifier = Modifier
                                            .tvFocusablePill(shape = RoundedCornerShape(10.dp), onClick = {
                                                scope.launch { app.core.settings.set(SettingKeys.updateRepo, repoDraft) }
                                                statusNotice = strings.get("Saved")
                                            })
                                            .background(colors.chipSelectedBg)
                                            .padding(horizontal = 18.dp, vertical = 10.dp),
                                    ) {
                                        Text(tr("Save"), color = colors.chipSelectedFg, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        }
                        item(key = "upd_auto") {
                            TvToggleRow(
                                label = tr("Auto-check for updates"),
                                subtitle = tr("Checks at most once every 6 hours"),
                                checked = settings.checkUpdates,
                                onToggle = { scope.launch { app.core.settings.set(SettingKeys.checkUpdates, !settings.checkUpdates) } },
                            )
                        }
                        item(key = "upd_pre") {
                            TvToggleRow(
                                label = tr("Include pre-releases"),
                                checked = settings.updateIncludePrerelease,
                                onToggle = {
                                    scope.launch {
                                        app.core.settings.set(SettingKeys.updateIncludePrerelease, !settings.updateIncludePrerelease)
                                    }
                                },
                            )
                        }
                        item(key = "upd_check") {
                            val sub = when (val st = updateState) {
                                UpdateState.Idle -> tr("Sideloaded APK update")
                                UpdateState.Checking -> tr("Checking…")
                                UpdateState.UpToDate -> tr("Latest version installed")
                                UpdateState.NotConfigured -> tr("Enter a GitHub repository (owner/repo) in Settings to check for updates")
                                UpdateState.PlayStoreManaged -> tr("This copy was installed from Google Play. Please update via Google Play Store")
                                is UpdateState.Available -> tr("Update available: {0}", st.release.version)
                                is UpdateState.Downloading -> tr("Downloading… {0}%", (st.progress * 100f).toInt())
                                is UpdateState.ReadyToInstall -> tr("Update ready to install")
                                is UpdateState.Error -> mapUpdateErrorText(st.code, st.detail, strings)
                            }
                            TvChoiceRow(
                                label = tr("Check for updates"),
                                subtitle = sub,
                                onClick = { app.core.appUpdater.checkForUpdate(manual = true) },
                            )
                        }
                        when (val st = updateState) {
                            is UpdateState.Available -> {
                                item(key = "upd_available_card") {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(14.dp))
                                            .background(colors.accent.copy(alpha = 0.16f))
                                            .border(1.dp, colors.accent.copy(alpha = 0.5f), RoundedCornerShape(14.dp))
                                            .padding(18.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        Text(tr("Latest version: {0}", st.release.version), color = colors.textPrimary, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                                        if (st.release.notes.isNotBlank()) {
                                            Text(st.release.notes.take(400), color = colors.textSecondary, fontSize = 13.sp, lineHeight = 18.sp)
                                        }
                                        Text(tr("Android TV will open the system confirmation dialog to install this update"), color = colors.textSecondary, fontSize = 12.sp)
                                        Text(tr("Your data, subscriptions, and settings are preserved if an update fails"), color = colors.textTertiary, fontSize = 12.sp)
                                        Spacer(Modifier.height(4.dp))
                                        Box(
                                            modifier = Modifier
                                                .tvFocusablePill(shape = RoundedCornerShape(22.dp), onClick = { app.core.appUpdater.downloadAndInstall(st.release) })
                                                .background(colors.accent)
                                                .padding(horizontal = 24.dp, vertical = 10.dp),
                                        ) {
                                            Text(tr("Update now"), color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                                        }
                                    }
                                }
                            }
                            is UpdateState.Downloading -> {
                                item(key = "upd_cancel") {
                                    TvChoiceRow(
                                        label = tr("Cancel download"),
                                        subtitle = tr("Downloading… {0}%", (st.progress * 100f).toInt()),
                                        onClick = { app.core.appUpdater.cancelDownload() },
                                    )
                                }
                            }
                            is UpdateState.ReadyToInstall -> {
                                item(key = "upd_install") {
                                    TvChoiceRow(
                                        label = tr("Install update"),
                                        subtitle = tr("Android TV will open the system confirmation dialog to install this update"),
                                        onClick = { app.core.appUpdater.launchInstaller(st.file, st.release) },
                                    )
                                }
                            }
                            is UpdateState.Error -> {
                                val retryRel = st.release
                                if (retryRel != null) {
                                    item(key = "upd_retry") {
                                        TvChoiceRow(
                                            label = tr("Retry"),
                                            subtitle = mapUpdateErrorText(st.code, st.detail, strings),
                                            onClick = { app.core.appUpdater.retry(retryRel) },
                                        )
                                    }
                                }
                            }
                            else -> Unit
                        }
                        item(key = "reset_all") {
                            Spacer(Modifier.height(8.dp))
                            TvChoiceRow(
                                label = tr("Reset to defaults"),
                                onClick = { confirmReset = true },
                            )
                        }
                    }
                }
            }
        }

        // A21: Confirmation dialog before resetting settings
        if (confirmReset) {
            TvConfirmDialog(
                title = tr("Confirm reset settings"),
                message = tr("Reset all settings to their default values? Your subscriptions and watch history will stay safe."),
                confirmLabel = tr("Reset to defaults"),
                cancelLabel = tr("Cancel"),
                destructive = true,
                onConfirm = {
                    confirmReset = false
                    scope.launch {
                        app.core.settings.resetAll()
                        statusNotice = strings.get("Settings reset to defaults")
                    }
                },
                onDismiss = { confirmReset = false },
            )
        }
    }
}
