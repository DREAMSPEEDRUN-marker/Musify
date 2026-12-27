package com.dreamspeedrunmarker.musify

import android.content.Context
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService

object MusifyPlayer {
    @Volatile
    private var instance: ExoPlayer? = null

    fun get(context: Context): ExoPlayer {
        return instance ?: synchronized(this) {
            instance ?: ExoPlayer.Builder(context.applicationContext)
                .build()
                .also { instance = it }
        }
    }

    fun release() {
        instance?.release()
        instance = null
    }
}

class MusifyPlaybackService : MediaSessionService() {
    private var mediaSession: MediaSession? = null

    override fun onCreate() {
        super.onCreate()

        val player = MusifyPlayer.get(this)
        mediaSession = MediaSession.Builder(this, player).build()
    }

    override fun onGetSession(
        controllerInfo: MediaSession.ControllerInfo
    ): MediaSession? = mediaSession

    override fun onDestroy() {
        mediaSession?.run {
            player.pause()
            release()
        }
        mediaSession = null
        MusifyPlayer.release()
        super.onDestroy()
    }
}
