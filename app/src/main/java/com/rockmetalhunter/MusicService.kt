package com.rockmetalhunter

import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.google.common.util.concurrent.ListenableFuture
import androidx.media3.session.CacheBitmapLoader
import androidx.media3.datasource.DataSourceBitmapLoader
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.BitmapLoader
import android.net.Uri
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong
import android.media.audiofx.Equalizer
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import android.content.Context
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import kotlin.math.roundToInt

class MusicService : MediaSessionService() {
    private var mediaSession: MediaSession? = null
    private lateinit var player: ExoPlayer
    private var equalizer: Equalizer? = null
    private val monoMixProcessor = MonoMixAudioProcessor()
    @Volatile private var isClosing = false
    private var playerReleased = false
    private val artworkExecutor = Executors.newSingleThreadExecutor()
    private val artworkRequestId = AtomicLong(0L)

    companion object {
        @Volatile var currentAudioSessionId: Int = 0
        const val ACTION_EQ_PRESET = "com.rockmetalhunter.EQ_PRESET"
        const val ACTION_EQ_BAND = "com.rockmetalhunter.EQ_BAND"
        const val ACTION_EQ_DISABLE = "com.rockmetalhunter.EQ_DISABLE"
        const val ACTION_EQ_CUSTOM = "com.rockmetalhunter.EQ_CUSTOM"
        const val ACTION_MONO_OUTPUT = "com.rockmetalhunter.MONO_OUTPUT"
        const val ACTION_SLEEP_TIMER = "com.rockmetalhunter.SLEEP_TIMER"
        const val ACTION_SLEEP_CANCEL = "com.rockmetalhunter.SLEEP_CANCEL"
        const val ACTION_CLOSE_APP = "com.rockmetalhunter.CLOSE_APP"
        const val ACTION_UPDATE_ARTWORK = "com.rockmetalhunter.UPDATE_ARTWORK"
    }

    private val sleepHandler = Handler(Looper.getMainLooper())
    private var sleepRunnable: Runnable? = null

    override fun onCreate() {
        super.onCreate()
        monoMixProcessor.mode = getSharedPreferences("rockmetal", MODE_PRIVATE)
            .getInt("eq_mono_output_mode", 0).coerceIn(0, 2)
        val renderersFactory = object : DefaultRenderersFactory(this) {
            @OptIn(UnstableApi::class)
            override fun buildAudioSink(
                context: Context,
                enableFloatOutput: Boolean,
                enableAudioOutputPlaybackParams: Boolean
            ): AudioSink {
                return DefaultAudioSink.Builder(context)
                    .setAudioProcessors(arrayOf(monoMixProcessor))
                    .setEnableFloatOutput(enableFloatOutput)
                    .setEnableAudioTrackPlaybackParams(enableAudioOutputPlaybackParams)
                    .build()
            }
        }
        player = ExoPlayer.Builder(this, renderersFactory).build().apply {
            setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(), true)
            setHandleAudioBecomingNoisy(true)
        }
        currentAudioSessionId = player.audioSessionId
        mediaSession = MediaSession.Builder(this, player)
            .setBitmapLoader(createArtworkBitmapLoader())
            .build()
        // Lock-screen controls can change tracks while MainActivity is stopped and
        // its MediaController is disconnected. Resolve the next item's artwork here,
        // in the service that owns the active MediaSession.
        player.addListener(object : androidx.media3.common.Player.Listener {
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                loadArtworkForCurrentItem(mediaItem)
            }

            // ExoPlayer can enter IDLE after a playback failure while retaining
            // playWhenReady=true. Media3 then exposes a pause action on Android's
            // lock-screen card even though audio is no longer playing. Clear the
            // play intent so the MediaSession publishes the correct Play action.
            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                player.playWhenReady = false
                player.pause()
            }

