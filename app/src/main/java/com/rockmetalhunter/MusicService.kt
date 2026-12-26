package com.rockmetalhunter

import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.media.audiofx.Equalizer
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService

class MusicService : MediaSessionService() {
    private var mediaSession: MediaSession? = null
    private lateinit var player: ExoPlayer
    private var equalizer: Equalizer? = null

    companion object {
        @Volatile var currentAudioSessionId: Int = 0
        const val ACTION_EQ_PRESET = "com.rockmetalhunter.EQ_PRESET"
        const val ACTION_EQ_BAND = "com.rockmetalhunter.EQ_BAND"
        const val ACTION_EQ_DISABLE = "com.rockmetalhunter.EQ_DISABLE"
        const val ACTION_EQ_CUSTOM = "com.rockmetalhunter.EQ_CUSTOM"
        const val ACTION_SLEEP_TIMER = "com.rockmetalhunter.SLEEP_TIMER"
        const val ACTION_SLEEP_CANCEL = "com.rockmetalhunter.SLEEP_CANCEL"
    }

    private val sleepHandler = Handler(Looper.getMainLooper())
    private var sleepRunnable: Runnable? = null

    override fun onCreate() {
        super.onCreate()
        player = ExoPlayer.Builder(this).build().apply {
            setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(), true)
            setHandleAudioBecomingNoisy(true)
        }
        currentAudioSessionId = player.audioSessionId
        mediaSession = MediaSession.Builder(this, player).build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = mediaSession

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        try {
            when (intent?.action) {
                ACTION_EQ_PRESET -> {
                    val eq = getOrCreateEqualizer()
                    val preset = intent.getIntExtra("preset", 0)
                    val levels = when (preset) {
                        0 -> intArrayOf(500, 300, 0, 300, 500)
                        1 -> intArrayOf(700, 400, -100, 400, 700)
                        2 -> intArrayOf(1000, 500, 0, 0, -200)
                        3 -> intArrayOf(-200, 0, 400, 500, 200)
                        4 -> intArrayOf(-200, 0, 200, 500, 700)
                        else -> intArrayOf(0, 0, 0, 0, 0)
                    }
                    if (eq != null) {
                        for (i in 0 until minOf(eq.numberOfBands.toInt(), levels.size)) {
                            setBandLevelSafely(eq, i, levels[i])
                        }
                        eq.enabled = true
                    }
                }
                ACTION_EQ_BAND -> {
                    val eq = getOrCreateEqualizer()
                    val band = intent.getIntExtra("band", -1)
                    val level = intent.getIntExtra("level", 0)
                    if (eq != null && band >= 0 && band < eq.numberOfBands) {
                        setBandLevelSafely(eq, band, level)
                        eq.enabled = true
                    }
                }
                ACTION_EQ_CUSTOM -> {
                    val eq = getOrCreateEqualizer()
                    val levels = intent.getIntArrayExtra("levels")
                    if (eq != null && levels != null) {
                        for (i in 0 until minOf(eq.numberOfBands.toInt(), levels.size)) setBandLevelSafely(eq, i, levels[i])
                        eq.enabled = true
                    }
                }
                ACTION_EQ_DISABLE -> equalizer?.enabled = false
                ACTION_SLEEP_TIMER -> {
                    sleepRunnable?.let { sleepHandler.removeCallbacks(it) }
                    val minutes = intent.getIntExtra("minutes", 30).coerceIn(1, 240)
                    sleepRunnable = Runnable {
                        player.pause()
                        sleepRunnable = null
                    }
                    sleepHandler.postDelayed(sleepRunnable!!, minutes * 60_000L)
                }
                ACTION_SLEEP_CANCEL -> {
                    sleepRunnable?.let { sleepHandler.removeCallbacks(it) }
                    sleepRunnable = null
                }
            }
        } catch (_: Exception) {
            // Device audio effects may be unavailable.
        }
        return super.onStartCommand(intent, flags, startId)
    }

    private fun getOrCreateEqualizer(): Equalizer? {
        if (equalizer == null) {
            val sessionId = player.audioSessionId
            if (sessionId == 0) return null
            equalizer = Equalizer(0, sessionId)
        }
        return equalizer
    }

    private fun setBandLevelSafely(eq: Equalizer, band: Int, requested: Int) {
        val range = eq.bandLevelRange
        val level = requested.coerceIn(range[0].toInt(), range[1].toInt())
        eq.setBandLevel(band.toShort(), level.toShort())
    }


    override fun onTaskRemoved(rootIntent: Intent?) {
        // Closing the app from Recents is an explicit exit: stop playback and
        // terminate the media session so Android removes its notification.
        try {
            player.pause()
            player.clearMediaItems()
            player.stop()
        } catch (_: Exception) { }
        // Explicitly release the session so Media3 removes its system media card.
        try {
            mediaSession?.release()
        } catch (_: Exception) { }
        mediaSession = null
        // Media3 normally owns the foreground media notification. On some
        // Android 11 / MIUI builds the system card can survive session release,
        // so explicitly remove the service's foreground notification as well.
        try {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } catch (_: Exception) { }
        stopSelf()
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        sleepRunnable?.let { sleepHandler.removeCallbacks(it) }
        sleepRunnable = null
        equalizer?.release()
        equalizer = null
        player.release()
        currentAudioSessionId = 0
        mediaSession?.release()
        mediaSession = null
        try {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } catch (_: Exception) { }
        super.onDestroy()
    }
}
