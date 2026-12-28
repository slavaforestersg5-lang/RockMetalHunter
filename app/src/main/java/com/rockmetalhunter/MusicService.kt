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
import kotlin.math.roundToInt

class MusicService : MediaSessionService() {
    private var mediaSession: MediaSession? = null
    private lateinit var player: ExoPlayer
    private var equalizer: Equalizer? = null
    private var playerReleased = false

    companion object {
        @Volatile var currentAudioSessionId: Int = 0
        const val ACTION_EQ_PRESET = "com.rockmetalhunter.EQ_PRESET"
        const val ACTION_EQ_BAND = "com.rockmetalhunter.EQ_BAND"
        const val ACTION_EQ_DISABLE = "com.rockmetalhunter.EQ_DISABLE"
        const val ACTION_EQ_CUSTOM = "com.rockmetalhunter.EQ_CUSTOM"
        const val ACTION_SLEEP_TIMER = "com.rockmetalhunter.SLEEP_TIMER"
        const val ACTION_SLEEP_CANCEL = "com.rockmetalhunter.SLEEP_CANCEL"
        const val ACTION_CLOSE_PLAYER = "com.rockmetalhunter.CLOSE_PLAYER"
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
        if (intent?.action == ACTION_CLOSE_PLAYER) {
            closePlayerSession(startId)
            return START_NOT_STICKY
        }
        try {
            when (intent?.action) {
                ACTION_EQ_PRESET -> {
                    val eq = getOrCreateEqualizer()
                    val preset = intent.getIntExtra("preset", 0)
                    val levels = when (preset) {
                        0 -> intArrayOf(500, 400, 100, -100, 300, 500, 600)
                        1 -> intArrayOf(700, 500, 100, -200, 400, 700, 800)
                        2 -> intArrayOf(1000, 800, 400, 100, -100, -200, -300)
                        3 -> intArrayOf(-300, -100, 100, 500, 600, 400, 100)
                        4 -> intArrayOf(-300, -100, 100, 300, 500, 700, 900)
                        5 -> intArrayOf(0, 0, 0, 0, 0, 0, 0)
                        6 -> intArrayOf(500, 300, -100, -100, 200, 400, 500)
                        7 -> intArrayOf(800, 500, -200, -300, 400, 700, 600)
                        8 -> intArrayOf(900, 600, -300, -200, 500, 800, 700)
                        else -> intArrayOf(600, 400, 100, 200, 500, 600, 700)
                    }
                    if (eq != null) {
                        applySevenBandLevels(eq, levels)
                        eq.enabled = true
                    }
                }
                ACTION_EQ_BAND -> {
                    val eq = getOrCreateEqualizer()
                    val band = intent.getIntExtra("band", -1)
                    val level = intent.getIntExtra("level", 0)
                    if (eq != null && band in 0..6) {
                        val effectBand = ((band * (eq.numberOfBands.toInt() - 1)) / 6f).roundToInt()
                            .coerceIn(0, eq.numberOfBands.toInt() - 1)
                        setBandLevelSafely(eq, effectBand, level)
                        eq.enabled = true
                    }
                }
                ACTION_EQ_CUSTOM -> {
                    val eq = getOrCreateEqualizer()
                    val levels = intent.getIntArrayExtra("levels")
                    if (eq != null && levels != null) {
                        applySevenBandLevels(eq, levels)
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

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    private fun closePlayerSession(startId: Int) {
        // A full app close is different from minimizing: remove the active session
        // so Android 11/Xiaomi no longer pins its media card in the notification shade.
        // Do not keep an idle-player media card after an explicit app close.
        // Media3's default mode intentionally keeps a card after STOP/ERROR.
        try {
            setShowNotificationForIdlePlayer(
                MediaSessionService.SHOW_NOTIFICATION_FOR_IDLE_PLAYER_NEVER
            )
        } catch (_: Exception) { }
        try { player.pause() } catch (_: Exception) { }
        try { player.clearMediaItems() } catch (_: Exception) { }
        try { player.stop() } catch (_: Exception) { }
        // Ask Media3's own notification manager to cancel its notification and
        // leave foreground mode (stopForeground alone does not clear its cached card).
        try { triggerNotificationUpdate() } catch (_: Exception) { }
        try { pauseAllPlayersAndStopSelf() } catch (_: Exception) { stopSelf(startId) }
        try { mediaSession?.release() } catch (_: Exception) { }
        mediaSession = null
        try { equalizer?.release() } catch (_: Exception) { }
        equalizer = null
        if (!playerReleased) {
            try { player.release() } catch (_: Exception) { }
            playerReleased = true
            currentAudioSessionId = 0
        }
    }

    private fun getOrCreateEqualizer(): Equalizer? {
        if (equalizer == null) {
            val sessionId = player.audioSessionId
            if (sessionId == 0) return null
            equalizer = Equalizer(0, sessionId)
        }
        return equalizer
    }

    private fun applySevenBandLevels(eq: Equalizer, levels: IntArray) {
        val nativeBands = eq.numberOfBands.toInt()
        if (nativeBands <= 0 || levels.isEmpty()) return
        val sums = IntArray(nativeBands)
        val counts = IntArray(nativeBands)
        levels.forEachIndexed { uiBand, level ->
            val target = if (levels.size <= 1) 0 else
                ((uiBand * (nativeBands - 1)) / (levels.size - 1f)).roundToInt().coerceIn(0, nativeBands - 1)
            sums[target] += level
            counts[target]++
        }
        for (band in 0 until nativeBands) {
            if (counts[band] > 0) setBandLevelSafely(eq, band, sums[band] / counts[band])
        }
    }

    private fun setBandLevelSafely(eq: Equalizer, band: Int, requested: Int) {
        val range = eq.bandLevelRange
        val level = requested.coerceIn(range[0].toInt(), range[1].toInt())
        eq.setBandLevel(band.toShort(), level.toShort())
    }


    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    override fun onTaskRemoved(rootIntent: Intent?) {
        // The Activity releases its MediaController in onStop before this callback.
        // Let Media3 stop its foreground notification and service through its
        // supported lifecycle API; onDestroy then releases the session and player.
        try {
            player.pause()
            player.clearMediaItems()
            player.stop()
        } catch (_: Exception) { }
        // Explicitly tear down the session and foreground notification when the
        // task is swiped away. The Activity may still be bound at this point.
        try {
            mediaSession?.release()
        } catch (_: Exception) { }
        mediaSession = null
        try {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } catch (_: Exception) { }
        stopSelf()
    }

    override fun onDestroy() {
        sleepRunnable?.let { sleepHandler.removeCallbacks(it) }
        sleepRunnable = null
        equalizer?.release()
        equalizer = null
        if (!playerReleased) {
            player.release()
            playerReleased = true
        }
        currentAudioSessionId = 0
        mediaSession?.release()
        mediaSession = null
        try {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } catch (_: Exception) { }
        super.onDestroy()
    }
}
