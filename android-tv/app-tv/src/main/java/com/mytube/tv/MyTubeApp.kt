package com.mytube.tv

import android.app.Application
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import com.mytube.tv.core.di.CoreContainer
import com.mytube.tv.player.CodecCapabilities
import com.mytube.tv.player.HardwareCodecProbe
import com.mytube.tv.player.TvMediaSessionProvider
import com.mytube.tv.player.TvPlayerManager
import com.mytube.tv.util.TvCoilConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

@UnstableApi
class MyTubeApp : Application(), SingletonImageLoader.Factory, TvMediaSessionProvider {
    lateinit var core: CoreContainer
        private set
    lateinit var codecCaps: CodecCapabilities
        private set
    lateinit var playerManager: TvPlayerManager
        private set

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onCreate() {
        super.onCreate()
        core = CoreContainer(
            context = this,
            appVersionName = BuildConfig.VERSION_NAME,
            applicationId = BuildConfig.APPLICATION_ID,
            isDebug = BuildConfig.DEBUG,
        )
        codecCaps = HardwareCodecProbe.probe(this)
        playerManager = TvPlayerManager(
            context = this,
            core = core,
            scope = appScope,
            codecCaps = codecCaps,
        )
        core.appUpdater.cleanupDownloadedApks()
    }

    override fun newImageLoader(context: PlatformContext): ImageLoader =
        TvCoilConfig.createImageLoader(
            context = this,
            okHttpClient = core.http.mediaClient,
            isLowRam = core.isLowRamDevice || codecCaps.isLowRamDevice,
        )

    override fun getSharedPlayer(): Player = playerManager.player
    override fun hasNext(): Boolean = playerManager.hasNext()
    override fun hasPrevious(): Boolean = playerManager.hasPrevious()
    override fun skipNext() = playerManager.skipNext()
    override fun skipPrevious() = playerManager.skipPrevious()
}
