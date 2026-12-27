package com.mytube.tv

import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Intent
import android.os.Bundle
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import com.mytube.tv.core.model.ResolvedLink
import com.mytube.tv.i18n.ProvideTvStrings
import com.mytube.tv.player.PlaybackService
import com.mytube.tv.ui.MyTubeTvRoot
import com.mytube.tv.ui.theme.MyTubeTvTheme
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch

@UnstableApi
class MainActivity : ComponentActivity() {
    // A03: buffered channel guarantees cold-start deep links arriving before Compose subscribes are never dropped
    private val deepLinkChannel = Channel<ResolvedLink>(Channel.BUFFERED)
    private val deepLinks = deepLinkChannel.receiveAsFlow()

    // A02: active MediaController session binding keeps PlaybackService properly started/bound for Watch playback
    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var mediaController: MediaController? = null

    private var openPlayerTrigger by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as MyTubeApp
        openPlayerTrigger = intent?.getBooleanExtra(EXTRA_OPEN_PLAYER, false) == true
        handleIntent(intent, app)

        // Bind MediaSessionService early so system media controls & TV remote keys attach to the shared player
        val sessionToken = SessionToken(this, ComponentName(this, PlaybackService::class.java))
        controllerFuture = MediaController.Builder(this, sessionToken).buildAsync().also { future ->
            future.addListener({
                runCatching { mediaController = future.get() }
            }, ContextCompat.getMainExecutor(this))
        }

        setContent {
            val settings by app.core.settings.settings.collectAsState()
            val playerState by app.playerManager.state.collectAsState()

            // A19: only keep screen awake while actively playing with no error/ended state (protect OLED panels!)
            LaunchedEffect(playerState.isPlaying, playerState.error, playerState.ended) {
                val keepAwake = playerState.isPlaying && playerState.error == null && !playerState.ended
                if (keepAwake) {
                    window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                } else {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
            }

            ProvideTvStrings(settings.language) {
                MyTubeTvTheme(
                    accentArgb = settings.accent.argb,
                    oledBlack = settings.isOled,
                ) {
                    MyTubeTvRoot(
                        app = app,
                        deepLinks = deepLinks,
                        openPlayerInitially = openPlayerTrigger,
                        onOpenPlayerConsumed = { openPlayerTrigger = false },
                        onExitApp = { finish() },
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra(EXTRA_OPEN_PLAYER, false)) {
            openPlayerTrigger = true
        }
        handleIntent(intent, application as MyTubeApp)
    }

    override fun onStop() {
        super.onStop()
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val app = application as MyTubeApp
        // Preserve pause intent on backgrounding if video playback is active & not audio-only
        if (!isChangingConfigurations && !app.playerManager.state.value.audioOnly) {
            app.playerManager.pauseForLifecycle()
        }
    }

    override fun onDestroy() {
        controllerFuture?.let { MediaController.releaseFuture(it) }
        controllerFuture = null
        mediaController = null
        super.onDestroy()
    }

    private fun handleIntent(intent: Intent?, app: MyTubeApp) {
        val data = intent?.dataString ?: return
        lifecycleScope.launch {
            runCatching { app.core.innerTube.resolveLink(data) }
                .getOrNull()
                ?.let { deepLinkChannel.trySend(it) }
        }
    }

    @SuppressLint("RestrictedApi")
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val app = application as MyTubeApp
        app.playerManager.markUserInteraction()
        if (event.action == KeyEvent.ACTION_DOWN) {
            when (event.keyCode) {
                KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                    if (app.playerManager.state.value.current != null) {
                        if (event.repeatCount == 0) app.playerManager.togglePlayPause()
                        return true
                    }
                }
                KeyEvent.KEYCODE_MEDIA_PLAY -> {
                    if (app.playerManager.state.value.current != null) {
                        if (event.repeatCount == 0) app.playerManager.resumePlayback()
                        return true
                    }
                }
                KeyEvent.KEYCODE_MEDIA_PAUSE -> {
                    if (app.playerManager.state.value.current != null) {
                        app.playerManager.pausePlayback()
                        return true
                    }
                }
                KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> {
                    if (app.playerManager.state.value.current != null) {
                        app.playerManager.seekBy(30_000L)
                        return true
                    }
                }
                KeyEvent.KEYCODE_MEDIA_REWIND -> {
                    if (app.playerManager.state.value.current != null) {
                        app.playerManager.seekBy(-30_000L)
                        return true
                    }
                }
                KeyEvent.KEYCODE_MEDIA_NEXT -> {
                    if (app.playerManager.hasNext()) {
                        if (event.repeatCount == 0) app.playerManager.skipNext()
                        return true
                    }
                }
                KeyEvent.KEYCODE_MEDIA_PREVIOUS -> {
                    if (app.playerManager.state.value.current != null) {
                        if (event.repeatCount == 0) app.playerManager.skipPrevious()
                        return true
                    }
                }
            }
        }
        return super.dispatchKeyEvent(event)
    }

    companion object {
        const val EXTRA_OPEN_PLAYER = "com.mytube.tv.OPEN_PLAYER"
    }
}