            // Also normalize an unexpected IDLE transition with a pending play
            // request. Do not interfere with BUFFERING: network streams may need
            // time to start and should retain their play intent.
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == androidx.media3.common.Player.STATE_IDLE &&
                    player.playWhenReady && player.currentMediaItem != null) {
                    player.playWhenReady = false
                    player.pause()
                }
            }
        })
        loadArtworkForCurrentItem(player.currentMediaItem)
    }


    private fun loadArtworkForCurrentItem(mediaItem: MediaItem?) {
        // Invalidate the previous track's pending artwork request on EVERY
        // transition, including items that have no artwork URI yet. Otherwise a
        // slow download for the previous song can finish after the transition and
        // publish its cover to Android's lock screen / notification.
        val requestId = artworkRequestId.incrementAndGet()
        val item = mediaItem ?: return
        val mediaId = item.mediaId
        val uri = item.mediaMetadata.artworkUri ?: return
        val imageUrl = uri.toString()
        if (mediaId.isBlank() || !(imageUrl.startsWith("https://") || imageUrl.startsWith("http://"))) return
        artworkExecutor.execute {
            var connection: HttpURLConnection? = null
            try {
                connection = (URL(imageUrl).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 6000
                    readTimeout = 7000
                    instanceFollowRedirects = true
                    useCaches = true
                    setRequestProperty("Accept", "image/*")
                }
                val bytes = connection.inputStream.use { input ->
                    val output = ByteArrayOutputStream()
                    val buffer = ByteArray(8192)
                    var total = 0
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        total += count
                        if (total > 12 * 1024 * 1024) throw java.io.IOException("Artwork response too large")
                        output.write(buffer, 0, count)
                    }
                    output.toByteArray()
                }
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@execute
                Handler(Looper.getMainLooper()).post {
                    val current = player.currentMediaItem
                    if (!isClosing && artworkRequestId.get() == requestId &&
                        current != null && current.mediaId == mediaId &&
                        current.mediaMetadata.artworkUri?.toString() == imageUrl) {
                        val updatedMetadata = current.mediaMetadata.buildUpon()
                            .setArtworkUri(uri)
                            .setArtworkData(bytes, MediaMetadata.PICTURE_TYPE_FRONT_COVER)
                            .build()
                        val index = player.currentMediaItemIndex
                        if (index >= 0) {
                            player.replaceMediaItem(index, current.buildUpon().setMediaMetadata(updatedMetadata).build())
                        }
                    }
                }
            } catch (_: Exception) {
                // A missing remote cover must never interrupt audio playback.
            } finally {
                connection?.disconnect()
            }
        }
    }


    @OptIn(UnstableApi::class)
    private fun createArtworkBitmapLoader(): BitmapLoader {
        val source = DataSourceBitmapLoader(this)
        // On Android 11, Media3 bridges the session metadata to the legacy
        // platform MediaSession. Prefer the current item's artworkUri over
        // embedded artworkData, which can belong to a previous/stale source.
        val uriFirstLoader = object : BitmapLoader {
            override fun supportsMimeType(mimeType: String): Boolean =
                source.supportsMimeType(mimeType)

            override fun decodeBitmap(data: ByteArray): ListenableFuture<Bitmap> =
                source.decodeBitmap(data)

            override fun loadBitmap(uri: Uri): ListenableFuture<Bitmap> =
                source.loadBitmap(uri)

            override fun loadBitmapFromMetadata(metadata: MediaMetadata): ListenableFuture<Bitmap>? {
                // Prefer the bytes belonging to the current MediaItem. Android 11
                // SystemUI can retain a previously decoded bitmap for a reused
                // artwork URI; decoding artworkData avoids showing that stale cover.
                val artworkData = metadata.artworkData
                return if (artworkData != null && artworkData.isNotEmpty()) {
                    source.decodeBitmap(artworkData)
                } else {
                    metadata.artworkUri?.let { source.loadBitmap(it) }
                }
            }
        }
        // Do not wrap this loader in CacheBitmapLoader. That cache is keyed around
        // artwork requests and can return a bitmap decoded for the previous item when
        // Android 11 SystemUI rapidly requests metadata during a track transition.
        // Each MediaMetadata instance already carries the authoritative artworkData
        // for its item; decode it directly so the lock-screen never reuses a stale cover.
        return uriFirstLoader
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = mediaSession

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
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
                ACTION_MONO_OUTPUT -> {
                    monoMixProcessor.mode = intent.getIntExtra("mode", 0).coerceIn(0, 2)
                }
                ACTION_UPDATE_ARTWORK -> {
                    // The service owns the ExoPlayer and MediaSession. Update the
                    // actual session player here rather than relying on a remote
                    // MediaController command, which may not be permitted on all
                    // Android 11 controller configurations.
                    val requestedMediaId = intent.getStringExtra("media_id").orEmpty()
                    val requestedMediaUri = intent.getStringExtra("media_uri").orEmpty()
                    val imageUrl = intent.getStringExtra("artwork_url").orEmpty()
                    val artworkBytes = intent.getByteArrayExtra("artwork_bytes")
                    val index = player.currentMediaItemIndex
                    val current = player.currentMediaItem
                    val currentMediaUri = current?.localConfiguration?.uri?.toString().orEmpty()
                    if (!isClosing && current != null && index >= 0 &&
                        requestedMediaId.isNotBlank() && current.mediaId == requestedMediaId &&
                        requestedMediaUri.isNotBlank() && currentMediaUri == requestedMediaUri &&
                        imageUrl.isNotBlank() && artworkBytes != null && artworkBytes.isNotEmpty()) {
                        // A UI artwork update is authoritative for this media item.
                        // Invalidate any slower URI download started by the transition
                        // listener so it cannot overwrite these newer bytes afterward.
                        artworkRequestId.incrementAndGet()
                        val metadata = current.mediaMetadata.buildUpon()
                            .setArtworkUri(android.net.Uri.parse(imageUrl))
                            .setArtworkData(artworkBytes, androidx.media3.common.MediaMetadata.PICTURE_TYPE_FRONT_COVER)
                            .build()
                        player.replaceMediaItem(index, current.buildUpon().setMediaMetadata(metadata).build())
                    }
                }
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
                ACTION_CLOSE_APP -> {
                    closePlaybackAndService()
                    return START_NOT_STICKY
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


    private fun removeMediaNotification() {
        // Media3 can post the paused-session card with NotificationManager.notify()
        // after moving the service out of the foreground. stopForeground() alone
        // does not cancel that notification, so explicitly cancel Media3's default ID.
        try {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } catch (_: Exception) { }
        try {
            val notificationManager = getSystemService(android.app.NotificationManager::class.java)
            // Cancel every notification owned by this app, not only Media3's
            // default ID. Some Android 11 SystemUI builds retain a paused
            // MediaStyle card under a reassigned notification ID.
            notificationManager?.cancelAll()
            notificationManager?.cancel(DefaultMediaNotificationProvider.DEFAULT_NOTIFICATION_ID)
        } catch (_: Exception) { }
    }

    private fun closePlaybackAndService() {
        if (isClosing) return
        isClosing = true

        // Cancel any pending sleep callback; full close must not depend on a timer.
        sleepRunnable?.let { sleepHandler.removeCallbacks(it) }
        sleepRunnable = null

        // First make the media session inactive and remove its current item.
        try {
            player.playWhenReady = false
            player.pause()
            player.clearMediaItems()
            player.stop()
        } catch (_: Exception) { }

        try {
            mediaSession?.release()
        } catch (_: Exception) { }
        mediaSession = null

        // Release the player now rather than waiting for the Activity's controller
        // binding to disappear. This prevents Android from retaining an active
        // playback session after the task has been dismissed.
        try {
            equalizer?.release()
        } catch (_: Exception) { }
        equalizer = null
        try {
            player.release()
            playerReleased = true
        } catch (_: Exception) { }

        currentAudioSessionId = 0
        removeMediaNotification()
        stopSelf()
        // Media3/SystemUI can repost a paused-session notification while the
        // controller disconnects. Repeat cancellation after service teardown starts.
        sleepHandler.postDelayed({ removeMediaNotification() }, 300)
        sleepHandler.postDelayed({ removeMediaNotification() }, 1200)
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Let MediaSessionService run its own task-removal handling first. In the
        // paused state it performs the framework's standard player/session shutdown.
        // Then force the app's full cleanup so active playback is also terminated.
        try { super.onTaskRemoved(rootIntent) } catch (_: Exception) { }
        closePlaybackAndService()
    }

    override fun onDestroy() {
        sleepRunnable?.let { sleepHandler.removeCallbacks(it) }
        sleepRunnable = null
        // Release the session before its player so Android no longer sees an
        // active media session while the service is being destroyed with its task.
        try {
            mediaSession?.release()
        } catch (_: Exception) { }
        mediaSession = null
        try {
            equalizer?.release()
        } catch (_: Exception) { }
        equalizer = null
        if (!playerReleased) {
            try { player.release() } catch (_: Exception) { }
            playerReleased = true
        }
        currentAudioSessionId = 0
        artworkRequestId.incrementAndGet()
        artworkExecutor.shutdownNow()
        // Also cancel the non-foreground notification used for paused playback.
        removeMediaNotification()
        super.onDestroy()
    }
}
