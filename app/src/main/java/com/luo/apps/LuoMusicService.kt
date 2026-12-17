package com.luo.apps

import android.content.Intent
import android.os.Handler
import android.os.Looper
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService

/**
 * Owns the music player independently of MusicActivity.
 *
 * MediaSessionService publishes the active session to Android system media
 * controls and maintains the media-playback foreground notification while
 * playback is active.
 */
class LuoMusicService : MediaSessionService() {
    companion object {
        const val ACTION_SET_SLEEP_TIMER = "com.luo.apps.music.SET_SLEEP_TIMER"
        const val ACTION_CANCEL_SLEEP_TIMER = "com.luo.apps.music.CANCEL_SLEEP_TIMER"
        const val EXTRA_SLEEP_TIMER_MINUTES = "sleep_timer_minutes"
    }

    private var player: ExoPlayer? = null
    private var mediaSession: MediaSession? = null
    private val timerHandler = Handler(Looper.getMainLooper())
    private var sleepTimerTask: Runnable? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val result = super.onStartCommand(intent, flags, startId)
        when (intent?.action) {
            ACTION_SET_SLEEP_TIMER -> {
                val minutes = intent.getIntExtra(EXTRA_SLEEP_TIMER_MINUTES, 0)
                val duration = MusicSleepTimerPolicy.durationMillis(minutes)
                if (duration != null) {
                    cancelSleepTimer()
                    sleepTimerTask = Runnable {
                        player?.pause()
                        sleepTimerTask = null
                    }.also { timerHandler.postDelayed(it, duration) }
                }
            }
            ACTION_CANCEL_SLEEP_TIMER -> cancelSleepTimer()
        }
        return result
    }

    private fun cancelSleepTimer() {
        sleepTimerTask?.let(timerHandler::removeCallbacks)
        sleepTimerTask = null
    }

    override fun onCreate() {
        super.onCreate()

        val exoPlayer = ExoPlayer.Builder(this)
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .build().apply {
            setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .build(),
                true
            )
            setHandleAudioBecomingNoisy(true)
        }
        player = exoPlayer
        exoPlayer.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                getSharedPreferences("luo_music", MODE_PRIVATE).edit()
                    .putBoolean("widget_is_playing", isPlaying)
                    .apply()
                LuoMusicWidgetProvider.refresh(this@LuoMusicService)
            }

            override fun onMediaItemTransition(mediaItem: androidx.media3.common.MediaItem?, reason: Int) {
                val metadata = mediaItem?.mediaMetadata
                getSharedPreferences("luo_music", MODE_PRIVATE).edit()
                    .putString("last_track_title", metadata?.title?.toString().orEmpty())
                    .putString("last_track_artist", metadata?.artist?.toString().orEmpty())
                    .apply()
                LuoMusicWidgetProvider.refresh(this@LuoMusicService)
            }
        })
        mediaSession = MediaSession.Builder(this, exoPlayer).build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? {
        return mediaSession
    }

    override fun onDestroy() {
        cancelSleepTimer()
        mediaSession?.let { session -> runCatching { session.release() } }
        mediaSession = null
        player?.let { exoPlayer -> runCatching { exoPlayer.release() } }
        player = null
        super.onDestroy()
    }
}
