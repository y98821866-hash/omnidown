package com.omnidown.app

import android.app.Application
import android.util.Log
import com.omnidown.app.core.NativeDownloadEngine
import com.omnidown.app.core.NativeMediaRouter
import com.omnidown.app.core.SandboxCookieStore
import com.omnidown.app.model.TaskStatusResponse
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File

class OmniApplication : Application() {

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val engineReadyDeferred = CompletableDeferred<Unit>()

    lateinit var cookieStore: SandboxCookieStore
        private set
    lateinit var mediaRouter: NativeMediaRouter
        private set
    lateinit var downloadEngine: NativeDownloadEngine
        private set

    @Volatile
    var activeTaskListener: ((TaskStatusResponse) -> Unit)? = null

    override fun onCreate() {
        super.onCreate()
        cookieStore = SandboxCookieStore(File(filesDir, "cookies"))
        mediaRouter = NativeMediaRouter(this, cookieStore)
        downloadEngine = NativeDownloadEngine(this, mediaRouter, cookieStore) { update ->
            activeTaskListener?.invoke(update)
        }

        appScope.launch {
            try {
                YoutubeDL.getInstance().init(this@OmniApplication)
                FFmpeg.getInstance().init(this@OmniApplication)
                engineReadyDeferred.complete(Unit)
            } catch (e: Exception) {
                Log.e("OmniApplication", "Failed to init embedded yt-dlp/FFmpeg", e)
                engineReadyDeferred.completeExceptionally(e)
            }
        }
    }

    suspend fun awaitEngineReady() {
        engineReadyDeferred.await()
    }
}
