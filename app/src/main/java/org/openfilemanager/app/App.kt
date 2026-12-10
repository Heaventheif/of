package org.openfilemanager.app

import android.app.Application
import android.content.pm.ApplicationInfo
import android.os.StrictMode
import coil.Coil
import coil.ImageLoader
import coil.decode.VideoFrameDecoder
import org.openfilemanager.app.ui.components.ApkIcon
import org.openfilemanager.app.ui.components.ApkIconFactory
import org.openfilemanager.app.ui.components.ApkIconKeyer
import org.openfilemanager.app.ui.components.AudioArt
import org.openfilemanager.app.ui.components.AudioArtFactory
import org.openfilemanager.app.ui.components.AudioArtKeyer
import org.openfilemanager.ops.PendingRequestStore
import org.openfilemanager.app.platform.AppLog
import org.openfilemanager.imageedit.engine.CutEngine
import org.openfilemanager.app.settings.applyLanguage

class App : Application() {

    lateinit var container: AppContainer
        private set

    override fun attachBaseContext(base: android.content.Context) {
        super.attachBaseContext(base.applyLanguage())
    }

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        AppLog.install(this)
        container.settings.preload()
        installImageLoader()
        java.util.concurrent.Executors.newSingleThreadExecutor { r ->
            Thread(r, "app-token-prune").apply { isDaemon = true }
        }.apply {
            execute {
                val failures = runCatching { PendingRequestStore.purgeOlderThan(filesDir, PLAYLIST_TOKEN_MAX_AGE_MS) }
                    .getOrDefault(1)
                if (failures > 0) {
                    AppLog.e("app", "playlist token cleanup reported $failures failure(s)", null)
                }
            }
            shutdown()
        }
        if ((applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0) {
            enableStrictMode()
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level < TRIM_MEMORY_RUNNING_LOW_LEGACY) return
        runCatching { Coil.imageLoader(this).memoryCache?.trimMemory(level) }
        org.openfilemanager.imageedit.engine.CutEngine.trimMemory()
    }

    private companion object {
        const val TRIM_MEMORY_RUNNING_LOW_LEGACY = 10
        const val PLAYLIST_TOKEN_MAX_AGE_MS = 24L * 3600 * 1000
    }

    private fun installImageLoader() {
        Coil.setImageLoader(
            ImageLoader.Builder(this).components {
                add(VideoFrameDecoder.Factory())
                add(AudioArtFactory(), AudioArt::class.java)
                add(ApkIconFactory(), ApkIcon::class.java)
                add(AudioArtKeyer, AudioArt::class.java)
                add(ApkIconKeyer, ApkIcon::class.java)
            }.crossfade(false).build()
        )
    }

    private fun enableStrictMode() {
        StrictMode.setThreadPolicy(
            StrictMode.ThreadPolicy.Builder()
                .detectDiskReads()
                .detectDiskWrites()
                .detectNetwork()
                .penaltyLog()
                .build()
        )
        @Suppress("DEPRECATION")
        StrictMode.setVmPolicy(
            StrictMode.VmPolicy.Builder()
                .detectActivityLeaks()
                .detectLeakedClosableObjects()
                .detectLeakedSqlLiteObjects()
                .detectLeakedRegistrationObjects()
                .detectFileUriExposure()
                .penaltyLog()
                .build()
        )
    }
}
