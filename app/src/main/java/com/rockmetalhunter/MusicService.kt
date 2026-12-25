package com.rockmetalhunter

import android.content.Intent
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
        const val ACTION_EQ_PRESET = "com.rockmetalhunter.EQ_PRESET"
        const val ACTION_EQ_BAND = "com.rockmetalhunter.EQ_BAND"
        const val ACTION_EQ_DISABLE = "com.rockmetalhunter.EQ_DISABLE"
    }

    override fun onCreate() {
        super.onCreate()
        player = ExoPlayer.Builder(this).build().apply {
            setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(), true)
            setHandleAudioBecomingNoisy(true)
        }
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
                ACTION_EQ_DISABLE -> equalizer?.enabled = false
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


    override fun onDestroy() {
        equalizer?.release()
        equalizer = null
        mediaSession?.run { player.release(); release() }
        mediaSession = null
        super.onDestroy()
    }
}
