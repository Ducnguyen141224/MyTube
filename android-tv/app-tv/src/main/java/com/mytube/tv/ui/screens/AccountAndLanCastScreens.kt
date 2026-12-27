package com.mytube.tv.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.util.UnstableApi
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import com.mytube.tv.MyTubeApp
import com.mytube.tv.core.account.AuthFailureReason
import com.mytube.tv.core.account.DeviceCode
import com.mytube.tv.core.account.PollResult
import com.mytube.tv.i18n.tr
import com.mytube.tv.ui.components.TvAvatar
import com.mytube.tv.ui.components.TvQrCard
import com.mytube.tv.ui.components.tvFocusablePill
import com.mytube.tv.ui.theme.MyTubeTheme
import com.mytube.tv.ui.theme.TvTokens
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** TV OAuth 2.0 Device Code sign-in screen with crisp Compose Canvas QR code. */
@UnstableApi
@Composable
fun AccountScreen(
    app: MyTubeApp,
    onSignedInDone: () -> Unit = {},
) {
    val colors = MyTubeTheme.colors
    val strings = com.mytube.tv.i18n.LocalTvStrings.current
    val scope = rememberCoroutineScope()
    val account by app.core.account.account.collectAsState()
    val syncRunning by app.core.accountSync.running.collectAsState()

    var deviceCode by remember { mutableStateOf<DeviceCode?>(null) }
    var busy by remember { mutableStateOf(false) }
    var errorText by remember { mutableStateOf<String?>(null) }
    var remainingFrac by remember { mutableFloatStateOf(1f) }

    fun requestNewCode() {
        if (busy) return
        busy = true
        errorText = null
        scope.launch {
            runCatching { app.core.account.startTvSignIn() }
                .onSuccess {
                    deviceCode = it
                    remainingFrac = 1f
                }
                .onFailure { errorText = it.message }
            busy = false
        }
    }

    LaunchedEffect(deviceCode) {
        val dc = deviceCode ?: return@LaunchedEffect
        val started = System.currentTimeMillis()
        var intervalMs = dc.intervalSec * 1000L
        while (true) {
            delay(intervalMs)
            val elapsed = System.currentTimeMillis() - started
            remainingFrac = (1f - elapsed.toFloat() / (dc.expiresInSec * 1000f)).coerceAtLeast(0f)
            if (remainingFrac <= 0f) {
                errorText = strings.get("The code expired. Try again.")
                deviceCode = null
                break
            }
            val result = runCatching { app.core.account.pollTvSignIn(dc) }.getOrNull() ?: continue
            when (result) {
                PollResult.Pending -> Unit
                PollResult.SlowDown -> intervalMs += 5_000L
                is PollResult.TerminalFailure -> {
                    // A16: stop polling immediately on access_denied / expired_token / invalid_grant
                    errorText = when (result.reason) {
                        AuthFailureReason.EXPIRED_TOKEN -> strings.get("The code expired. Try again.")
                        AuthFailureReason.ACCESS_DENIED -> strings.get("Cancelled")
                        AuthFailureReason.INVALID_GRANT, AuthFailureReason.OTHER -> "${strings.get("Something went wrong")} (${result.errorCode})"
                    }
                    deviceCode = null
                    break
                }
                is PollResult.Approved -> {
                    deviceCode = null
                    scope.launch { runCatching { app.core.accountSync.sync() } }
                    onSignedInDone()
                    break
                }
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = TvTokens.OverscanHorizontal, vertical = TvTokens.OverscanVertical),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        val info = account
        val dc = deviceCode
        when {
            info != null -> {
                TvAvatar(url = info.avatar, size = 96.dp, name = info.name)
                Spacer(Modifier.height(16.dp))
                Text(info.name, color = colors.textPrimary, fontSize = 28.sp, fontWeight = FontWeight.Bold)
                if (!info.handle.isNullOrBlank()) {
                    Text(info.handle!!, color = colors.textSecondary, fontSize = 16.sp)
                }
                Spacer(Modifier.height(28.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    Row(
                        modifier = Modifier
                            .tvFocusablePill(shape = RoundedCornerShape(24.dp), onClick = {
                                if (!syncRunning) scope.launch { runCatching { app.core.accountSync.sync() } }
                            })
                            .background(colors.chipSelectedBg)
                            .padding(horizontal = 24.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Filled.CloudSync, null, Modifier.size(20.dp), tint = colors.chipSelectedFg)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            if (syncRunning) tr("Refreshing…") else tr("Sync subscriptions"),
                            color = colors.chipSelectedFg,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    Row(
                        modifier = Modifier
                            .tvFocusablePill(shape = RoundedCornerShape(24.dp), onClick = {
                                scope.launch { app.core.account.signOut() }
                            })
                            .background(colors.chipBg)
                            .padding(horizontal = 24.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.AutoMirrored.Filled.Logout, null, Modifier.size(20.dp), tint = Color(0xFFFF6B6B))
                        Spacer(Modifier.width(8.dp))
                        Text(tr("Sign out"), color = colors.textPrimary, fontSize = 15.sp)
                    }
                }
            }
            dc != null -> {
                TvQrCard(
                    qrContent = dc.activateUrl,
                    title = tr("Scan this QR code with your phone"),
                    subtitle = tr("Or visit {0} and enter code", dc.verificationUrl),
                    codeText = dc.userCode,
                    urlHint = dc.activateUrl,
                    progressFraction = remainingFrac,
                )
                Spacer(Modifier.height(20.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(
                        modifier = Modifier
                            .tvFocusablePill(shape = RoundedCornerShape(22.dp), onClick = ::requestNewCode)
                            .background(colors.chipBg)
                            .padding(horizontal = 20.dp, vertical = 10.dp),
                    ) {
                        Text(tr("Generate new code"), color = colors.textPrimary, fontSize = 14.sp)
                    }
                    Box(
                        modifier = Modifier
                            .tvFocusablePill(shape = RoundedCornerShape(22.dp), onClick = { deviceCode = null })
                            .background(colors.chipBg)
                            .padding(horizontal = 20.dp, vertical = 10.dp),
                    ) {
                        Text(tr("Cancel"), color = colors.textPrimary, fontSize = 14.sp)
                    }
                }
            }
            else -> {
                Icon(Icons.Filled.QrCode2, null, Modifier.size(72.dp), tint = colors.accent)
                Spacer(Modifier.height(16.dp))
                Text(tr("Sign in to YouTube"), color = colors.textPrimary, fontSize = 28.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(10.dp))
                Text(
                    tr("Sign in to unlock your personal feed, subscriptions, playlists, and watch history"),
                    color = colors.textSecondary,
                    fontSize = 16.sp,
                )
                if (!errorText.isNullOrBlank()) {
                    Spacer(Modifier.height(12.dp))
                    Text(errorText!!, color = Color(0xFFFF6B6B), fontSize = 15.sp)
                }
                Spacer(Modifier.height(28.dp))
                Box(
                    modifier = Modifier
                        .tvFocusablePill(shape = RoundedCornerShape(26.dp), onClick = ::requestNewCode)
                        .background(colors.accent)
                        .padding(horizontal = 32.dp, vertical = 14.dp),
                ) {
                    Text(
                        if (busy) tr("Getting a code…") else tr("Sign in"),
                        color = Color.White,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        }
    }
}

/** Temporary private IPv4 LAN Cast screen with secret link & QR code. */
@UnstableApi
@Composable
fun LanCastScreen(
    app: MyTubeApp,
) {
    val colors = MyTubeTheme.colors
    val castUrl by app.core.lanCast.url.collectAsState()
    var errorText by remember { mutableStateOf<String?>(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = TvTokens.OverscanHorizontal, vertical = TvTokens.OverscanVertical),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        val activeUrl = castUrl
        if (activeUrl != null) {
            TvQrCard(
                qrContent = activeUrl,
                title = tr("Cast over LAN"),
                subtitle = tr("Keep your phone on the same Wi-Fi network as this TV"),
                urlHint = activeUrl,
            )
            Spacer(Modifier.height(22.dp))
            Box(
                modifier = Modifier
                    .tvFocusablePill(shape = RoundedCornerShape(24.dp), onClick = { app.core.lanCast.stop() })
                    .background(colors.chipBg)
                    .padding(horizontal = 24.dp, vertical = 12.dp),
            ) {
                Text(tr("Stop LAN Cast"), color = colors.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            }
        } else {
            Icon(Icons.Filled.Cast, null, Modifier.size(64.dp), tint = colors.accent)
            Spacer(Modifier.height(14.dp))
            Text(tr("Cast over LAN"), color = colors.textPrimary, fontSize = 28.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(10.dp))
            Text(tr("Scan to send a YouTube link from your phone"), color = colors.textSecondary, fontSize = 16.sp)
            if (!errorText.isNullOrBlank()) {
                Spacer(Modifier.height(12.dp))
                Text(errorText!!, color = Color(0xFFFF6B6B), fontSize = 15.sp)
            }
            Spacer(Modifier.height(26.dp))
            Box(
                modifier = Modifier
                    .tvFocusablePill(shape = RoundedCornerShape(24.dp), onClick = {
                        runCatching { app.core.lanCast.start() }
                            .onFailure { errorText = it.message }
                    })
                    .background(colors.accent)
                    .padding(horizontal = 28.dp, vertical = 14.dp),
            ) {
                Text(tr("Start LAN Cast"), color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}
