package com.rockmetalhunter

import android.Manifest
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.graphics.BitmapFactory
import android.graphics.Color
import android.util.LruCache
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.provider.OpenableColumns
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*
import android.app.AlertDialog
import android.app.Dialog
import androidx.appcompat.app.AppCompatActivity
import androidx.documentfile.provider.DocumentFile
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URLEncoder
import java.net.URL
import java.text.Normalizer
import java.util.LinkedHashMap
import java.util.concurrent.Executors
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

private data class Track(val id: String, val name: String, val artist: String, val preview: String, val artwork: String, val album: String = "", val source: String = "Локальна музика")


private data class RadioStation(val name: String, val country: String, val genre: String, val streamUrl: String)

private data class PlayerSkin(
    val name: String, val background: Int, val panelTop: Int, val panelBottom: Int,
    val accent: Int, val secondary: Int, val button: Int, val border: Int,
    val text: Int, val muted: Int
)

@OptIn(UnstableApi::class)
class MainActivity : AppCompatActivity() {
    private val skins = listOf(
        PlayerSkin("Metal Inferno", 0xFF120907.toInt(), 0xFF54200F.toInt(), 0xFF160A08.toInt(), 0xFFFF6333.toInt(), 0xFFFFB04A.toInt(), 0xFF32150F.toInt(), 0xFFB94A27.toInt(), 0xFFFFF1E8.toInt(), 0xFFD2A99A.toInt()),
        PlayerSkin("Cyber Neon", 0xFF070B18.toInt(), 0xFF172C52.toInt(), 0xFF080D20.toInt(), 0xFF39E7FF.toInt(), 0xFFB45CFF.toInt(), 0xFF14233D.toInt(), 0xFF397CBA.toInt(), 0xFFF1F7FF.toInt(), 0xFFA4B8D5.toInt()),
        PlayerSkin("Black Steel", 0xFF090B0E.toInt(), 0xFF252B32.toInt(), 0xFF0B0D10.toInt(), 0xFFC5D0DA.toInt(), 0xFF7F929F.toInt(), 0xFF20262C.toInt(), 0xFF687782.toInt(), 0xFFF0F3F5.toInt(), 0xFFAAB3BA.toInt()),
        PlayerSkin("Dark Gothic", 0xFF100A16.toInt(), 0xFF35203F.toInt(), 0xFF100A18.toInt(), 0xFFD5A5FF.toInt(), 0xFF9D79C5.toInt(), 0xFF281B32.toInt(), 0xFF76558C.toInt(), 0xFFF7EEFF.toInt(), 0xFFC0ADC9.toInt()),
        PlayerSkin("Aurora", 0xFF080D18.toInt(), 0xFF1B3044.toInt(), 0xFF090F1B.toInt(), 0xFF83E9F2.toInt(), 0xFF9C8CFF.toInt(), 0xFF142638.toInt(), 0xFF4A91A5.toInt(), 0xFFF7F3F2.toInt(), 0xFF9CB9CA.toInt())
    )
    private var selectedSkin = 4
    private lateinit var mainPage: LinearLayout
    private lateinit var resultsPage: LinearLayout
    private lateinit var playerPanel: LinearLayout
    private var playerPanelBackground: GradientDrawable? = null
    private lateinit var appTitle: TextView
    private lateinit var skinButton: Button
    private var navigationDrawer: View? = null
    private var navigationScrim: View? = null
    private var radioDrawer: LinearLayout? = null
    private var radioStations: List<RadioStation> = emptyList()
    private var currentRadioStationIndex: Int = -1

    private var uiScale = 1f
    private val genres = listOf("Hard Rock", "Heavy Metal", "Death Metal", "Black Metal", "Power Metal", "Nu Metal", "Metalcore", "Alternative Rock")
    private val genreLabels = mapOf("Hard Rock" to "Хард-рок", "Heavy Metal" to "Хеві-метал", "Death Metal" to "Дез-метал", "Black Metal" to "Блек-метал", "Power Metal" to "Павер-метал", "Nu Metal" to "Ню-метал", "Metalcore" to "Металкор", "Alternative Rock" to "Альтернативний рок")
    private val executor = Executors.newSingleThreadExecutor()
    private val thumbnailExecutor = ThreadPoolExecutor(2, 2, 0L, TimeUnit.MILLISECONDS, ArrayBlockingQueue<Runnable>(48), ThreadPoolExecutor.DiscardOldestPolicy())
    private lateinit var results: LinearLayout
    private lateinit var horizontalPages: HorizontalScrollView
    private lateinit var status: TextView
    private lateinit var favoritesButton: Button
    private lateinit var favoriteStarButton: View
    private var favoriteStarProgress = 0f
    private lateinit var searchInput: EditText
    private lateinit var nowPlaying: TextView
    private lateinit var playPauseButton: Button
    private lateinit var shuffleButton: Button
    private lateinit var repeatButton: Button
    private lateinit var coverImage: ImageView
    @OptIn(UnstableApi::class) private lateinit var embeddedVideoView: EmbeddedVideoView
    private lateinit var coverViewport: FrameLayout
    private var coverExpandedHeightPx: Int = 0
    private var coverHeightAnimator: android.animation.ValueAnimator? = null
    private lateinit var coverRow: LinearLayout
    private lateinit var extraInfoPanel: LinearLayout
    private lateinit var extraInfoText: TextView
    private lateinit var translateLyricsButton: Button
    private var activeTrack: Track? = null
    // Last Media3 item reflected in the UI; the ticker also checks this to recover missed transitions.
    private var displayedMediaId: String = ""
    private var extraInfoMode: String = ""
    private var lyricsOriginal: String = ""
    private var artistInfoOriginal: String = ""
    private var lyricsSynced: List<Pair<Long, String>> = emptyList()
    private var lyricsDisplaySynced: List<Pair<Long, String>> = emptyList()
    private var karaokeActiveIndex: Int = -1
    private var karaokeLastScrollIndex: Int = -1
    private var lyricsTrackKey: String = ""
    private var infoRequestId: Long = 0L
    private lateinit var playerTrackTitle: TextView
    private lateinit var playerArtist: TextView
    private lateinit var audioInfoTicker: TextView
    private lateinit var progressBar: SeekBar
    private var playbackTimeRow: LinearLayout? = null
    private lateinit var infoLyricsRow: LinearLayout
    private lateinit var timeLabel: TextView
    private lateinit var endTimeLabel: TextView
    private lateinit var auroraVisualizer: AuroraVisualizerView
    private val progressHandler = Handler(Looper.getMainLooper())
    private fun refreshAuroraVisualizer() {
        if (!::auroraVisualizer.isInitialized || isDestroyed) return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            val sessionId = MusicService.currentAudioSessionId
            if (sessionId > 0) auroraVisualizer.attachToAudioSession(sessionId)
        }
        auroraVisualizer.setPlaying(controller?.isPlaying == true)
    }
    private var progressTask: Runnable? = null
    private var userSeeking = false
    private var coverGestureVolumeRemainder = 0f
    private var coverRequestId = 0L
    private var lastPlaybackSaveAt = 0L
    // Bounded decoded-artwork cache shared by the player and list thumbnails.
    private val coverMemoryCache = object : LruCache<String, android.graphics.Bitmap>(4 * 1024 * 1024) {
        override fun sizeOf(key: String, value: android.graphics.Bitmap): Int = value.byteCount
    }
    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var controller: MediaController? = null
    private var selectedGenre = "Heavy Metal"
    private var showingFavorites = false
    private var showingHistory = false
    private var currentTracks = emptyList<Track>()
    // Prevent a pending network search from replacing the active library page.
    private var contentRequestId = 0L
    private var playbackQueue = emptyList<Track>()
    // IDs added manually; these tracks are placed immediately after the current track.
    private val pendingQueueIds = ArrayList<String>()
    private val favorites = LinkedHashMap<String, Track>()
    private val history = LinkedHashMap<String, Track>()
    private val localLibrary = LinkedHashMap<String, Track>()
    // Local audio tags are refreshed lazily; never scan every file on the startup UI thread.
    private var localLibraryMetadataRefreshStarted = false
    private val AUDIO_PICK_REQUEST = 4102
    private val VIDEO_PICK_REQUEST = 4107
    private val FOLDER_PICK_REQUEST = 4106
    private val STEM_SEPARATION_REQUEST = 4103
    private val TRACK_ARTWORK_PICK_REQUEST = 4104
    private val MP3_EXPORT_REQUEST = 4105
    private var pendingArtworkTrackId: String = ""
    private data class PendingMp3Export(val source: Uri, val title: String, val artist: String, val album: String, val year: String, val externalId: String, val artwork: Uri?, val suggestedName: String)
    private var pendingMp3Export: PendingMp3Export? = null
    private var resumePlaybackAfterStem = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val density = resources.displayMetrics.density
        val screenWidthDp = resources.displayMetrics.widthPixels / density
        val screenHeightDp = resources.configuration.screenHeightDp.toFloat()
        // Scale the complete player layout to the available phone viewport.
        uiScale = minOf(screenWidthDp / 393f, screenHeightDp / 850f).coerceIn(0.68f, 1.0f)
        selectedSkin = getSharedPreferences("rockmetal", MODE_PRIVATE).getInt("player_skin", 4).coerceIn(0, skins.lastIndex)
        loadFavorites()
        loadHistory()
        loadLocalLibrary()
        mainPage = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(6), dp(14), dp(6)); setBackgroundColor(0xFF080D18.toInt()) }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        skinButton = Button(this).apply {
            text = "☰"
            textSize = 23f
            isAllCaps = false
            minWidth = dp(44)
            minHeight = dp(42)
            setPadding(0, 0, 0, 0)
            background = roundedBackground(0xFF142638.toInt(), 0xFF4A91A5.toInt())
            setOnClickListener { toggleNavigationDrawer() }
            contentDescription = "Відкрити меню"
        }
        appTitle = TextView(this).apply {
            text = "ROCK  METAL HUNTER"
            textSize = 18f
            typeface = android.graphics.Typeface.create("sans-serif-black", android.graphics.Typeface.BOLD)
            setTextColor(0xFF83E9F2.toInt())
            gravity = Gravity.CENTER
            setPadding(0, dp(2), 0, dp(4))
        }
        header.addView(appTitle, LinearLayout.LayoutParams(0, -2, 1f))
        mainPage.addView(header)
        status = TextView(this).apply { text = ""; visibility = View.GONE; setTextColor(0xFF9CB6C8.toInt()); textSize = 11f; maxLines = 1; setPadding(0, 0, 0, dp(2)) }
        val searchRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        searchRow.addView(skinButton, LinearLayout.LayoutParams(dp(44), dp(42)).apply { rightMargin = dp(6) })
        searchInput = EditText(this).apply {
            hint = "Назва гурту або пісні"
            setHintTextColor(0xFFAAAAAA.toInt())
            setTextColor(0xFFFFFFFF.toInt())
            setSingleLine(true)
            inputType = android.text.InputType.TYPE_CLASS_TEXT
            setPadding(dp(10), 0, dp(10), 0)
            minHeight = dp(42)
            background = roundedBackground(0xFF111D2B.toInt(), 0xFF31566D.toInt())
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH) {
                    showingFavorites = false
                    showingHistory = false
                    val query = text.toString().trim().ifBlank { selectedGenre }
                    // Switch to the results page immediately when Search is pressed,
                    // without waiting for the network requests to finish.
                    (getSystemService(Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager)
                        .hideSoftInputFromWindow(windowToken, 0)
                    horizontalPages.post {
                        horizontalPages.smoothScrollTo(horizontalPages.width, 0)
                    }
                    search(query, autoNavigate = false)
                    true
                } else false
            }
        }
        val searchButton = object : View(this) {
            private val iconPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                color = 0xFFEAF7FF.toInt()
                style = android.graphics.Paint.Style.STROKE
                strokeWidth = dp(2).toFloat()
                strokeCap = android.graphics.Paint.Cap.ROUND
                strokeJoin = android.graphics.Paint.Join.ROUND
            }

            override fun onDraw(canvas: android.graphics.Canvas) {
                super.onDraw(canvas)
                val cx = width / 2f
                val cy = height / 2f
                val radius = dp(6).toFloat()
                canvas.drawCircle(cx - dp(2), cy - dp(2), radius, iconPaint)
                canvas.drawLine(
                    cx + dp(2),
                    cy + dp(2),
                    cx + dp(8),
                    cy + dp(8),
                    iconPaint
                )
            }
        }.apply {
            contentDescription = "Шукати"
            background = roundedBackground(0xFF142638.toInt(), 0xFF4A91A5.toInt())
            isClickable = true
            isFocusable = true
            setOnClickListener {
                showingFavorites = false
                showingHistory = false
                val query = searchInput.text.toString().trim().ifBlank { selectedGenre }
                search(query)
            }
        }
        searchRow.addView(searchButton, LinearLayout.LayoutParams(dp(42), dp(42)).apply { leftMargin = dp(5); rightMargin = dp(5) })
        searchRow.addView(searchInput, LinearLayout.LayoutParams(0, dp(42), 1f))
        favoriteStarButton = object : View(this) {
            private val outline = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                color = 0xFFEAF7FF.toInt()
                style = android.graphics.Paint.Style.STROKE
                strokeWidth = dp(2).toFloat()
                strokeJoin = android.graphics.Paint.Join.ROUND
                strokeCap = android.graphics.Paint.Cap.ROUND
            }
            private val fill = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                color = 0xFFFFD54A.toInt()
                style = android.graphics.Paint.Style.FILL
            }
            override fun onDraw(canvas: android.graphics.Canvas) {
                super.onDraw(canvas)
                val cx = width / 2f
                val cy = height / 2f
                val outer = dp(13).toFloat()
                val inner = outer * 0.46f
                val path = android.graphics.Path()
                for (i in 0 until 10) {
                    val radius = if (i % 2 == 0) outer else inner
                    val angle = Math.PI * i / 5.0 - Math.PI / 2.0
                    val x = cx + (kotlin.math.cos(angle) * radius).toFloat()
                    val y = cy + (kotlin.math.sin(angle) * radius).toFloat()
                    if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                path.close()
                if (favoriteStarProgress > 0f) {
                    fill.alpha = (favoriteStarProgress * 255f).toInt().coerceIn(0, 255)
                    canvas.drawPath(path, fill)
                }
                canvas.drawPath(path, outline)
            }
        }.apply {
            contentDescription = "Додати поточний трек до обраного"
            background = roundedBackground(0xFF142638.toInt(), 0xFF4A91A5.toInt())
            isClickable = true
            isFocusable = true
            setOnClickListener { toggleActiveFavorite() }
        }
        searchRow.addView(favoriteStarButton, LinearLayout.LayoutParams(dp(42), dp(42)).apply { leftMargin = dp(5); rightMargin = dp(5) })
        val shazamButton = Button(this).apply {
            text = "S"
            textSize = 23f
            typeface = android.graphics.Typeface.create("sans-serif-black", android.graphics.Typeface.BOLD)
            isAllCaps = false
            minWidth = 0
            minHeight = 0
            setPadding(0, 0, 0, 0)
            setTextColor(0xFF07121D.toInt())
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0xFF20D5E8.toInt())
                setStroke(dp(1), 0xFF9CF7FF.toInt())
            }
            contentDescription = "Розпізнати музику через Shazam"
            setOnClickListener { launchShazam() }
        }
        searchRow.addView(shazamButton, LinearLayout.LayoutParams(dp(42), dp(42)).apply { leftMargin = dp(5) })
        mainPage.addView(searchRow)
        refreshFavoriteStar(animate = false)
        favoritesButton = Button(this).apply {
            text = "★ ОБРАНЕ (" + favorites.size + ")"
            textSize = 14f
            isAllCaps = false
            minHeight = dp(48)
            setOnClickListener { openFavoritesFromDrawer() }
        }
        nowPlaying = TextView(this).apply {
            text = "Зараз грає: нічого не вибрано"
            setTextColor(0xFF8DECF0.toInt()); textSize = 11f; maxLines = 1; setPadding(dp(3), dp(4), dp(3), dp(2))
        }
        playerPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(0, dp(8), 0, dp(8))
            clipChildren = true
            clipToPadding = true
            clipToOutline = true
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(0xFF1B3044.toInt(), 0xFF101C2D.toInt(), 0xFF090F1B.toInt())).apply {
                cornerRadius = dp(30).toFloat()
                setStroke(dp(1), 0xFF4A91A5.toInt())
            }
            elevation = dp(10).toFloat()
        }
        val playerEyebrow = TextView(this).apply {
            text = "●  ROCK & METAL PLAYER"
            textSize = 10f
            letterSpacing = 0.18f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(0xFF83E9F2.toInt())
            setPadding(0, 0, 0, dp(5))
        }
        playerPanel.addView(playerEyebrow)
        audioInfoTicker = TextView(this).apply {
            text = "Виконавець • композиція • формат / бітрейт"
            textSize = 13f
            typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
            letterSpacing = 0.025f
            setTextColor(0xFF8DECF0.toInt())
            gravity = Gravity.CENTER_VERTICAL
            isSingleLine = true
            setHorizontallyScrolling(true)
            ellipsize = android.text.TextUtils.TruncateAt.MARQUEE
            marqueeRepeatLimit = -1
            isFocusable = true
            isFocusableInTouchMode = false
            isSelected = true
            includeFontPadding = false
            // Keep the moving text on a hardware layer to avoid frame drops
            // while the visualizer and player animations are updating.
            setLayerType(View.LAYER_TYPE_HARDWARE, null)
            setPadding(dp(8), dp(3), dp(8), dp(3))
        }
        playerPanel.addView(audioInfoTicker, LinearLayout.LayoutParams(-1, dp(30)))
        coverImage = ImageView(this).apply {
            // Keep the complete artwork proportional; unused side areas are transparent
            // so the player's themed background remains visible.
            setBackgroundColor(Color.TRANSPARENT)
            background = null
            clipToOutline = false
            scaleType = ImageView.ScaleType.FIT_CENTER
            adjustViewBounds = false
            elevation = 0f
            contentDescription = "Обкладинка альбому"
        }
        // Cover gestures: swipe vertically to change media volume, single tap to pause,
        // and double tap to resume playback.
        val coverGestureDetector = android.view.GestureDetector(this, object : android.view.GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: android.view.MotionEvent): Boolean = true

            override fun onScroll(
                e1: android.view.MotionEvent?,
                e2: android.view.MotionEvent,
                distanceX: Float,
                distanceY: Float
            ): Boolean {                coverGestureVolumeRemainder += distanceY
                val stepSize = dp(22).toFloat().coerceAtLeast(1f)
                val steps = (coverGestureVolumeRemainder / stepSize).toInt()
                if (steps != 0) {
                    val audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
                    val current = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
                    val maximum = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                    audioManager.setStreamVolume(
                        AudioManager.STREAM_MUSIC,
                        (current + steps).coerceIn(0, maximum),
                        0
                    )
                    coverGestureVolumeRemainder -= steps * stepSize
                }
                return true
            }

            override fun onSingleTapConfirmed(e: android.view.MotionEvent): Boolean {
                controller?.pause()
                return true
            }

            override fun onDoubleTap(e: android.view.MotionEvent): Boolean {
                controller?.play()
                return true
            }
        })
        coverImage.setOnTouchListener { _, event ->
            if (event.action == android.view.MotionEvent.ACTION_DOWN) coverGestureVolumeRemainder = 0f
            coverGestureDetector.onTouchEvent(event)
            true
        }
        val compactCoverHeight = (resources.configuration.screenHeightDp * 0.42f).toInt().coerceIn(210, 350)
        coverExpandedHeightPx = dp(compactCoverHeight)
        // A clipping viewport keeps every artwork bitmap inside the thin side guides.
        coverViewport = FrameLayout(this).apply {
            clipChildren = true
            clipToPadding = true
            setPadding(dp(1), 0, dp(1), 0)
        }
        coverViewport.addView(coverImage, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER))
        // Keep album artwork at its original full width and height.
        playerPanel.addView(coverViewport, LinearLayout.LayoutParams(-1, dp(compactCoverHeight)).apply {
            leftMargin = 0; rightMargin = 0; bottomMargin = dp(2)
        })
        extraInfoPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            background = roundedBackground(0xFF0D1926.toInt(), 0xFF31566D.toInt())
            setPadding(dp(9), dp(5), dp(9), dp(5))
        }
        val extraInfoHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val extraInfoHeading = TextView(this).apply {
            text = "ІНФОРМАЦІЯ"
            textSize = 11f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            setTextColor(0xFF83E9F2.toInt())
        }
        extraInfoHeader.addView(extraInfoHeading, LinearLayout.LayoutParams(0, dp(30), 1f))
        translateLyricsButton = Button(this).apply {
            text = "Перекласти"
            textSize = 10f
            isAllCaps = false
            minWidth = 0
            minHeight = dp(28)
            setPadding(dp(8), 0, dp(8), 0)
            background = roundedBackground(0xFF142638.toInt(), 0xFF4A91A5.toInt())
            setTextColor(0xFFEAFBFF.toInt())
            visibility = View.GONE
            setOnClickListener { chooseInfoTranslation() }
        }
        translateLyricsButton.text = "Українською"
        extraInfoHeader.addView(translateLyricsButton)
        val closeExtraInfoButton = Button(this).apply {
            text = "✕"
            textSize = 13f
            isAllCaps = false
            minWidth = dp(30)
            minHeight = dp(28)
            setPadding(dp(5), 0, dp(5), 0)
            background = roundedBackground(0xFF142638.toInt(), 0xFF4A91A5.toInt())
            setTextColor(0xFFEAFBFF.toInt())
            contentDescription = "Закрити інформаційну панель"
            setOnClickListener { hideExtraInfoPanel() }
        }
        extraInfoHeader.addView(closeExtraInfoButton)
        extraInfoPanel.addView(extraInfoHeader)
        extraInfoText = TextView(this).apply {
            text = ""
            textSize = 12f
            setTextColor(0xFFE1EDF5.toInt())
            setPadding(dp(3), dp(3), dp(3), dp(5))
            setTextIsSelectable(true)
            setLineSpacing(dp(2).toFloat(), 1.05f)
        }
        val extraInfoScroll = ScrollView(this).apply {
            isFillViewport = false
            isVerticalScrollBarEnabled = true
            addView(extraInfoText, ViewGroup.LayoutParams(-1, -2))
        }
        extraInfoPanel.addView(extraInfoScroll, LinearLayout.LayoutParams(-1, 0, 1f))
        playerPanel.addView(extraInfoPanel, LinearLayout.LayoutParams(-1, dp(0)).apply {
            leftMargin = dp(8); rightMargin = dp(8); bottomMargin = dp(3)
        })
        playerTrackTitle = TextView(this).apply {
            text = "Обери трек"
            textSize = 17f
            typeface = android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.BOLD)
            gravity = Gravity.CENTER
            maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.END
            setTextColor(0xFFF7F3F2.toInt())
            setPadding(dp(4), dp(3), dp(4), 0)
        }
        playerArtist = TextView(this).apply {
            text = "RockMetal Hunter"
            textSize = 11f
            gravity = Gravity.CENTER
            maxLines = 1
            setTextColor(0xFF9CB9CA.toInt())
            setPadding(0, 0, 0, dp(3))
        }
        auroraVisualizer = AuroraVisualizerView(this).apply { setPlaying(false) }
        auroraVisualizer.onBeatLevel = { level -> updatePlayerPulse(level) }
        playerPanel.addView(auroraVisualizer, LinearLayout.LayoutParams(-1, dp(58)).apply {
            leftMargin = dp(18); rightMargin = dp(18); topMargin = dp(2); bottomMargin = dp(2)
        })
        playerPanel.addView(playerTrackTitle)
        playerPanel.addView(playerArtist)
        timeLabel = TextView(this).apply {
            text = "0:00"
            textSize = 9f
            typeface = android.graphics.Typeface.MONOSPACE
            setTextColor(0xFF91A9BB.toInt())
            setPadding(dp(3), 0, dp(3), 0)
        }
        endTimeLabel = TextView(this).apply {
            text = "0:00"
            textSize = 9f
            typeface = android.graphics.Typeface.MONOSPACE
            gravity = Gravity.END
            setTextColor(0xFF91A9BB.toInt())
            setPadding(dp(3), 0, dp(3), 0)
        }
        progressBar = SeekBar(this).apply {
            max = 1000
            progress = 0
            setPadding(dp(2), 0, dp(2), 0)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onStartTrackingTouch(bar: SeekBar?) { userSeeking = true }
                override fun onStopTrackingTouch(bar: SeekBar?) {
                    val p = controller
                    if (p != null && p.duration > 0) p.seekTo((p.duration * (progress / 1000f)).toLong())
                    userSeeking = false
                }
                override fun onProgressChanged(bar: SeekBar?, value: Int, fromUser: Boolean) { }
            })
        }
        progressBar.progressTintList = android.content.res.ColorStateList.valueOf(0xFF68E3E8.toInt())
        progressBar.thumbTintList = android.content.res.ColorStateList.valueOf(0xFFC2A6FF.toInt())
        fun compactPlayerAction(label: String, description: String, action: () -> Unit): Button = Button(this).apply {
            text = label
            textSize = if (label == "ⓘ") 17f else 16f
            typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.BOLD)
            isAllCaps = false
            minWidth = 0
            minHeight = 0
            setPadding(0, 0, 0, 0)
            stateListAnimator = null
            elevation = dp(2).toFloat()
            contentDescription = description
            setTextColor(0xFFEAFBFF.toInt())
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0xFF142638.toInt())
                setStroke(dp(1), 0xFF4A91A5.toInt())
            }
            setOnClickListener {
                animate().scaleX(0.88f).scaleY(0.88f).setDuration(75).withEndAction {
                    animate().scaleX(1f).scaleY(1f).setDuration(150).start()
                }.start()
                action()
            }
        }
        infoLyricsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), 0, dp(12), 0)
        }
        infoLyricsRow.visibility = View.GONE
        val artistInfoButton = compactPlayerAction("ⓘ", "Інформація про виконавця") {
            if (extraInfoPanel.visibility == View.VISIBLE && extraInfoMode == "artist") hideExtraInfoPanel()
            else showArtistInfoPanel()
        }
        val lyricsButton = compactPlayerAction("T", "Текст пісні та переклад") {
            if (extraInfoPanel.visibility == View.VISIBLE && extraInfoMode == "lyrics") hideExtraInfoPanel()
            else showLyricsPanel()
        }
        infoLyricsRow.addView(artistInfoButton, LinearLayout.LayoutParams(dp(32), dp(32)))
        infoLyricsRow.addView(View(this), LinearLayout.LayoutParams(0, dp(1), 1f))
        infoLyricsRow.addView(lyricsButton, LinearLayout.LayoutParams(dp(32), dp(32)))
        playerPanel.addView(infoLyricsRow, LinearLayout.LayoutParams(-1, dp(34)).apply {
            leftMargin = dp(2); rightMargin = dp(2); bottomMargin = dp(1)
        })
        embeddedVideoView = EmbeddedVideoView(this).apply { visibility = View.GONE; setBackgroundColor(Color.BLACK) }
        playerPanel.addView(embeddedVideoView, LinearLayout.LayoutParams(-1, 0, 1f).apply { leftMargin = dp(8); rightMargin = dp(8); topMargin = dp(2); bottomMargin = dp(2) })
        val timeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(timeLabel, LinearLayout.LayoutParams(dp(38), -2))
            addView(progressBar, LinearLayout.LayoutParams(0, dp(30), 1f))
            addView(endTimeLabel, LinearLayout.LayoutParams(dp(38), -2))
        }
        val controlsSpacer = View(this).apply { minimumHeight = dp(8) }
        playerPanel.addView(controlsSpacer, LinearLayout.LayoutParams(-1, 0, 1f))
        playbackTimeRow = timeRow
        playerPanel.addView(timeRow, LinearLayout.LayoutParams(-1, dp(32)).apply {
            leftMargin = dp(10); rightMargin = dp(10)
        })
        val playerControls = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, dp(2), 0, 0)
        }
        val previousButton = Button(this).apply {
            text = "⏮"; textSize = 21f; isAllCaps = false
            gravity = Gravity.CENTER; textAlignment = View.TEXT_ALIGNMENT_CENTER; includeFontPadding = false
            contentDescription = "Попередній трек"
            typeface = android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.BOLD)
            background = circleButtonBackground(0xFF1A3447.toInt()); setTextColor(0xFFD6F7FA.toInt()); minWidth = 0; minHeight = 0; setPadding(0, 0, 0, 0); stateListAnimator = null
            setOnClickListener {
                animateTransportButton(this, false)
                val p = controller
                if (p?.currentMediaItem?.mediaId?.startsWith("radio:") == true) switchRadioStation(-1)
                else p?.let { if (it.hasPreviousMediaItem()) it.seekToPreviousMediaItem() }
            }
        }
        playPauseButton = Button(this).apply {
            text = "▶"; textSize = 27f; isAllCaps = false
            gravity = Gravity.CENTER; textAlignment = View.TEXT_ALIGNMENT_CENTER; includeFontPadding = false
            typeface = android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.BOLD)
            background = circleButtonBackground(0xFF4ACDD7.toInt()); setTextColor(0xFF06121D.toInt()); minWidth = 0; minHeight = 0; setPadding(0, 0, 0, 0); stateListAnimator = null; elevation = dp(8).toFloat()
            setOnClickListener {
                animateTransportButton(this, true)
                controller?.let { p ->
                    if (p.isPlaying) p.pause() else if (p.mediaItemCount > 0) p.play()
                }
            }
        }
        val nextButton = Button(this).apply {
            text = "⏭"; textSize = 21f; isAllCaps = false
            gravity = Gravity.CENTER; textAlignment = View.TEXT_ALIGNMENT_CENTER; includeFontPadding = false
            contentDescription = "Наступний трек"
            typeface = android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.BOLD)
            background = circleButtonBackground(0xFF1A3447.toInt()); setTextColor(0xFFD6F7FA.toInt()); minWidth = 0; minHeight = 0; setPadding(0, 0, 0, 0); stateListAnimator = null
            setOnClickListener {
                animateTransportButton(this, false)
                val p = controller
                if (p?.currentMediaItem?.mediaId?.startsWith("radio:") == true) switchRadioStation(1)
                else p?.let { if (it.hasNextMediaItem()) it.seekToNextMediaItem() }
            }
        }
        shuffleButton = Button(this).apply {
            isAllCaps = false
            text = "🔀"
            textSize = 17f
            contentDescription = "Перемішування вимкнено"
            minWidth = 0
            minHeight = 0
            setTextColor(0xFFE8DDE3.toInt())
            background = circleButtonBackground(0xFF142638.toInt())
            setPadding(0, 0, 0, 0)
            stateListAnimator = null
            setOnClickListener {
                controller?.let { p ->
                    p.shuffleModeEnabled = !p.shuffleModeEnabled
                    updateShuffleButton(p.shuffleModeEnabled)
                } ?: run { status.text = "Програвач ще підключається" }
            }
        }
        repeatButton = Button(this).apply {
            isAllCaps = false
            text = "↻"
            textSize = 19f
            contentDescription = "Повтор вимкнено"
            minWidth = 0
            minHeight = 0
            setTextColor(0xFFE8DDE3.toInt())
            background = circleButtonBackground(0xFF29242D.toInt())
            setPadding(0, 0, 0, 0)
            stateListAnimator = null
            setOnClickListener {
                controller?.let { p ->
                    p.repeatMode = when (p.repeatMode) {
                        Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
                        Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
                        else -> Player.REPEAT_MODE_OFF
                    }
                    updateRepeatButton(p.repeatMode)
                } ?: run { status.text = "Програвач ще підключається" }
            }
        }
        playerControls.addView(shuffleButton, LinearLayout.LayoutParams(dp(36), dp(36)).apply { rightMargin = dp(5) })
        playerControls.addView(previousButton, LinearLayout.LayoutParams(dp(50), dp(50)).apply { rightMargin = dp(7) })
        playerControls.addView(playPauseButton, LinearLayout.LayoutParams(dp(68), dp(68)))
        playerControls.addView(nextButton, LinearLayout.LayoutParams(dp(50), dp(50)).apply { leftMargin = dp(7) })
        playerControls.addView(repeatButton, LinearLayout.LayoutParams(dp(36), dp(36)).apply { leftMargin = dp(5) })
        playerPanel.removeView(playerControls)
        playerPanel.addView(playerControls, playerPanel.indexOfChild(infoLyricsRow))
        playerPanel.removeView(timeRow)
        playerPanel.addView(timeRow)
        controlsSpacer.visibility = View.GONE
        // Let the player panel use the remaining viewport height.
        mainPage.addView(playerPanel, LinearLayout.LayoutParams(-1, 0, 1f).apply {
            // Add clear breathing room between the search row and the main player frame.
            topMargin = dp(14)
        })
        resultsPage = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(18, 20, 18, 16)
            setBackgroundColor(0xFF080D18.toInt())
        }
        val resultsHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val backButton = Button(this).apply {
            text = "←"
            textSize = 26f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            isAllCaps = false
            minWidth = 0
            minHeight = 0
            gravity = Gravity.CENTER
            textAlignment = View.TEXT_ALIGNMENT_CENTER
            includeFontPadding = false
            setPadding(0, 0, 0, 0)
            stateListAnimator = null
            contentDescription = "Назад до плеєра"
            setOnClickListener {
                horizontalPages.smoothScrollTo(0, 0)
            }
        }
        resultsHeader.addView(backButton, LinearLayout.LayoutParams(dp(48), dp(44)).apply {
            marginEnd = dp(10)
        })
        val resultsHeading = TextView(this).apply {
            text = "ЗНАЙДЕНІ ТРЕКИ"
            textSize = 21f
            gravity = Gravity.CENTER
            includeFontPadding = false
            setTextColor(0xFF83E9F2.toInt())
            setPadding(0, 0, 0, 0)
        }
        resultsHeader.addView(resultsHeading, LinearLayout.LayoutParams(0, dp(44), 1f))
        val sourcesSettingsButton = Button(this).apply {
            text = "⚙"
            textSize = 20f
            isAllCaps = false
            minWidth = dp(44)
            contentDescription = "Налаштування музичних джерел"
            setOnClickListener { showMusicSourcesSettings() }
        }
        resultsHeader.addView(sourcesSettingsButton, LinearLayout.LayoutParams(dp(44), dp(44)))
        resultsPage.addView(resultsHeader)
        results = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        resultsPage.addView(results, LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = dp(4)
        })
        val note = TextView(this).apply {
            text = "Пошук повних аудіотреків: Audius, Jamendo та Internet Archive. Apple 30-секундні прев’ю не додаються до цього списку."
            setTextColor(0xFFAAAAAA.toInt()); textSize = 12f; setPadding(0, 12, 0, 12)
        }
        resultsPage.addView(note)

        // The main player is laid out directly in the viewport: no vertical scrolling.
        // Its player panel receives the remaining height after the compact top controls.
        val mainScreen: View = mainPage
        val tracksScroll = ScrollView(this).apply { isFillViewport = true; addView(resultsPage) }
        horizontalPages = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            isFillViewport = true
            overScrollMode = android.view.View.OVER_SCROLL_NEVER
        }
        val pages = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val pageWidth = resources.displayMetrics.widthPixels
        pages.addView(mainScreen, LinearLayout.LayoutParams(pageWidth, -1))
        pages.addView(tracksScroll, LinearLayout.LayoutParams(pageWidth, -1))
        horizontalPages.addView(pages, ViewGroup.LayoutParams(-2, -1))
        val root = FrameLayout(this)
        root.addView(horizontalPages, FrameLayout.LayoutParams(-1, -1))
        val scrim = View(this).apply {
            setBackgroundColor(0x99000000.toInt())
            visibility = View.GONE
            alpha = 0f
            setOnClickListener { closeRadioDrawer(); closeNavigationDrawer() }
        }
        root.addView(scrim, FrameLayout.LayoutParams(-1, -1))
        navigationScrim = scrim

        val drawerWidth = resources.displayMetrics.widthPixels / 2
        val drawer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(18), dp(12), dp(14))
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR,
                intArrayOf(0xFF1B3044.toInt(), 0xFF090F1B.toInt())).apply {
                setStroke(dp(1), 0xFF4A91A5.toInt())
                cornerRadii = floatArrayOf(0f, 0f, dp(20).toFloat(), dp(20).toFloat(),
                    dp(20).toFloat(), dp(20).toFloat(), 0f, 0f)
            }
            elevation = dp(18).toFloat()
        }
        val drawerHeader = TextView(this).apply {
            text = "МЕНЮ"
            textSize = 19f
            typeface = android.graphics.Typeface.create("sans-serif-black", android.graphics.Typeface.BOLD)
            setTextColor(0xFF83E9F2.toInt())
            setPadding(dp(4), dp(4), 0, dp(18))
        }
        drawer.addView(drawerHeader)
        fun addDrawerItem(label: String, action: () -> Unit) {
            val item = Button(this).apply {
                text = label
                textSize = 13f
                isAllCaps = false
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(12), 0, dp(8), 0)
                minHeight = dp(48)
                background = roundedBackground(0xFF142638.toInt(), 0xFF4A91A5.toInt())
                setTextColor(0xFFF7F3F2.toInt())
                setOnClickListener { closeNavigationDrawer(); action() }
            }
            drawer.addView(item, LinearLayout.LayoutParams(-1, dp(48)).apply { bottomMargin = dp(8) })
        }
        addDrawerItem("★  Обране (${favorites.size})") { openFavoritesFromDrawer() }
        addDrawerItem("♫  Останній список") { openSavedPlaybackList() }
        drawer.addView(Button(this).apply {
            text = "📻  Радіо"
            textSize = 13f
            isAllCaps = false
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), 0, dp(8), 0)
            minHeight = dp(48)
            background = roundedBackground(0xFF142638.toInt(), 0xFF4A91A5.toInt())
            setTextColor(0xFFF7F3F2.toInt())
            setOnClickListener { openRadioDrawer() }
        }, LinearLayout.LayoutParams(-1, dp(48)).apply { bottomMargin = dp(8) })
        addDrawerItem("♫  Еквалайзер") { showEqualizerDialog() }
        addDrawerItem("🎚  Розділення треків") { openStemSeparation() }
        addDrawerItem("✂  Редактор треків") { openAudioTrackEditor() }
        addDrawerItem("◷  Таймер сну") { showSleepTimerDialog() }
        addDrawerItem("♫  Моя музика") { showLocalLibrary() }
        addDrawerItem("⚙  Оформлення плеєра") { showSkinPicker() }
        drawer.translationX = -drawerWidth.toFloat()
        root.addView(drawer, FrameLayout.LayoutParams(drawerWidth, -1, Gravity.START))
        navigationDrawer = drawer

        val radioPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(18), dp(10), dp(14))
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR,
                intArrayOf(0xFF142638.toInt(), 0xFF080D18.toInt())).apply {
                setStroke(dp(1), 0xFF4A91A5.toInt())
                cornerRadii = floatArrayOf(dp(20).toFloat(), dp(20).toFloat(), 0f, 0f,
                    0f, 0f, dp(20).toFloat(), dp(20).toFloat())
            }
            elevation = dp(20).toFloat()
        }
        val radioHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        radioHeader.addView(TextView(this).apply {
            text = "РАДІО"
            textSize = 18f
            typeface = android.graphics.Typeface.create("sans-serif-black", android.graphics.Typeface.BOLD)
            setTextColor(0xFF83E9F2.toInt())
        }, LinearLayout.LayoutParams(0, -2, 1f))
        radioHeader.addView(Button(this).apply {
            text = "✕"
            isAllCaps = false
            minWidth = dp(38)
            background = roundedBackground(0xFF142638.toInt(), 0xFF4A91A5.toInt())
            setTextColor(0xFFF7F3F2.toInt())
            setOnClickListener { closeRadioDrawer() }
        }, LinearLayout.LayoutParams(dp(38), dp(38)))
        radioPanel.addView(radioHeader)
        radioPanel.addView(TextView(this).apply {
            text = "Українські та світові рок / метал станції"
            textSize = 10f
            setTextColor(0xFF9CB9CA.toInt())
            setPadding(0, dp(3), 0, dp(10))
        })
        val radioList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val radioScroll = ScrollView(this).apply {
            isFillViewport = false
            addView(radioList)
        }
        radioStations = listOf(
            RadioStation("Radio ROKS", "Україна", "Rock", "https://online.radioroks.ua/RadioROKS"),
            RadioStation("Український рок", "Україна", "Ukrainian Rock", "https://online.radioroks.ua/RadioROKS_Ukr_HD"),
            RadioStation("Новий рок", "Україна", "New Rock", "https://online.radioroks.ua/RadioROKS_NewRock_HD"),
            RadioStation("Classic Rock", "Україна", "Classic Rock", "https://online.radioroks.ua/RadioROKS_ClassicRock_HD"),
            RadioStation("Hard'n'Heavy", "Україна", "Hard Rock / Heavy Metal", "https://online.radioroks.ua/RadioROKS_HardnHeavy_HD"),
            RadioStation("Рок-балади", "Україна", "Rock Ballads", "https://online.radioroks.ua/RadioROKS_Ballads_HD"),
            RadioStation("Metal Detector", "США", "Heavy / Extreme Metal", "https://ice5.somafm.com/metal-128-mp3"),
            RadioStation("True Black Metal Radio", "Міжнародне", "Black Metal", "https://trueblackmetalradio.com:8000/radio")
        )
        radioStations.forEach { station ->
            val stationButton = Button(this).apply {
                text = "▶  ${station.name}\n     ${station.country} • ${station.genre}"
                textSize = 11f
                isAllCaps = false
                gravity = Gravity.CENTER_VERTICAL
                minHeight = dp(58)
                setPadding(dp(8), dp(5), dp(5), dp(5))
                background = roundedBackground(0xFF101D2B.toInt(), 0xFF31566D.toInt())
                setTextColor(0xFFF7F3F2.toInt())
                setOnClickListener { playRadioStation(station) }
            }
            radioList.addView(stationButton, LinearLayout.LayoutParams(-1, dp(58)).apply {
                bottomMargin = dp(7)
            })
        }
        radioPanel.addView(radioScroll, LinearLayout.LayoutParams(-1, 0, 1f))
        radioPanel.translationX = resources.displayMetrics.widthPixels.toFloat()
        root.addView(radioPanel, FrameLayout.LayoutParams(drawerWidth, -1, Gravity.END))
        radioDrawer = radioPanel
        setContentView(root)
        applySkin()
        horizontalPages.post { horizontalPages.scrollTo(0, 0) }
        progressTask = object : Runnable {
            override fun run() {
                val p = controller
                if (p != null) syncCurrentTrackUi(p)
                updatePlaybackTimeVisibility(p)
                if (p != null && p.duration > 0 && !isRadioItem(p.currentMediaItem)) {
                    val duration = p.duration
                    val position = p.currentPosition.coerceAtLeast(0L)
                    if (!userSeeking) progressBar.progress = ((position.toDouble() / duration.toDouble()) * 1000).toInt().coerceIn(0, 1000)
                    updateKaraokeLyrics(position)
                    timeLabel.text = formatTime(position)
                    endTimeLabel.text = formatTime(duration)
                    val now = android.os.SystemClock.elapsedRealtime()
                    if (now - lastPlaybackSaveAt >= 5000L) {
                        saveLastPlayback(p)
                        lastPlaybackSaveAt = now
                    }
                }
                progressHandler.postDelayed(this, 500)
            }
        }
        progressTask?.let { progressHandler.post(it) }
        connectMediaController()
        mainPage.post {
            val hasSavedPlayback = !getSharedPreferences("rockmetal", MODE_PRIVATE)
                .getString("last_playback", null).isNullOrBlank()
            if (!hasSavedPlayback) search(selectedGenre, autoNavigate = false)
        }
    }

    private fun connectMediaController() {
            val token = SessionToken(this, android.content.ComponentName(this, MusicService::class.java))
            val future = MediaController.Builder(this, token).buildAsync()
            controllerFuture = future
            future.addListener({
                if (isDestroyed || controllerFuture !== future) {
                    try { MediaController.releaseFuture(future) } catch (_: Exception) { }
                    return@addListener
                }
                try {
                    controller = future.get()
                    if (::embeddedVideoView.isInitialized) embeddedVideoView.setPlayer(controller)
                    restoreSavedEqualizerSettings()
                    restoreMonoOutputMode()
                    if (ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                        refreshAuroraVisualizer()
                    } else {
                        requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 731)
                    }
                    updateShuffleButton(controller?.shuffleModeEnabled == true)
                    updateRepeatButton(controller?.repeatMode ?: Player.REPEAT_MODE_OFF)
                    restoreLastPlayback(controller)
                    controller?.addListener(object : Player.Listener {
                        override fun onPlayerError(error: PlaybackException) {
                            status.text = "Помилка відтворення: " + (error.localizedMessage ?: "не вдалося відтворити трек")
                            Toast.makeText(this@MainActivity, "Не вдалося запустити відтворення", Toast.LENGTH_LONG).show()
                        }
                        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                            controller?.let { syncCurrentTrackUi(it) }
                        }
                        override fun onIsPlayingChanged(isPlaying: Boolean) {
                            playPauseButton.text = if (isPlaying) "⏸" else "▶"
                            playPauseButton.gravity = Gravity.CENTER
                            playPauseButton.textAlignment = View.TEXT_ALIGNMENT_CENTER
                            playPauseButton.includeFontPadding = false
                            playPauseButton.animate().cancel()
                            playPauseButton.scaleX = 1f
                            playPauseButton.scaleY = 1f
                            if (::auroraVisualizer.isInitialized) auroraVisualizer.setPlaying(isPlaying)
                        }
                        override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
                            updateShuffleButton(shuffleModeEnabled)
                        }
                        override fun onRepeatModeChanged(repeatMode: Int) {
                            updateRepeatButton(repeatMode)
                        }
                        override fun onPlaybackStateChanged(playbackState: Int) {
                            if (playbackState == Player.STATE_ENDED) playPauseButton.text = "▶"
                        }
                    })
                } catch (e: Exception) {
                    status.text = "Не вдалося підключити програвач: " + (e.localizedMessage ?: "помилка")
                }
            }, ContextCompat.getMainExecutor(this))
    
    }

    // Keep the player UI tied to Media3's actual current item. The 500 ms ticker
    // calls this as a safety net in case a transition callback is missed while the
    // controller reconnects or the timeline is changed rapidly.
    private fun syncCurrentTrackUi(player: Player) {
        val item = player.currentMediaItem ?: return
        val mediaId = item.mediaId
        if (mediaId.isBlank() || mediaId == displayedMediaId) return
        displayedMediaId = mediaId
        pendingQueueIds.remove(mediaId)
        updatePlaybackTimeVisibility(player)

        val fallbackTitle = item.mediaMetadata.title?.toString().orEmpty().ifBlank { "невідомий трек" }
        val fallbackArtist = item.mediaMetadata.artist?.toString().orEmpty()
        if (isRadioItem(item)) {
            if (::embeddedVideoView.isInitialized) { embeddedVideoView.visibility = View.GONE; embeddedVideoView.setPlayer(null) }
            if (::coverViewport.isInitialized) coverViewport.visibility = View.VISIBLE
            if (::auroraVisualizer.isInitialized) auroraVisualizer.visibility = View.VISIBLE
            if (::audioInfoTicker.isInitialized) audioInfoTicker.visibility = View.VISIBLE
            val title = fallbackTitle
            val artist = fallbackArtist
            activeTrack = null
            nowPlaying.text = "РАДІО • $title"
            playerTrackTitle.text = title
            playerArtist.text = artist
            refreshFavoriteStar(animate = true)
            infoLyricsRow.visibility = View.GONE
            hideExtraInfoPanel()
            loadCover("")
            return
        }

        val baseTrack = playbackQueue.firstOrNull { it.id == mediaId }
            ?: currentTracks.firstOrNull { it.id == mediaId }
            ?: localLibrary[mediaId]
            ?: favorites[mediaId]
            ?: history[mediaId]
            ?: Track(mediaId, fallbackTitle, fallbackArtist,
                item.localConfiguration?.uri?.toString().orEmpty(),
                item.mediaMetadata.artworkUri?.toString().orEmpty(),
                item.mediaMetadata.albumTitle?.toString().orEmpty())
        // Apply per-track edits before rendering. Manual metadata/artwork must win
        // over stale queue copies and metadata supplied by the automatic catalog.
        val track = withManualTrackEdits(baseTrack)
        val isVideo = track.id.startsWith("video:")
        if (::embeddedVideoView.isInitialized) { embeddedVideoView.visibility = if (isVideo) View.VISIBLE else View.GONE; embeddedVideoView.setPlayer(if (isVideo) controller else null) }
        if (::coverViewport.isInitialized) coverViewport.visibility = if (isVideo) View.GONE else View.VISIBLE
        if (::auroraVisualizer.isInitialized) auroraVisualizer.visibility = if (isVideo) View.GONE else View.VISIBLE
        if (::audioInfoTicker.isInitialized) audioInfoTicker.visibility = if (isVideo) View.GONE else View.VISIBLE
        nowPlaying.text = if (isVideo) "ВІДЕО" else "ЗАРАЗ ГРАЄ"
        playerTrackTitle.text = track.name
        playerArtist.text = track.artist
        activeTrack = track
        refreshFavoriteStar(animate = true)
        infoLyricsRow.visibility = View.VISIBLE
        if (!isVideo) updateAudioInfo(track)
        saveLastPlayback(player, trackOverride = track)
        if (extraInfoPanel.visibility == View.VISIBLE) {
            when (extraInfoMode) {
                "artist" -> showArtistInfoPanel()
                "lyrics" -> showLyricsPanel()
            }
        }
        // A user-selected cover is authoritative for this stable track ID.
        // Do not let local catalog lookup or Media3's automatic artwork replace it.
        val manualArtwork = manualTrackEdits().optJSONObject(mediaId)?.optString("artwork").orEmpty()
        if (manualArtwork.isNotBlank()) {
            loadCover(manualArtwork)
        } else if (track.id.startsWith("local:")) {
            // Local-library artwork can contain an outdated or inaccessible URI.
            // Retry the catalog search if that saved image cannot be loaded.
            if (track.artwork.isNotBlank()) {
                loadCover(track.artwork) { findLocalAlbumArtwork(track) }
            } else if (item.mediaMetadata.artworkData?.isNotEmpty() == true) {
                loadCoverFromMediaMetadata(mediaId, item.mediaMetadata.artworkData!!) {
                    findLocalAlbumArtwork(track)
                }
            } else {
                findLocalAlbumArtwork(track)
            }
        } else if (item.mediaMetadata.artworkData?.isNotEmpty() == true &&
            loadCoverFromMediaMetadata(mediaId, item.mediaMetadata.artworkData!!)) {
            // Use the exact bytes already decoded/provided by MediaSession first.
        } else {
            val artwork = item.mediaMetadata.artworkUri?.toString().orEmpty().ifBlank { track.artwork }
            if (artwork.isNotBlank()) loadCover(artwork) else loadCover("")
        }
    }

    private fun releaseMediaController() {
        val future = controllerFuture
        controllerFuture = null
        controller = null
        future?.let {
            try { MediaController.releaseFuture(it) } catch (_: Exception) { }
        }
    }

    private fun animateCoverHeight(targetHeightPx: Int) {
        if (!::coverViewport.isInitialized) return
        coverHeightAnimator?.cancel()
        val currentHeight = coverViewport.layoutParams?.height?.takeIf { it > 0 } ?: coverExpandedHeightPx
        if (currentHeight == targetHeightPx) return
        coverHeightAnimator = android.animation.ValueAnimator.ofInt(currentHeight, targetHeightPx).apply {
            duration = 220L
            interpolator = android.view.animation.DecelerateInterpolator()
            addUpdateListener { animator ->
                val params = coverViewport.layoutParams ?: return@addUpdateListener
                params.height = animator.animatedValue as Int
                coverViewport.layoutParams = params
            }
            start()
        }
    }

    private fun hideExtraInfoPanel() {
        if (!::extraInfoPanel.isInitialized) return
        extraInfoPanel.visibility = View.GONE
        extraInfoPanel.layoutParams = extraInfoPanel.layoutParams.apply { height = dp(0) }
        extraInfoMode = ""
        if (::auroraVisualizer.isInitialized) auroraVisualizer.visibility = View.VISIBLE
        if (::playerTrackTitle.isInitialized) playerTrackTitle.visibility = View.VISIBLE
        if (::playerArtist.isInitialized) playerArtist.visibility = View.VISIBLE
        if (::infoLyricsRow.isInitialized) infoLyricsRow.visibility =
            if (activeTrack != null) View.VISIBLE else View.GONE
        animateCoverHeight(coverExpandedHeightPx)
    }

    private fun showExtraInfoPanel(mode: String, heading: String, content: String, showTranslation: Boolean) {
        extraInfoMode = mode
        val headingView = (extraInfoPanel.getChildAt(0) as? LinearLayout)?.getChildAt(0) as? TextView
        headingView?.text = heading
        extraInfoText.text = content
        translateLyricsButton.visibility = if (showTranslation) View.VISIBLE else View.GONE

        // The information panel takes the whole space down to the seek bar.
        // Hide only the widgets it replaces; the player frame and seek bar stay fixed.
        auroraVisualizer.visibility = View.GONE
        playerTrackTitle.visibility = View.GONE
        playerArtist.visibility = View.GONE
        infoLyricsRow.visibility = View.GONE
        extraInfoPanel.visibility = View.VISIBLE
        extraInfoPanel.layoutParams = extraInfoPanel.layoutParams.apply { height = dp(0) }

        // Keep the main window geometry unchanged. Only the artwork is reduced.
        val compactHeight = (coverExpandedHeightPx - dp(148)).coerceAtLeast(dp(120))
        animateCoverHeight(compactHeight)
        extraInfoPanel.postDelayed({
            if (extraInfoPanel.visibility != View.VISIBLE) return@postDelayed
            val seekRowTop = playbackTimeRow?.top ?: return@postDelayed
            val availableHeight = (seekRowTop - extraInfoPanel.top - dp(4)).coerceAtLeast(dp(120))
            extraInfoPanel.layoutParams = extraInfoPanel.layoutParams.apply { height = availableHeight }
            extraInfoText.post { (extraInfoText.parent as? ScrollView)?.scrollTo(0, 0) }
        }, 240L)
    }

    private fun showArtistInfoPanel() {
        val track = activeTrack ?: controller?.currentMediaItem?.let { item ->
            Track(item.mediaId, item.mediaMetadata.title?.toString().orEmpty(),
                item.mediaMetadata.artist?.toString().orEmpty(), item.localConfiguration?.uri?.toString().orEmpty(),
                item.mediaMetadata.artworkUri?.toString().orEmpty(), item.mediaMetadata.albumTitle?.toString().orEmpty())
        }
        if (track == null || track.artist.isBlank() || track.artist.startsWith("📻")) {
            showExtraInfoPanel("artist", "ПРО ВИКОНАВЦЯ", "Спочатку запусти композицію з інформацією про виконавця.", false)
            return
        }
        val request = ++infoRequestId
        showExtraInfoPanel("artist", "ПРО ВИКОНАВЦЯ", "Шукаю біографію, склад гурту та дискографію…", true)
        executor.execute {
            var lookupError: String? = null
            val info = try {
                ArtistInfoRepository(this).load(track.artist)
            } catch (error: Exception) {
                lookupError = error.message
                null
            }
            runOnUiThread {
                if (request != infoRequestId || extraInfoMode != "artist") return@runOnUiThread
                val text = if (info == null) {
                    "Не вдалося отримати інформацію про «${track.artist}».\n\nПричина: ${lookupError ?: "невідома помилка джерела даних"}\n\nПеревір інтернет-з’єднання та спробуй ще раз пізніше."
                } else buildString {
                    append(info.name)
                    if (info.disambiguation.isNotBlank()) append(" — ").append(info.disambiguation)
                    append("\n\nБІОГРАФІЯ ТА ІСТОРІЯ\n")
                    append(info.biography.ifBlank { "Біографію не знайдено у доступних джерелах." })
                    if (info.biographyLanguage == "en" && info.biography.isNotBlank()) {
                        append("\n\nБіографія знайдена англійською. Натисни «Українською», щоб перекласти її.")
                    }
                    append("\n\nПОХОДЖЕННЯ ТА ДАТИ\n")
                    val origin = listOf(
                        info.country.takeIf { it.isNotBlank() },
                        info.founded.take(4).takeIf { it.isNotBlank() }?.let { "засновано $it" }
                    ).filterNotNull()
                    append(origin.joinToString(" • ").ifBlank { "Дані не вказані" })
                    if (info.ended.isNotBlank()) append("\nЗавершення діяльності: ").append(info.ended.take(4))
                    append("\n\nЖАНРИ ТА СТИЛІ\n")
                    val translatedGenres = info.genres.map { genre ->
                        when (genre.lowercase()) {
                            "heavy metal" -> "хеві-метал"
                            "death metal" -> "дез-метал"
                            "black metal" -> "блек-метал"
                            "power metal" -> "павер-метал"
                            "thrash metal" -> "треш-метал"
                            "hard rock" -> "хард-рок"
                            "alternative rock" -> "альтернативний рок"
                            "progressive metal" -> "прогресивний метал"
                            "metalcore" -> "металкор"
                            "nu metal" -> "ню-метал"
                            "doom metal" -> "дум-метал"
                            else -> genre
                        }
                    }
                    append(translatedGenres.joinToString(", ").ifBlank { "Дані не вказані" })
                    append("\n\nУЧАСНИКИ ТА СКЛАД ГУРТУ\n")
                    append(info.members.joinToString("\n").ifBlank { "Підтверджені дані про склад не знайдено." })
                    append("\n\nАЛЬБОМИ ТА EP\n")
                    append(info.albums.joinToString("\n").ifBlank { "Дискографію не знайдено." })
                    append("\n\nДжерела: MusicBrainz та українська Вікіпедія. Дані можуть бути неповними.")
                }
                artistInfoOriginal = text
                extraInfoText.text = text
            }
        }
    }

    private fun showLyricsPanel() {
        val item = controller?.currentMediaItem
        val track = activeTrack ?: item?.let {
            Track(it.mediaId, it.mediaMetadata.title?.toString().orEmpty(), it.mediaMetadata.artist?.toString().orEmpty(),
                it.localConfiguration?.uri?.toString().orEmpty(), it.mediaMetadata.artworkUri?.toString().orEmpty(),
                it.mediaMetadata.albumTitle?.toString().orEmpty())
        }
        if (track == null || track.name.isBlank()) {
            showExtraInfoPanel("lyrics", "ТЕКСТ ПІСНІ", "Спочатку запусти композицію.", true)
            return
        }
        val request = ++infoRequestId
        lyricsTrackKey = track.id
        lyricsOriginal = ""
        lyricsSynced = emptyList()
        lyricsDisplaySynced = emptyList()
        lyricsTranslationVisible = false
        karaokeActiveIndex = -1
        karaokeLastScrollIndex = -1
        showExtraInfoPanel("lyrics", "ТЕКСТ ПІСНІ", "Шукаю текст композиції…", true)
        executor.execute {
            val lyrics = try {
                val artist = URLEncoder.encode(track.artist, "UTF-8")
                val title = URLEncoder.encode(track.name, "UTF-8")
                val album = URLEncoder.encode(track.album, "UTF-8")
                val url = "https://lrclib.net/api/get?artist_name=" + artist + "&track_name=" + title + "&album_name=" + album
                val json = JSONObject(fetchTextUrl(url))
                val synced = json.optString("syncedLyrics", "")
                val plain = json.optString("plainLyrics", "")
                val parsed = parseSyncedLyrics(synced)
                Pair(plain.ifBlank { parsed.joinToString("\n") { it.second } }.ifBlank { synced }, parsed)
            } catch (_: Exception) { Pair("", emptyList<Pair<Long, String>>()) }
            runOnUiThread {
                if (request != infoRequestId || extraInfoMode != "lyrics") return@runOnUiThread
                lyricsOriginal = lyrics.first
                lyricsSynced = lyrics.second
                lyricsDisplaySynced = lyrics.second
                extraInfoText.text = if (lyricsOriginal.isBlank()) {
                    "Текст цієї композиції не знайдено у доступному каталозі. Для локальних треків перевір правильність назви та виконавця."
                } else lyricsOriginal
                if (lyricsSynced.isNotEmpty()) updateKaraokeLyrics(controller?.currentPosition ?: 0L)
                else showKaraokeUnavailableHint()
            }
        }
    }

    private fun parseSyncedLyrics(raw: String): List<Pair<Long, String>> {
        val result = mutableListOf<Pair<Long, String>>()
        val pattern = Regex("\\[(\\d{1,2}):(\\d{2})(?:\\.(\\d{1,3}))?\\](.*)")
        raw.lineSequence().forEach { line ->
            val match = pattern.matchEntire(line.trim()) ?: return@forEach
            val minutes = match.groupValues[1].toLongOrNull() ?: return@forEach
            val seconds = match.groupValues[2].toLongOrNull() ?: return@forEach
            val fraction = match.groupValues[3].padEnd(3, '0').take(3).toLongOrNull() ?: 0L
            val text = match.groupValues[4].trim()
            if (text.isNotBlank()) result += (minutes * 60_000L + seconds * 1_000L + fraction) to text
        }
        return result.sortedBy { it.first }
    }

    private var lyricsTranslationVisible = false

    private fun updateKaraokeLyrics(positionMs: Long) {
        if (extraInfoMode != "lyrics" || lyricsTranslationVisible || lyricsDisplaySynced.isEmpty() || !::extraInfoText.isInitialized) return
        var active = -1
        for (i in lyricsDisplaySynced.indices) {
            if (lyricsDisplaySynced[i].first <= positionMs) active = i else break
        }
        // Refresh on every playback tick: the active word moves even while the
        // current lyric line remains unchanged.
        karaokeActiveIndex = active
        val text = android.text.SpannableStringBuilder()
        lyricsDisplaySynced.forEachIndexed { index, pair ->
            val lineStart = text.length
            text.append(pair.second)
            val lineEnd = text.length
            val words = Regex("\\S+").findAll(pair.second).toList()
            if (index == active && words.isNotEmpty()) {
                val nextStart = lyricsDisplaySynced.getOrNull(index + 1)?.first
                    ?: (pair.first + 4000L)
                val spanDuration = (nextStart - pair.first).coerceAtLeast(500L)
                val fraction = ((positionMs - pair.first).toFloat() / spanDuration.toFloat()).coerceIn(0f, 0.999f)
                // Estimate spoken word timing by syllable-like vowel groups instead
                // of giving every word identical duration. This is smoother for long
                // words and avoids highlighting tiny words for the same time as long ones.
                fun wordWeight(value: String): Float {
                    val letters = value.lowercase().filter { it.isLetter() }
                    val vowelGroups = Regex("[аеєиіїоуюяaеиоуыэюя]").findAll(letters).count()
                    val syllables = vowelGroups.coerceAtLeast(1)
                    val punctuationPause = if (value.lastOrNull() in listOf(',', ';', ':', '.', '!', '?')) 0.35f else 0f
                    return syllables.toFloat() + punctuationPause
                }
                val weights = words.map { wordWeight(it.value) }
                val totalWeight = weights.sum().coerceAtLeast(1f)
                val targetWeight = fraction * totalWeight
                var accumulated = 0f
                var estimatedWord = 0
                for (wordIndex in weights.indices) {
                    if (targetWeight < accumulated + weights[wordIndex]) {
                        estimatedWord = wordIndex
                        break
                    }
                    accumulated += weights[wordIndex]
                    estimatedWord = wordIndex
                }
                val activeWord = estimatedWord.coerceIn(0, words.lastIndex)
                words.forEachIndexed { wordIndex, word ->
                    val start = lineStart + word.range.first
                    val end = lineStart + word.range.last + 1
                    val isCurrent = wordIndex == activeWord
                    text.setSpan(
                        android.text.style.ForegroundColorSpan(if (isCurrent) 0xFF07131D.toInt() else 0xFFE1EDF5.toInt()),
                        start, end, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                    )
                    if (isCurrent) {
                        text.setSpan(android.text.style.BackgroundColorSpan(0xFF68E3E8.toInt()), start, end, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                        text.setSpan(android.text.style.StyleSpan(android.graphics.Typeface.BOLD), start, end, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    }
                }
            } else {
                text.setSpan(android.text.style.ForegroundColorSpan(0xFFE1EDF5.toInt()), lineStart, lineEnd, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            if (index < lyricsDisplaySynced.lastIndex) text.append("\n")
        }
        extraInfoText.text = text
        if (active >= 0 && active != karaokeLastScrollIndex) {
            karaokeLastScrollIndex = active
            extraInfoText.post {
                val layout = extraInfoText.layout ?: return@post
                val line = layout.getLineForOffset(textLineStart(active))
                val scroll = extraInfoText.parent as? ScrollView ?: return@post
                scroll.smoothScrollTo(0, (layout.getLineTop(line) - dp(24)).coerceAtLeast(0))
            }
        }
    }

    private fun textLineStart(index: Int): Int =
        lyricsDisplaySynced.take(index).sumOf { it.second.length + 1 }

    private fun showKaraokeUnavailableHint() {
        if (lyricsOriginal.isNotBlank()) {
            Toast.makeText(this, "Для цієї пісні знайдено текст без синхронізації караоке", Toast.LENGTH_LONG).show()
        }
    }

    private fun chooseInfoTranslation() {
        val mode = extraInfoMode
        val source = if (mode == "artist") artistInfoOriginal
            else if (lyricsSynced.isNotEmpty()) lyricsSynced.joinToString("\n") { it.second }
            else lyricsOriginal
        if (source.isBlank()) {
            Toast.makeText(this, "Спочатку дочекайся завантаження інформації", Toast.LENGTH_SHORT).show()
            return
        }
        // Ukrainian is the primary requested target. Keep the original text and
        // karaoke timing intact; the translated version is a separate plain-text view.
        translateInfo(source, "uk", "Українська", mode)
    }

    private fun translateInfo(source: String, language: String, languageName: String, mode: String) {
        val request = ++infoRequestId
        val heading = "ПЕРЕКЛАД • " + languageName.uppercase()
        showExtraInfoPanel(mode, heading, "Перекладаю українською…", true)
        executor.execute {
            var translationError = ""
            val translated = try {
                fun detectSourceLanguage(text: String): String {
                    val letters = text.filter { it.isLetter() }
                    if (letters.isEmpty()) return "en"
                    val cyrillic = letters.count { it in '\u0400'..'\u04FF' }
                    val latin = letters.count { it in 'A'..'Z' || it in 'a'..'z' }
                    if (cyrillic > latin) {
                        return if (text.any { it in "іїєґІЇЄҐ" }) "uk" else "ru"
                    }
                    val lower = text.lowercase()
                    return when {
                        listOf(" the ", " and ", " you ", " with ", " of ").count { lower.contains(it) } >= 2 -> "en"
                        listOf(" der ", " die ", " und ", " das ").count { lower.contains(it) } >= 2 -> "de"
                        listOf(" le ", " les ", " des ", " une ").count { lower.contains(it) } >= 2 -> "fr"
                        listOf(" i ", " w ", " jest ", " nie ").count { lower.contains(it) } >= 2 -> "pl"
                        else -> "en"
                    }
                }

                fun isAlreadyUkrainian(text: String): Boolean {
                    val letters = text.filter { it.isLetter() }
                    if (letters.isEmpty()) return true
                    val cyrillic = letters.count { it in '\u0400'..'\u04FF' }
                    val ukrainian = letters.count { it in "іїєґІЇЄҐ" }
                    return cyrillic.toFloat() / letters.length >= 0.55f && ukrainian >= 1
                }

                fun translateChunk(chunk: String): String {
                    val trimmed = chunk.trim()
                    if (trimmed.isBlank() || isAlreadyUkrainian(trimmed)) return chunk
                    val encoded = URLEncoder.encode(trimmed, "UTF-8")
                    val sourceLanguage = detectSourceLanguage(trimmed)
                    var lastError: Exception? = null

                    // Google Translate's unofficial public endpoint is tried first with
                    // automatic detection, then with a best-effort detected language.
                    for (sourceCode in listOf("auto", sourceLanguage).distinct()) {
                        try {
                            val address = "https://translate.googleapis.com/translate_a/single?client=gtx&sl=" +
                                sourceCode + "&tl=uk&dt=t&q=" + encoded
                            val root = JSONArray(fetchTextUrl(address))
                            val segments = root.optJSONArray(0)
                                ?: throw IllegalStateException("Google Translate повернув порожню відповідь")
                            val result = StringBuilder()
                            for (i in 0 until segments.length()) {
                                val segment = segments.optJSONArray(i) ?: continue
                                result.append(segment.optString(0))
                            }
                            val clean = result.toString().trim()
                            if (clean.isNotBlank() && !clean.equals(trimmed, ignoreCase = true)) return clean
                            lastError = IllegalStateException("Google Translate не змінив текст")
                        } catch (error: Exception) {
                            lastError = error
                        }
                    }

                    // MyMemory may mis-detect short lyrics or return the source unchanged.
                    // Try likely language pairs in sequence and accept only a real translation.
                    val memoryLanguages = listOf(sourceLanguage, "en", "ru", "pl", "de", "fr").distinct()
                    for (memorySource in memoryLanguages) {
                        try {
                            val memoryAddress = "https://api.mymemory.translated.net/get?q=" + encoded +
                                "&langpair=" + memorySource + "%7Cuk"
                            val response = JSONObject(fetchTextUrl(memoryAddress))
                            val status = response.optInt("responseStatus", 200)
                            if (status != 200) {
                                throw IllegalStateException(
                                    response.optString("responseDetails", "MyMemory API status $status")
                                )
                            }
                            val responseData = response.optJSONObject("responseData")
                            val candidates = mutableListOf<String>()
                            responseData?.optString("translatedText", "")?.let { candidates += it }
                            val matches = response.optJSONArray("matches")
                            if (matches != null) {
                                for (i in 0 until matches.length()) {
                                    val match = matches.optJSONObject(i) ?: continue
                                    val candidate = match.optString("translation", "")
                                    if (candidate.isNotBlank()) candidates += candidate
                                }
                            }
                            for (candidate in candidates) {
                                val clean = android.text.Html.fromHtml(
                                    candidate, android.text.Html.FROM_HTML_MODE_LEGACY
                                ).toString().trim()
                                // A valid Ukrainian translation will normally satisfy
                                // isAlreadyUkrainian(); do not reject it for being Ukrainian.
                                // Only reject blank or unchanged responses from the fallback.
                                if (clean.isNotBlank() && !clean.equals(trimmed, ignoreCase = true)) return clean
                            }
                            lastError = IllegalStateException(
                                "MyMemory ($memorySource→uk) повернув оригінал або порожній результат"
                            )
                        } catch (error: Exception) {
                            lastError = error
                        }
                    }

                    throw IllegalStateException(
                        lastError?.localizedMessage ?: "Усі сервіси перекладу недоступні",
                        lastError
                    )
                }

                fun splitLongLine(line: String): List<String> {
                    // Keep requests short: public translation services reject or throttle
                    // long lyric lines and biography paragraphs inconsistently.
                    if (line.length <= 300) return listOf(line)
                    val parts = mutableListOf<String>()
                    val current = StringBuilder()
                    line.split(Regex("\\s+")).forEach { word ->
                        if (current.isNotEmpty() && current.length + word.length + 1 > 300) {
                            parts += current.toString()
                            current.setLength(0)
                        }
                        if (current.isNotEmpty()) current.append(' ')
                        current.append(word)
                    }
                    if (current.isNotEmpty()) parts += current.toString()
                    return parts
                }

                val output = StringBuilder()
                var translatedChunks = 0
                var failedChunks = 0
                val errors = mutableListOf<String>()

                // Do not send every lyric line as a separate HTTP request.
                // Translation providers throttle bursts of short requests, and
                // short lines are difficult for automatic language detection.
                // Group adjacent lines into moderate blocks while preserving
                // verse/chorus line breaks.
                val sourceBlocks = mutableListOf<String>()
                val pendingBlock = StringBuilder()
                source.lineSequence().forEach { line ->
                    val pieces = if (line.length > 1600) splitLongLine(line) else listOf(line)
                    pieces.forEach { piece ->
                        val extraLength = piece.length + if (pendingBlock.isNotEmpty()) 1 else 0
                        if (pendingBlock.isNotEmpty() && pendingBlock.length + extraLength > 1600) {
                            sourceBlocks += pendingBlock.toString()
                            pendingBlock.setLength(0)
                        }
                        if (pendingBlock.isNotEmpty()) pendingBlock.append('\n')
                        pendingBlock.append(piece)
                    }
                }
                if (pendingBlock.isNotEmpty()) sourceBlocks += pendingBlock.toString()

                sourceBlocks.forEach { block ->
                    if (block.isBlank() || isAlreadyUkrainian(block)) {
                        if (output.isNotEmpty()) output.append('\n')
                        output.append(block)
                    } else {
                        try {
                            val translatedBlock = translateChunk(block)
                            if (output.isNotEmpty()) output.append('\n')
                            output.append(translatedBlock)
                            translatedChunks++
                        } catch (error: Exception) {
                            failedChunks++
                            if (errors.size < 3) errors.add(error.localizedMessage ?: "помилка перекладу")
                            if (output.isNotEmpty()) output.append('\n')
                            output.append(block)
                        }
                    }
                }
                if (translatedChunks == 0 && failedChunks > 0) {
                    throw IllegalStateException(errors.firstOrNull() ?: "Не вдалося перекласти жодного фрагмента")
                }
                if (failedChunks > 0) {
                    translationError = "Частково перекладено: $failedChunks фрагмент(и) залишено мовою оригіналу. " +
                        errors.joinToString("; ").take(220)
                }
                output.toString().trim()
            } catch (error: Exception) {
                translationError = error.localizedMessage ?: error.javaClass.simpleName
                ""
            }
            runOnUiThread {
                if (request != infoRequestId || extraInfoMode != mode) return@runOnUiThread
                if (translated.isBlank()) {
                    extraInfoText.text = "Не вдалося перекласти текст. Перевір інтернет-з’єднання та спробуй ще раз. Деталі: " +
                        translationError.take(220)
                } else {
                    // Translation is displayed as plain text. Karaoke highlighting and
                    // timestamps remain exclusive to the original synchronized lyrics.
                    if (mode == "lyrics") lyricsTranslationVisible = true
                    extraInfoText.text = translated +
                        if (translationError.isNotBlank()) "\n\nПримітка: $translationError" else ""
                    (extraInfoText.parent as? ScrollView)?.scrollTo(0, 0)
                }
            }
        }
    }

    private fun fetchTextUrl(address: String): String {
        val connection = (URL(address).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15000
            readTimeout = 20000
            requestMethod = "GET"
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "RockMetalHunter/1.0 (Android music player)")
            setRequestProperty("Accept", "application/json,text/plain,*/*")
        }
        try {
            val code = connection.responseCode
            if (code !in 200..299) {
                val detail = try {
                    (connection.errorStream ?: connection.inputStream).bufferedReader().use { it.readText() }
                } catch (_: Exception) { "" }
                throw IllegalStateException(
                    "HTTP $code" + if (detail.isNotBlank()) ": " + detail.take(180) else ""
                )
            }
            return connection.inputStream.bufferedReader().use { it.readText() }
        } finally { connection.disconnect() }
    }

    private fun search(genre: String, autoNavigate: Boolean = true) {
        val requestId = ++contentRequestId
        showingFavorites = false
        showingHistory = false
        status.text = "Шукаю повні треки: " + genre + "…"
        results.removeAllViews()
        executor.execute {
            val tracks = LinkedHashMap<String, Track>()
            val errors = ArrayList<String>()
            try { searchAudius(genre).forEach { tracks[it.id] = it } } catch (_: Exception) { errors.add("Audius") }
            try { searchJamendo(genre).forEach { tracks[it.id] = it } } catch (_: Exception) { errors.add("Jamendo") }
            try { searchInternetArchive(genre).forEach { tracks[it.id] = it } } catch (_: Exception) { errors.add("Archive") }
            val found = tracks.values.toList()
            runOnUiThread {
                if (requestId != contentRequestId) return@runOnUiThread
                currentTracks = found
                status.text = if (found.isNotEmpty()) {
                    "Повних треків: ${found.size}" + if (errors.isNotEmpty()) " • недоступні: ${errors.joinToString()}" else ""
                } else {
                    "Повних треків не знайдено. Перевір налаштування джерел або спробуй інший запит."
                }
                renderTracks(found)
                if (autoNavigate) horizontalPages.post { horizontalPages.smoothScrollTo(horizontalPages.width, 0) }
            }
        }
    }

    private fun fetchSourceJson(url: String, headers: Map<String, String> = emptyMap()): JSONObject {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 10000
            readTimeout = 15000
            requestMethod = "GET"
            instanceFollowRedirects = true
            setRequestProperty("Accept", "application/json")
            headers.forEach { (key, value) -> setRequestProperty(key, value) }
        }
        try {
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val body = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) throw IllegalStateException("HTTP $code")
            return JSONObject(body)
        } finally { connection.disconnect() }
    }

    private fun searchAudius(query: String): List<Track> {
        val term = URLEncoder.encode(query, "UTF-8")
        val root = fetchSourceJson("https://api.audius.co/v1/tracks/search?query=$term&limit=50")
        val data = root.optJSONArray("data") ?: return emptyList()
        val found = ArrayList<Track>()
        for (i in 0 until data.length()) {
            val item = data.optJSONObject(i) ?: continue
            val id = item.optString("id")
            val name = item.optString("title")
            if (id.isBlank() || name.isBlank() || item.optInt("duration", 0) < 90) continue
            val artworkObj = item.optJSONObject("artwork")
            val artwork = artworkObj?.optString("480x480", "")?.ifBlank { artworkObj.optString("150x150", "") }.orEmpty()
            val artist = item.optJSONObject("user")?.optString("name", "Audius") ?: "Audius"
            val stream = "https://api.audius.co/v1/tracks/${URLEncoder.encode(id, "UTF-8")}/stream"
            found.add(Track("audius:$id", name, artist, stream, artwork, item.optString("album"), "Audius"))
        }
        return found
    }

    private fun searchJamendo(query: String): List<Track> {
        val clientId = getSharedPreferences("rockmetal", MODE_PRIVATE).getString("jamendo_client_id", "").orEmpty().trim()
        if (clientId.isBlank()) return emptyList()
        val term = URLEncoder.encode(query, "UTF-8")
        val root = fetchSourceJson("https://api.jamendo.com/v3.0/tracks/?client_id=${URLEncoder.encode(clientId, "UTF-8")}&format=json&limit=50&search=$term&audioformat=mp32")
        val data = root.optJSONArray("results") ?: return emptyList()
        val found = ArrayList<Track>()
        for (i in 0 until data.length()) {
            val item = data.optJSONObject(i) ?: continue
            val id = item.optString("id")
            val audio = item.optString("audio")
            val name = item.optString("name")
            if (id.isBlank() || audio.isBlank() || name.isBlank() || item.optInt("duration", 0) < 90) continue
            found.add(Track("jamendo:$id", name, item.optString("artist_name", "Jamendo"), audio,
                item.optString("album_image", item.optString("image", "")), item.optString("album_name"), "Jamendo"))
        }
        return found
    }

    private fun searchInternetArchive(query: String): List<Track> {
        val term = URLEncoder.encode(query, "UTF-8")
        val searchUrl = "https://archive.org/advancedsearch.php?q=mediatype%3Aaudio%20AND%20(title%3A($term)%20OR%20creator%3A($term))&fl%5B%5D=identifier&fl%5B%5D=title&fl%5B%5D=creator&rows=8&page=1&output=json"
        val docs = fetchSourceJson(searchUrl).optJSONObject("response")?.optJSONArray("docs") ?: return emptyList()
        val found = ArrayList<Track>()
        for (i in 0 until docs.length()) {
            val doc = docs.optJSONObject(i) ?: continue
            val identifier = doc.optString("identifier")
            if (identifier.isBlank()) continue
            try {
                val metadata = fetchSourceJson("https://archive.org/metadata/${URLEncoder.encode(identifier, "UTF-8")}")
                val files = metadata.optJSONArray("files") ?: continue
                var audioFile = ""
                for (j in 0 until files.length()) {
                    val file = files.optJSONObject(j) ?: continue
                    val fileName = file.optString("name")
                    val format = file.optString("format")
                    if (fileName.endsWith(".mp3", true) && !fileName.contains("__") &&
                        (format.contains("mp3", true) || format.contains("mpeg", true))) {
                        audioFile = fileName
                        break
                    }
                }
                if (audioFile.isBlank()) continue
                val encodedFile = URLEncoder.encode(audioFile, "UTF-8").replace("+", "%20")
                val audioUrl = "https://archive.org/download/${URLEncoder.encode(identifier, "UTF-8")}/$encodedFile"
                val title = doc.optString("title", identifier)
                val artist = doc.optString("creator", "Internet Archive")
                found.add(Track("archive:$identifier:$audioFile", title, artist, audioUrl, "", "", "Internet Archive"))
            } catch (_: Exception) { }
        }
        return found
    }

    private fun showMusicSourcesSettings() {
        val prefs = getSharedPreferences("rockmetal", MODE_PRIVATE)
        val field = EditText(this).apply {
            hint = "Jamendo Client ID (необов'язково)"
            setSingleLine(true)
            setText(prefs.getString("jamendo_client_id", ""))
            setPadding(dp(14), dp(12), dp(14), dp(12))
        }
        val note = TextView(this).apply {
            text = "Audius та Internet Archive працюють без ключа. Для Jamendo потрібен власний безкоштовний Client ID з developer.jamendo.com. SoundCloud вимагає OAuth-доступ, тому без токена його API не дозволяє пошук і відтворення."
            textSize = 13f
            setTextColor(0xFFCCCCCC.toInt())
            setPadding(0, dp(8), 0, dp(8))
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(4), dp(20), 0)
            addView(note)
            addView(field)
        }
        AlertDialog.Builder(this)
            .setTitle("Музичні джерела")
            .setView(content)
            .setPositiveButton("ЗБЕРЕГТИ") { _, _ ->
                prefs.edit().putString("jamendo_client_id", field.text.toString().trim()).apply()
                Toast.makeText(this, "Налаштування джерел збережено", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("ЗАКРИТИ", null)
            .show()
    }

    private fun circleButtonBackground(color: Int): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(color)
        setStroke(dp(1), 0xFF5A4B4B.toInt())
    }

    private fun roundedBackground(color: Int, stroke: Int = 0xFF383838.toInt()): GradientDrawable {
        return GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(14).toFloat()
            setStroke(dp(1), stroke)
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density * uiScale).toInt().coerceAtLeast(if (value > 0) 1 else 0)

    private fun formatTime(ms: Long): String {
        val total = (ms / 1000).coerceAtLeast(0)
        return String.format(java.util.Locale.US, "%d:%02d", total / 60, total % 60)
    }

    private fun artworkCacheFile(imageUrl: String): java.io.File {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
            .digest(imageUrl.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        val directory = java.io.File(cacheDir, "album_artwork").apply { mkdirs() }
        return java.io.File(directory, "$digest.jpg")
    }

    // Keep the persistent artwork cache bounded so repeated searches cannot
    // consume unbounded internal storage. Recently used covers are retained first.
    private fun trimArtworkCache(maxBytes: Long = 80L * 1024L * 1024L) {
        try {
            val directory = java.io.File(cacheDir, "album_artwork")
            val files = directory.listFiles()?.filter { it.isFile } ?: return
            var total = files.sumOf { it.length() }
            if (total <= maxBytes) return
            for (file in files.sortedBy { it.lastModified() }) {
                if (total <= maxBytes) break
                val size = file.length()
                if (file.delete()) total -= size
            }
        } catch (_: Exception) { }
    }

    private fun decodeArtwork(bytes: ByteArray, maxDimension: Int): android.graphics.Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (bounds.outWidth / sample > maxDimension || bounds.outHeight / sample > maxDimension) sample *= 2
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = android.graphics.Bitmap.Config.RGB_565
        })
    }

    private fun loadCover(imageUrl: String, onFailure: (() -> Unit)? = null) {
        if (!::coverImage.isInitialized) return
        val requestId = ++coverRequestId
        val requestedMediaId = controller?.currentMediaItem?.mediaId
        if (imageUrl.isBlank()) {
            coverImage.setImageResource(android.R.drawable.ic_media_play)
            return
        }
        coverMemoryCache.get(imageUrl)?.let { cached ->
            coverImage.setImageBitmap(cached)
            // A memory-cache hit must also publish artwork to Media3. Otherwise
            // the in-app cover changes while Android's lock-screen/notification
            // card keeps the previous track's artwork.
            if (requestedMediaId != null && controller?.currentMediaItem?.mediaId == requestedMediaId) {
                val bytes = java.io.ByteArrayOutputStream().use { output ->
                    cached.compress(android.graphics.Bitmap.CompressFormat.JPEG, 90, output)
                    output.toByteArray()
                }
                publishArtworkToMediaSession(imageUrl, bytes)
            }
            return
        }
        coverImage.setImageResource(android.R.drawable.ic_media_play)
        thumbnailExecutor.execute {
            var connection: HttpURLConnection? = null
            try {
                val cacheFile = artworkCacheFile(imageUrl)
                var bitmap: android.graphics.Bitmap? = if (cacheFile.exists()) {
                    cacheFile.setLastModified(System.currentTimeMillis())
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeFile(cacheFile.absolutePath, bounds)
                    var sample = 1
                    while (bounds.outWidth / sample > 1200 || bounds.outHeight / sample > 1200) sample *= 2
                    BitmapFactory.decodeFile(cacheFile.absolutePath, BitmapFactory.Options().apply {
                        inSampleSize = sample
                        inPreferredConfig = android.graphics.Bitmap.Config.RGB_565
                    })
                } else null
                if (bitmap == null && imageUrl.startsWith("content://")) {
                    val bytes = contentResolver.openInputStream(Uri.parse(imageUrl))?.use { input ->
                        val output = java.io.ByteArrayOutputStream()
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
                    if (bytes != null) {
                        bitmap = decodeArtwork(bytes, 1200)
                        try { cacheFile.writeBytes(bytes); trimArtworkCache() } catch (_: Exception) { }
                    }
                }
                if (bitmap == null && !imageUrl.startsWith("content://")) {
                    connection = (URL(imageUrl).openConnection() as HttpURLConnection).apply {
                        connectTimeout = 6000
                        readTimeout = 7000
                        instanceFollowRedirects = true
                        useCaches = true
                        setRequestProperty("Accept", "image/avif,image/webp,image/*")
                    }
                    val responseCode = connection.responseCode
                    if (responseCode !in 200..299) throw java.io.IOException("Artwork HTTP $responseCode")
                    val contentType = connection.contentType.orEmpty().lowercase(java.util.Locale.ROOT)
                    if (contentType.isNotBlank() && !contentType.startsWith("image/")) {
                        throw java.io.IOException("Artwork response is not an image")
                    }
                    val bytes = connection.inputStream.use { input ->
                        val output = java.io.ByteArrayOutputStream()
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
                    bitmap = decodeArtwork(bytes, 1200)
                    if (bitmap == null) throw java.io.IOException("Invalid artwork image")
                    if (bitmap != null) {
                        try {
                            cacheFile.writeBytes(bytes)
                            trimArtworkCache()
                        } catch (_: Exception) {}
                    }
                }
                if (bitmap != null) {
                    val loaded = bitmap
                    coverMemoryCache.put(imageUrl, loaded)
                    val bytes = java.io.ByteArrayOutputStream().use { output ->
                        loaded.compress(android.graphics.Bitmap.CompressFormat.JPEG, 90, output)
                        output.toByteArray()
                    }
                    runOnUiThread {
                        // Do not let a slow artwork request for the previous track
                        // overwrite the newly selected track's system media card.
                        if (requestId == coverRequestId &&
                            (requestedMediaId == null || controller?.currentMediaItem?.mediaId == requestedMediaId)) {
                            coverImage.setImageBitmap(loaded)
                            publishArtworkToMediaSession(imageUrl, bytes)
                        }
                    }
                } else {
                    runOnUiThread {
                        if (requestId == coverRequestId &&
                            (requestedMediaId == null || controller?.currentMediaItem?.mediaId == requestedMediaId)) {
                            coverImage.setImageResource(android.R.drawable.ic_media_play)
                            onFailure?.invoke()
                        }
                    }
                }
            } catch (_: Exception) {
                runOnUiThread {
                    if (requestId == coverRequestId &&
                        (requestedMediaId == null || controller?.currentMediaItem?.mediaId == requestedMediaId)) {
                        coverImage.setImageResource(android.R.drawable.ic_media_play)
                        onFailure?.invoke()
                    }
                }
            } finally {
                connection?.disconnect()
            }
        }
    }

    private fun publishArtworkToMediaSession(imageUrl: String, artworkBytes: ByteArray) {
        val current = controller?.currentMediaItem ?: return
        val mediaId = current.mediaId
        val mediaUri = current.localConfiguration?.uri?.toString().orEmpty()
        if (mediaId.isBlank() || mediaUri.isBlank() || imageUrl.isBlank() || artworkBytes.isEmpty()) return
        // Send artwork with both the queue item's ID and its audio URI. IDs can be
        // reused by restored/duplicated queue entries; the URI is a second identity
        // check that rejects a late cover result from the previous source.
        val intent = android.content.Intent(this, MusicService::class.java).apply {
            action = MusicService.ACTION_UPDATE_ARTWORK
            putExtra("media_id", mediaId)
            putExtra("media_uri", mediaUri)
            putExtra("artwork_url", imageUrl)
            putExtra("artwork_bytes", artworkBytes)
        }
        try {
            startService(intent)
        } catch (_: Exception) {
            // Playback remains available even if the service rejects metadata refresh.
        }
    }

    private fun updateShuffleButton(enabled: Boolean) {
        if (!::shuffleButton.isInitialized) return
        shuffleButton.text = "🔀"
        shuffleButton.contentDescription = if (enabled) "Перемішування увімкнено" else "Перемішування вимкнено"
        shuffleButton.alpha = if (enabled) 1f else 0.62f
    }

    private fun updateRepeatButton(mode: Int) {
        if (!::repeatButton.isInitialized) return
        repeatButton.text = when (mode) {
            Player.REPEAT_MODE_ALL -> "🔁"
            Player.REPEAT_MODE_ONE -> "🔂"
            else -> "↻"
        }
        repeatButton.contentDescription = when (mode) {
            Player.REPEAT_MODE_ALL -> "Повтор усіх треків"
            Player.REPEAT_MODE_ONE -> "Повтор одного треку"
            else -> "Повтор вимкнено"
        }
        repeatButton.alpha = if (mode == Player.REPEAT_MODE_OFF) 0.62f else 1f
    }

    private fun showFullPlayerDialog() {
        val p = controller
        if (p == null || p.mediaItemCount == 0) {
            Toast.makeText(this, "Спочатку запусти трек зі списку", Toast.LENGTH_SHORT).show()
            return
        }

        val dialog = Dialog(this)
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(24), dp(18), dp(24), dp(18))
            setBackgroundColor(0xFF101010.toInt())
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val heading = TextView(this).apply {
            text = "ЗАРАЗ ГРАЄ"
            textSize = 15f
            setTextColor(0xFF8DECF0.toInt())
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(heading, LinearLayout.LayoutParams(0, dp(48), 1f))
        header.addView(Button(this).apply {
            text = "✕"
            isAllCaps = false
            setOnClickListener { dialog.dismiss() }
        })
        page.addView(header)

        val artwork = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            setBackgroundColor(0xFF292929.toInt())
            contentDescription = "Обкладинка поточного альбому"
            setImageResource(android.R.drawable.ic_media_play)
        }
        page.addView(artwork, LinearLayout.LayoutParams(-1, dp(280)).apply {
            topMargin = dp(12)
            bottomMargin = dp(18)
        })

        val fullTitle = TextView(this).apply {
            text = p.currentMediaItem?.mediaMetadata?.title?.toString() ?: "Невідомий трек"
            textSize = 22f
            gravity = Gravity.CENTER
            setTextColor(0xFFFFFFFF.toInt())
            maxLines = 2
        }
        val fullArtist = TextView(this).apply {
            text = p.currentMediaItem?.mediaMetadata?.artist?.toString() ?: ""
            textSize = 16f
            gravity = Gravity.CENTER
            setTextColor(0xFFFF7043.toInt())
            setPadding(0, dp(6), 0, dp(10))
        }
        page.addView(fullTitle)
        page.addView(fullArtist)

        val fullTimes = TextView(this).apply {
            text = formatTime(p.currentPosition) + "                              " + formatTime(p.duration.coerceAtLeast(0L))
            textSize = 12f
            setTextColor(0xFFBDBDBD.toInt())
        }
        page.addView(fullTimes)
        val fullSeek = SeekBar(this).apply {            max = 1000
            progress = if (p.duration > 0) ((p.currentPosition.toDouble() / p.duration) * 1000).toInt().coerceIn(0, 1000) else 0
        }
        var seeking = false
        fullSeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onStartTrackingTouch(bar: SeekBar?) { seeking = true }
            override fun onStopTrackingTouch(bar: SeekBar?) {
                if (p.duration > 0) p.seekTo((p.duration * (fullSeek.progress / 1000f)).toLong())
                seeking = false
            }
            override fun onProgressChanged(bar: SeekBar?, value: Int, fromUser: Boolean) {}
        })
        page.addView(fullSeek)

        val controls = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, dp(12), 0, dp(8))
        }
        controls.addView(Button(this).apply {
            text = "⏮"; textSize = 22f; isAllCaps = false
            setOnClickListener {
                if (p.currentMediaItem?.mediaId?.startsWith("radio:") == true) switchRadioStation(-1)
                else if (p.hasPreviousMediaItem()) p.seekToPreviousMediaItem()
            }
        }, LinearLayout.LayoutParams(0, dp(64), 1f))
        val fullPlay = Button(this).apply {
            text = if (p.isPlaying) "⏸" else "▶"
            textSize = 26f
            isAllCaps = false
            setOnClickListener {
                if (p.isPlaying) p.pause() else p.play()
                text = if (p.isPlaying) "⏸" else "▶"
            }
        }
        controls.addView(fullPlay, LinearLayout.LayoutParams(0, dp(64), 1.3f))
        controls.addView(Button(this).apply {
            text = "⏭"; textSize = 22f; isAllCaps = false
            setOnClickListener {
                if (p.currentMediaItem?.mediaId?.startsWith("radio:") == true) switchRadioStation(1)
                else if (p.hasNextMediaItem()) p.seekToNextMediaItem()
            }
        }, LinearLayout.LayoutParams(0, dp(64), 1f))
        page.addView(controls)

        val modes = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        val fullShuffle = Button(this).apply {
            isAllCaps = false
            text = if (p.shuffleModeEnabled) "🔀 Перемішування: УВІМК." else "🔀 Перемішування: ВИМК."
            setOnClickListener {
                p.shuffleModeEnabled = !p.shuffleModeEnabled
                text = if (p.shuffleModeEnabled) "🔀 Перемішування: УВІМК." else "🔀 Перемішування: ВИМК."
                updateShuffleButton(p.shuffleModeEnabled)
            }
        }
        val fullRepeat = Button(this).apply {
            isAllCaps = false
            text = when (p.repeatMode) {
                Player.REPEAT_MODE_ALL -> "🔁 Повтор усіх"
                Player.REPEAT_MODE_ONE -> "🔂 Повтор одного"
                else -> "Повтор: вимк."
            }
            setOnClickListener {
                p.repeatMode = when (p.repeatMode) {
                    Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
                    Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
                    else -> Player.REPEAT_MODE_OFF
                }
                text = when (p.repeatMode) {
                    Player.REPEAT_MODE_ALL -> "🔁 Повтор усіх"
                    Player.REPEAT_MODE_ONE -> "🔂 Повтор одного"
                    else -> "Повтор: вимк."
                }
                updateRepeatButton(p.repeatMode)
            }
        }
        modes.addView(fullShuffle, LinearLayout.LayoutParams(0, -2, 1f))
        modes.addView(fullRepeat, LinearLayout.LayoutParams(0, -2, 1f))
        page.addView(modes)

        dialog.setContentView(page)
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
        dialog.show()
        dialog.window?.setLayout(-1, -1)

        val artworkUrl = p.currentMediaItem?.mediaMetadata?.artworkUri?.toString()
        if (!artworkUrl.isNullOrBlank()) {
            executor.execute {
                try {
                    val connection = (URL(artworkUrl).openConnection() as HttpURLConnection).apply {
                        connectTimeout = 10000
                        readTimeout = 10000
                    }
                    val bitmap = connection.inputStream.use { BitmapFactory.decodeStream(it) }
                    connection.disconnect()
                    if (bitmap != null) runOnUiThread { if (dialog.isShowing) artwork.setImageBitmap(bitmap) }
                } catch (_: Exception) { }
            }
        }

        val ticker = object : Runnable {
            override fun run() {
                if (!dialog.isShowing) return
                val duration = p.duration.coerceAtLeast(0L)
                val position = p.currentPosition.coerceAtLeast(0L)
                if (!seeking && duration > 0) {
                    fullSeek.progress = ((position.toDouble() / duration.toDouble()) * 1000).toInt().coerceIn(0, 1000)
                }
                fullTimes.text = formatTime(position) + "                              " + formatTime(duration)
                fullPlay.text = if (p.isPlaying) "⏸" else "▶"
                val item = p.currentMediaItem
                fullTitle.text = item?.mediaMetadata?.title?.toString() ?: "Невідомий трек"
                fullArtist.text = item?.mediaMetadata?.artist?.toString() ?: ""
                progressHandler.postDelayed(this, 400)
            }
        }
        progressHandler.post(ticker)
    }

    private fun showPlaybackQueue() {
        val p = controller
        if (p == null || playbackQueue.isEmpty()) {
            Toast.makeText(this, "Спочатку запусти трек зі списку", Toast.LENGTH_SHORT).show()
            return
        }
        val currentIndex = p.currentMediaItemIndex
        val labels = playbackQueue.mapIndexed { index, track ->
            (if (index == currentIndex) "▶ " else "") + track.name + " — " + track.artist
        }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Черга відтворення")
            .setItems(labels) { _, which ->
                try {
                    p.seekTo(which, 0L)
                    p.play()
                } catch (_: Exception) {
                    status.text = "Не вдалося перемкнути трек"
                }
            }
            .setPositiveButton("Закрити", null)
            .show()
    }

    private fun renderHistory() {
        val tracks = history.values.toList().asReversed()
        status.text = "Історія: " + tracks.size + " останніх треків"
        renderTracks(tracks)
        if (tracks.isEmpty()) status.text = "Історія поки порожня. Увімкни будь-який трек — він з’явиться тут."
    }

    private fun renderFavorites() {
        val tracks = favorites.values.toList()
        status.text = "Обране: " + tracks.size + " треків"
        renderTracks(tracks)
        if (tracks.isEmpty()) status.text = "Поки порожньо. Додавай треки кнопкою ☆ До обраного."
    }

    private fun loadTrackThumbnail(imageView: ImageView, artworkUrl: String, trackId: String) {
        imageView.tag = trackId
        val thumbnailUrl = artworkUrl.replace("600x600bb", "100x100bb")
        coverMemoryCache.get(thumbnailUrl)?.let { cached ->
            imageView.setImageBitmap(cached)
            return
        }
        thumbnailExecutor.execute {
            var connection: HttpURLConnection? = null
            try {
                // Reuse the bounded on-disk artwork cache so reopening a result list
                // does not download the same thumbnails again.
                val cacheFile = artworkCacheFile(thumbnailUrl)
                var bitmap: android.graphics.Bitmap? = if (cacheFile.isFile) {
                    cacheFile.setLastModified(System.currentTimeMillis())
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeFile(cacheFile.absolutePath, bounds)
                    var sample = 1
                    while (bounds.outWidth / sample > 240 || bounds.outHeight / sample > 240) sample *= 2
                    if (bounds.outWidth > 0 && bounds.outHeight > 0) {
                        BitmapFactory.decodeFile(cacheFile.absolutePath, BitmapFactory.Options().apply {
                            inSampleSize = sample
                            inPreferredConfig = android.graphics.Bitmap.Config.RGB_565
                        })
                    } else null
                } else null

                if (bitmap == null && thumbnailUrl.startsWith("content://")) {
                    val bytes = contentResolver.openInputStream(Uri.parse(thumbnailUrl))?.use { input ->
                        val output = java.io.ByteArrayOutputStream()
                        val buffer = ByteArray(4096)
                        var total = 0
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            total += count
                            if (total > 8 * 1024 * 1024) throw java.io.IOException("Artwork too large")
                            output.write(buffer, 0, count)
                        }
                        output.toByteArray()
                    }
                    if (bytes != null) bitmap = decodeArtwork(bytes, 240)
                }

                if (bitmap == null && !thumbnailUrl.startsWith("content://")) {
                    connection = (URL(thumbnailUrl).openConnection() as HttpURLConnection).apply {
                        connectTimeout = 5000
                        readTimeout = 5000
                        instanceFollowRedirects = true
                        useCaches = true
                    }
                    val bytes = connection.inputStream.use { input ->
                        val output = java.io.ByteArrayOutputStream()
                        val buffer = ByteArray(4096)
                        var total = 0
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            total += count
                            if (total > 4 * 1024 * 1024) throw java.io.IOException("Thumbnail too large")
                            output.write(buffer, 0, count)
                        }
                        output.toByteArray()
                    }
                    bitmap = decodeArtwork(bytes, 240)
                    if (bitmap != null) {
                        try {
                            cacheFile.writeBytes(bytes)
                            trimArtworkCache()
                        } catch (_: Exception) { }
                    }
                }

                if (bitmap != null) {
                    coverMemoryCache.put(thumbnailUrl, bitmap)
                    runOnUiThread {
                        if (imageView.tag == trackId) imageView.setImageBitmap(bitmap)
                    }
                }
            } catch (_: Exception) {
                // Keep the lightweight placeholder if an artwork cannot be loaded.
            } finally {
                connection?.disconnect()
            }
        }
    }

    private fun renderTracks(tracks: List<Track>) {
        results.removeAllViews()
        tracks.forEachIndexed { index, rawTrack ->
            val track = withManualTrackEdits(rawTrack)
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(10), dp(10), dp(10), dp(10))
                background = roundedBackground(0xFF132234.toInt(), 0xFF27485D.toInt())
            }
            val queuedNumber = pendingQueueIds.indexOf(track.id).takeIf { it >= 0 }?.plus(1)
            val number = TextView(this).apply {
                text = (queuedNumber ?: (index + 1)).toString()
                textSize = 10f
                typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
                setTextColor(if (queuedNumber != null) 0xFF83E9F2.toInt() else 0xFF7895AA.toInt())
                gravity = Gravity.CENTER
                includeFontPadding = false
                minWidth = dp(18)
                setPadding(0, 0, dp(5), 0)
                contentDescription = if (queuedNumber != null) "Номер у черзі " + queuedNumber else "Номер треку " + (index + 1)
            }
            val thumbnail = ImageView(this).apply {
                layoutParams = LinearLayout.LayoutParams(dp(68), dp(68)).apply {
                    rightMargin = dp(12)
                }
                scaleType = ImageView.ScaleType.CENTER_CROP
                setBackgroundColor(0xFF292929.toInt())
                setImageResource(android.R.drawable.ic_media_play)
                contentDescription = "Обкладинка: " + track.name
            }
            if (index < 40 && track.artwork.isNotBlank()) {
                loadTrackThumbnail(thumbnail, track.artwork, track.id)
            }
            val details = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
            }
            val label = TextView(this).apply {
                text = track.name
                textSize = 17f
                maxLines = 2
                setTextColor(0xFF83E9F2.toInt())
            }
            val artist = TextView(this).apply {
                text = track.artist + " • " + track.source
                textSize = 13f
                maxLines = 1
                setTextColor(0xFFBDBDBD.toInt())
                setPadding(0, dp(3), 0, dp(8))
            }
            val buttons = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
            }
            val play = Button(this).apply {
                text = if (track.id.startsWith("video:")) "▶ ВІДЕО" else "▶ СЛУХАТИ"
                isAllCaps = false
                setOnClickListener {
                    val p = controller
                    if (p == null) {
                        status.text = "Програвач підключається, спробуй ще раз"
                        return@setOnClickListener
                    }
                    try {
                        status.text = if (track.id.startsWith("video:")) "Відкриваю відео…" else "Підключаю аудіо…"
                        addToHistory(track)
                        playbackQueue = tracks.toList()
                        pendingQueueIds.clear()
                        val queue = playbackQueue.map { item -> buildTrackMediaItem(item) }
                        val startIndex = tracks.indexOf(track).coerceAtLeast(0)
                        p.setMediaItems(queue, startIndex, 0L)
                        // Save the complete queue immediately; don't wait for the 5-second ticker.
                        saveLastPlayback(p, trackOverride = track)
                        p.prepare()
                        p.play()
                        status.text = "Завантажую: " + track.name + " — " + track.artist
                        nowPlaying.text = "ЗАРАЗ ГРАЄ"
                        playerTrackTitle.text = track.name
                        playerArtist.text = track.artist
                        if (track.id.startsWith("video:")) { embeddedVideoView.visibility = View.VISIBLE; embeddedVideoView.setPlayer(p); coverViewport.visibility = View.GONE; auroraVisualizer.visibility = View.GONE; audioInfoTicker.visibility = View.GONE }
                        else { embeddedVideoView.visibility = View.GONE; coverViewport.visibility = View.VISIBLE; auroraVisualizer.visibility = View.VISIBLE; audioInfoTicker.visibility = View.VISIBLE }
                        if (track.id.startsWith("local:") && track.artwork.isNotBlank()) loadCover(track.artwork)
                        else if (track.id.startsWith("local:")) findLocalAlbumArtwork(track)
                        else if (track.artwork.isNotBlank()) loadCover(track.artwork)
                        else loadCover("")
                        playPauseButton.text = "⏸"
                    } catch (e: Exception) {
                        status.text = "Не вдалося запустити трек: " + (e.localizedMessage ?: "помилка програвача")
                        Toast.makeText(this@MainActivity, "Помилка запуску відтворення", Toast.LENGTH_LONG).show()
                    }
                }
            }
            val favorite = Button(this).apply {
                isAllCaps = false
                fun refreshLabel() {
                    text = if (favorites.containsKey(track.id)) "★ В обраному" else "☆ До обраного"
                }
                refreshLabel()
                setOnClickListener {
                    if (favorites.containsKey(track.id)) favorites.remove(track.id) else favorites[track.id] = track
                    saveFavorites()
                    favoritesButton.text = "★ ОБРАНЕ (" + favorites.size + ")"
                    if (activeTrack?.id == track.id) refreshFavoriteStar(animate = true)
                    refreshLabel()
                    if (showingFavorites) renderFavorites()
                }
            }
            listOf(play, favorite).forEach { button ->
                button.minHeight = 0
                button.minimumHeight = 0
                button.setPadding(dp(4), 0, dp(4), 0)
                button.textSize = 12f
                button.isAllCaps = false
                button.stateListAnimator = null
            }
            buttons.gravity = Gravity.CENTER_VERTICAL
            buttons.addView(play, LinearLayout.LayoutParams(0, dp(40), 1f).apply { rightMargin = dp(4) })
            buttons.addView(favorite, LinearLayout.LayoutParams(0, dp(40), 1f).apply { leftMargin = dp(4) })
            val queueButton = Button(this).apply {
                text = "＋"
                textSize = 23f
                isAllCaps = false
                minWidth = dp(42)
                minHeight = dp(46)
                setPadding(0, 0, 0, dp(2))
                background = roundedBackground(0xFF142638.toInt(), 0xFF4A91A5.toInt())
                contentDescription = "Додати до черги відтворення"
                setOnClickListener {
                    val p = controller
                    if (p == null) {
                        Toast.makeText(this@MainActivity, "Програвач ще підключається", Toast.LENGTH_SHORT).show()
                        return@setOnClickListener
                    }
                    try {
                        // Put manual queue items directly after the current track and
                        // after any items already added manually.
                        val mediaItem = buildTrackMediaItem(track)
                        if (p.mediaItemCount == 0) {
                            p.setMediaItem(mediaItem)
                            p.prepare()
                            p.play()
                        } else {
                            val currentIndex = p.currentMediaItemIndex.coerceAtLeast(0)
                            var insertIndex = (currentIndex + 1).coerceAtMost(p.mediaItemCount)
                            while (insertIndex < p.mediaItemCount &&
                                pendingQueueIds.contains(p.getMediaItemAt(insertIndex).mediaId)) {
                                insertIndex++
                            }
                            p.addMediaItem(insertIndex, mediaItem)
                            pendingQueueIds.add(track.id)
                        }
                            // Rebuild the UI queue from Media3's actual timeline so it
                            // cannot drift out of sync with the player.
                            val knownTracks = (playbackQueue + currentTracks + tracks + localLibrary.values +
                                favorites.values + history.values).associateBy { it.id }
                            playbackQueue = (0 until p.mediaItemCount).map { itemIndex ->
                                val queuedItem = p.getMediaItemAt(itemIndex)
                                val queuedId = queuedItem.mediaId
                                knownTracks[queuedId] ?: Track(
                                    queuedId,
                                    queuedItem.mediaMetadata.title?.toString().orEmpty(),
                                    queuedItem.mediaMetadata.artist?.toString().orEmpty(),
                                    queuedItem.localConfiguration?.uri?.toString().orEmpty(),
                                    queuedItem.mediaMetadata.artworkUri?.toString().orEmpty(),
                                    queuedItem.mediaMetadata.albumTitle?.toString().orEmpty(),
                                    track.source
                                )
                            }
                            saveLastPlayback(p, trackOverride = if (p.currentMediaItem?.mediaId == track.id) track else null)
                            status.text = "У черзі: " + pendingQueueIds.size + " треків"
                            renderTracks(tracks)
                            Toast.makeText(this@MainActivity, "Додано до черги №" + pendingQueueIds.size + ": " + track.name, Toast.LENGTH_SHORT).show()
                    } catch (e: Exception) {
                        status.text = "Не вдалося додати до черги: " + (e.localizedMessage ?: "помилка")
                    }
                }
            }
            val removeQueueButton = Button(this).apply {
                text = "−"
                textSize = 23f
                isAllCaps = false
                minWidth = 0
                minHeight = 0
                setPadding(0, 0, 0, dp(2))
                background = roundedBackground(0xFF142638.toInt(), 0xFF4A91A5.toInt())
                contentDescription = "Прибрати трек з черги відтворення"
                setOnClickListener {
                    val p = controller
                    if (p == null) {
                        Toast.makeText(this@MainActivity, "Програвач ще підключається", Toast.LENGTH_SHORT).show()
                        return@setOnClickListener
                    }
                    val currentIndex = p.currentMediaItemIndex
                    val queuedIndex = (currentIndex + 1 until p.mediaItemCount)
                        .firstOrNull { p.getMediaItemAt(it).mediaId == track.id }
                    if (queuedIndex == null) {
                        Toast.makeText(this@MainActivity, "Цього треку немає в черзі", Toast.LENGTH_SHORT).show()
                        return@setOnClickListener
                    }
                    p.removeMediaItem(queuedIndex)
                    pendingQueueIds.remove(track.id)
                    val knownTracks = (playbackQueue + currentTracks + tracks + localLibrary.values +
                        favorites.values + history.values).associateBy { it.id }
                    playbackQueue = (0 until p.mediaItemCount).map { itemIndex ->
                        val queuedItem = p.getMediaItemAt(itemIndex)
                        val queuedId = queuedItem.mediaId
                        knownTracks[queuedId] ?: Track(
                            queuedId,
                            queuedItem.mediaMetadata.title?.toString().orEmpty(),
                            queuedItem.mediaMetadata.artist?.toString().orEmpty(),
                            queuedItem.localConfiguration?.uri?.toString().orEmpty(),
                            queuedItem.mediaMetadata.artworkUri?.toString().orEmpty(),
                            queuedItem.mediaMetadata.albumTitle?.toString().orEmpty(),
                            track.source
                        )
                    }
                    saveLastPlayback(p)
                    status.text = "У черзі: ${pendingQueueIds.size} треків"
                    renderTracks(tracks)
                    Toast.makeText(this@MainActivity, "Прибрано з черги: " + track.name, Toast.LENGTH_SHORT).show()
                }
            }
            details.addView(label)
            details.addView(artist)
            details.addView(buttons)
            row.addView(number, LinearLayout.LayoutParams(-2, -2))
            row.addView(thumbnail)
            row.addView(details, LinearLayout.LayoutParams(0, -2, 1f))
            val actionColumn = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
            }
            val actionTop = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
            }
            val actionBottom = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
            }
            val settingsButton = Button(this).apply {
                text = "⚙"; textSize = 18f; isAllCaps = false; minWidth = 0; minHeight = 0
                setPadding(0, 0, 0, 0); background = roundedBackground(0xFF142638.toInt(), 0xFF4A91A5.toInt())
                contentDescription = "Редагувати ID, виконавця, назву та обкладинку треку"
                setOnClickListener { showTrackEditor(rawTrack) }
            }
            val moreButton = Button(this).apply {
                text = "⋮"; textSize = 23f; isAllCaps = false; minWidth = 0; minHeight = 0
                setPadding(0, 0, 0, dp(3)); background = roundedBackground(0xFF142638.toInt(), 0xFF4A91A5.toInt())
                contentDescription = "Дії зі списком пісень"
                setOnClickListener { showTrackListActions(track) }
            }
            listOf(queueButton, removeQueueButton, settingsButton, moreButton).forEach { button ->
                button.minWidth = 0
                button.minimumWidth = 0
                button.minHeight = 0
                button.minimumHeight = 0
                button.stateListAnimator = null
            }
            actionTop.addView(queueButton, LinearLayout.LayoutParams(dp(34), dp(38)).apply { rightMargin = dp(3) })
            actionTop.addView(removeQueueButton, LinearLayout.LayoutParams(dp(34), dp(38)).apply { leftMargin = dp(3) })
            actionBottom.addView(settingsButton, LinearLayout.LayoutParams(dp(34), dp(38)).apply { rightMargin = dp(3) })
            actionBottom.addView(moreButton, LinearLayout.LayoutParams(dp(34), dp(38)).apply { leftMargin = dp(3) })
            actionColumn.addView(actionTop)
            actionColumn.addView(actionBottom, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(4) })
            row.addView(actionColumn, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(4) })
            val params = LinearLayout.LayoutParams(-1, -2).apply {
                bottomMargin = dp(9)
            }
            results.addView(row, params)
        }
    }

    private fun sendEqualizerCommand(action: String, band: Int = -1, level: Int = 0, preset: Int = -1) {
        val intent = android.content.Intent(this, MusicService::class.java).apply {
            this.action = action
            putExtra("band", band); putExtra("level", level); putExtra("preset", preset)
        }
        try { startService(intent) } catch (e: Exception) { status.text = "Помилка еквалайзера" }
    }

    private fun openAudioTrackEditor() {
        startActivity(Intent(this, AudioTrackEditorActivity::class.java))
    }

    private fun openStemSeparation() {
        val activePlayer = controller
        resumePlaybackAfterStem = activePlayer?.isPlaying == true
        try {
            activePlayer?.pause()
            startActivityForResult(
                android.content.Intent(this, StemSeparationActivity::class.java),
                STEM_SEPARATION_REQUEST
            )
            closeNavigationDrawer()
        } catch (_: Exception) {
            if (resumePlaybackAfterStem) activePlayer?.play()
            resumePlaybackAfterStem = false
            Toast.makeText(this, "Не вдалося відкрити розділення треків", Toast.LENGTH_LONG).show()
        }
    }

    private fun showSleepTimerDialog() {
        val choices = arrayOf("15 хвилин", "30 хвилин", "45 хвилин", "60 хвилин", "90 хвилин")
        val minutes = intArrayOf(15, 30, 45, 60, 90)
        AlertDialog.Builder(this)
            .setTitle("Таймер сну")
            .setItems(choices) { _, which ->
                sendSleepTimerCommand(MusicService.ACTION_SLEEP_TIMER, minutes[which])
                status.text = "Музика зупиниться через ${minutes[which]} хв."
            }
            .setNeutralButton("Скасувати таймер") { _, _ ->
                sendSleepTimerCommand(MusicService.ACTION_SLEEP_CANCEL)
                status.text = "Таймер сну скасовано"
            }
            .setNegativeButton("Закрити", null)
            .show()
    }

    private fun sendSleepTimerCommand(action: String, minutes: Int = 0) {
        val intent = android.content.Intent(this, MusicService::class.java).apply {
            this.action = action
            putExtra("minutes", minutes)
        }
        try { startService(intent) } catch (_: Exception) { status.text = "Не вдалося налаштувати таймер" }
    }

    private data class EqPreset(val name: String, val levels: IntArray, val custom: Boolean = false)

    private fun builtInEqPresets(): List<EqPreset> = listOf(
        EqPreset("Рок", intArrayOf(500, 400, 100, -100, 300, 500, 600)),
        EqPreset("Метал", intArrayOf(700, 500, 100, -200, 400, 700, 800)),
        EqPreset("Баси", intArrayOf(1000, 800, 400, 100, -100, -200, -300)),
        EqPreset("Вокал", intArrayOf(-300, -100, 100, 500, 600, 400, 100)),
        EqPreset("Високі частоти", intArrayOf(-300, -100, 100, 300, 500, 700, 900)),
        EqPreset("Рівний звук", intArrayOf(0, 0, 0, 0, 0, 0, 0)),
        EqPreset("Classic Rock", intArrayOf(500, 300, -100, -100, 200, 400, 500)),
        EqPreset("Thrash Metal", intArrayOf(800, 500, -200, -300, 400, 700, 600)),
        EqPreset("Death Metal", intArrayOf(900, 600, -300, -200, 500, 800, 700)),
        EqPreset("Power Metal", intArrayOf(600, 400, 100, 200, 500, 600, 700))
    )

    private fun loadCustomEqPresets(): List<EqPreset> {
        return try {
            val array = JSONArray(getSharedPreferences("rockmetal", MODE_PRIVATE).getString("eq_custom_presets", "[]"))
            (0 until array.length()).mapNotNull { index ->
                val item = array.optJSONObject(index) ?: return@mapNotNull null
                val values = item.optJSONArray("levels") ?: return@mapNotNull null
                val count = values.length()
                if (count != 5 && count != 7) return@mapNotNull null
                val oldLevels = IntArray(count) { values.optInt(it) }
                val expanded = if (count == 7) oldLevels else intArrayOf(
                    oldLevels[0], oldLevels[1], oldLevels[1],
                    oldLevels[2], oldLevels[3], oldLevels[3], oldLevels[4]
                )
                EqPreset(item.optString("name", "Мій пресет"), expanded, true)
            }
        } catch (_: Exception) { emptyList() }
    }

    private fun saveCustomEqPresets(presets: List<EqPreset>) {
        val array = JSONArray()
        presets.forEach { preset ->
            val levels = JSONArray()
            preset.levels.forEach { levels.put(it) }
            array.put(JSONObject().put("name", preset.name).put("levels", levels))
        }
        getSharedPreferences("rockmetal", MODE_PRIVATE).edit().putString("eq_custom_presets", array.toString()).apply()
    }

    private fun sendEqualizerCustomLevels(levels: IntArray) {
        val intent = android.content.Intent(this, MusicService::class.java).apply {
            action = MusicService.ACTION_EQ_CUSTOM
            putExtra("levels", levels)
        }
        try { startService(intent) } catch (_: Exception) { }
    }

    private fun sendMonoOutputMode(mode: Int) {
        val safeMode = mode.coerceIn(0, 2)
        getSharedPreferences("rockmetal", MODE_PRIVATE).edit()
            .putInt("eq_mono_output_mode", safeMode)
            .apply()
        val intent = android.content.Intent(this, MusicService::class.java).apply {
            action = MusicService.ACTION_MONO_OUTPUT
            putExtra("mode", safeMode)
        }
        try { startService(intent) }
        catch (_: Exception) { status.text = "Не вдалося змінити режим моно" }
    }

    private fun restoreMonoOutputMode() {
        val mode = getSharedPreferences("rockmetal", MODE_PRIVATE)
            .getInt("eq_mono_output_mode", 0).coerceIn(0, 2)
        val intent = android.content.Intent(this, MusicService::class.java).apply {
            action = MusicService.ACTION_MONO_OUTPUT
            putExtra("mode", mode)
        }
        try { startService(intent) } catch (_: Exception) { }
    }

    private fun restoreSavedEqualizerSettings() {
        val prefs = getSharedPreferences("rockmetal", MODE_PRIVATE)
        if (!prefs.contains("eq_enabled")) return
        if (!prefs.getBoolean("eq_enabled", true)) {
            sendEqualizerCommand(MusicService.ACTION_EQ_DISABLE)
            return
        }
        val levels = prefs.getString("eq_band_levels", null)?.split(",")
            ?.mapNotNull { it.toIntOrNull() }?.takeIf { it.size == 7 }?.toIntArray()
        if (levels != null) sendEqualizerCustomLevels(levels)
    }

    private fun showEqualizerDialog() {
        val layout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(10), dp(18), dp(8)) }
        val allPresets = builtInEqPresets() + loadCustomEqPresets()
        val eqPrefs = getSharedPreferences("rockmetal", MODE_PRIVATE)
        var selectedPresetName = eqPrefs.getString("eq_selected_preset", "Рок") ?: "Рок"
        var bassBoostEnabled = eqPrefs.getBoolean("eq_bass_boost", false)
        var trebleBoostEnabled = eqPrefs.getBoolean("eq_treble_boost", false)
        val savedBandLevels = eqPrefs.getString("eq_band_levels", null)?.split(",")
            ?.mapNotNull { it.toIntOrNull() }?.takeIf { it.size == 7 }?.toIntArray()
        val presetPicker = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, allPresets.map { it.name })
        }
        layout.addView(TextView(this).apply { text = "ГОТОВІ ТА ЗБЕРЕЖЕНІ ПРЕСЕТИ"; textSize = 11f; setTextColor(0xFFFF8057.toInt()) })
        val boostRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        fun styleBoostButton(button: Button, enabled: Boolean, label: String) {
            button.text = "$label  ${if (enabled) "ON" else "OFF"}"
            button.setTextColor(if (enabled) 0xFF07121D.toInt() else 0xFFE0E0E0.toInt())
            button.background = roundedBackground(if (enabled) 0xFF35D6A0.toInt() else 0xFF182536.toInt(), if (enabled) 0xFF8BFFE0.toInt() else 0xFF496174.toInt())
        }
        val bassBoostButton = Button(this).apply { isAllCaps = false; textSize = 12f; setPadding(dp(4), 0, dp(4), 0) }
        val trebleBoostButton = Button(this).apply { isAllCaps = false; textSize = 12f; setPadding(dp(4), 0, dp(4), 0) }
        styleBoostButton(bassBoostButton, bassBoostEnabled, "БАС +")
        styleBoostButton(trebleBoostButton, trebleBoostEnabled, "ТРЕБЛ +")
        boostRow.addView(bassBoostButton, LinearLayout.LayoutParams(0, dp(42), 1f).apply { rightMargin = dp(5) })
        boostRow.addView(trebleBoostButton, LinearLayout.LayoutParams(0, dp(42), 1f).apply { leftMargin = dp(5) })
        layout.addView(boostRow)

        val monoRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(5), 0, dp(5))
        }
        monoRow.addView(TextView(this).apply {
            text = "ЗВЕДЕННЯ КАНАЛІВ"
            textSize = 11f
            setTextColor(0xFFFF8057.toInt())
        }, LinearLayout.LayoutParams(0, -2, 1f))
        val monoOutputPicker = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@MainActivity,
                android.R.layout.simple_spinner_dropdown_item,
                listOf("Стерео", "Моно → лівий", "Моно → правий")
            )
            setSelection(eqPrefs.getInt("eq_mono_output_mode", 0).coerceIn(0, 2))
        }
        monoRow.addView(monoOutputPicker, LinearLayout.LayoutParams(dp(160), dp(44)))
        monoOutputPicker.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {}
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) {
                sendMonoOutputMode(position)
            }
        }
        layout.addView(monoRow)
        layout.addView(presetPicker)
        val names = listOf("60 Гц · Саббас", "150 Гц · Бас", "400 Гц · Нижня середина", "1 кГц · Середина", "2,4 кГц · Присутність", "6 кГц · Верхня середина", "15 кГц · Високі")
        val sliders = ArrayList<SeekBar>()
        names.forEachIndexed { index, name ->
            val label = TextView(this).apply { text = "$name: 0 dB"; textSize = 12f; setTextColor(0xFFE0E0E0.toInt()) }
            val seek = SeekBar(this).apply {
                max = 30; progress = 15
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(bar: SeekBar?, progress: Int, fromUser: Boolean) {
                        label.text = "$name: ${if (progress > 15) "+" else ""}${progress - 15} dB"
                        if (fromUser) {
                            val levels = IntArray(7) { (sliders.getOrNull(it)?.progress?.minus(15) ?: 0) * 100 }
                            levels[index] = (progress - 15) * 100
                            eqPrefs.edit().putString("eq_band_levels", levels.joinToString(",")).putBoolean("eq_enabled", true).apply()
                            sendEqualizerCommand(MusicService.ACTION_EQ_BAND, band = index, level = levels[index])
                        }
                    }
                    override fun onStartTrackingTouch(bar: SeekBar?) {}
                    override fun onStopTrackingTouch(bar: SeekBar?) {}
                })
            }
            sliders.add(seek); layout.addView(label); layout.addView(seek)
        }
        fun adjustedPresetLevels(preset: EqPreset): IntArray = preset.levels.copyOf().also { levels ->
            if (bassBoostEnabled) levels[0] = (levels[0] + 500).coerceAtMost(1500)
            if (trebleBoostEnabled) levels[6] = (levels[6] + 500).coerceAtMost(1500)
        }
        fun applyPreset(preset: EqPreset) {
            selectedPresetName = preset.name
            val levels = adjustedPresetLevels(preset)

            // Update the visible seven-band controls explicitly. Do not rely on
            // Spinner/SeekBar callbacks to synchronize the UI after a preset change.
            eqPrefs.edit()
                .putString("eq_selected_preset", selectedPresetName)
                .putString("eq_band_levels", levels.joinToString(","))
                .putBoolean("eq_enabled", true)
                .apply()
            levels.forEachIndexed { index, level ->
                val progress = (level / 100 + 15).coerceIn(0, 30)
                sliders[index].progress = progress
            }

            // Always send the exact levels represented by the selected preset.
            // This avoids a second, separately maintained preset-index mapping in
            // MusicService from applying values that differ from the UI.
            sendEqualizerCustomLevels(levels)
        }
        fun refreshBoosts() {
            styleBoostButton(bassBoostButton, bassBoostEnabled, "БАС +")
            styleBoostButton(trebleBoostButton, trebleBoostEnabled, "ТРЕБЛ +")
            val selected = allPresets.getOrNull(presetPicker.selectedItemPosition) ?: allPresets.firstOrNull { it.name == selectedPresetName } ?: allPresets.firstOrNull()
            if (selected != null) applyPreset(selected)
        }
        bassBoostButton.setOnClickListener {
            bassBoostEnabled = !bassBoostEnabled
            eqPrefs.edit().putBoolean("eq_bass_boost", bassBoostEnabled).apply()
            refreshBoosts()
        }
        trebleBoostButton.setOnClickListener {
            trebleBoostEnabled = !trebleBoostEnabled
            eqPrefs.edit().putBoolean("eq_treble_boost", trebleBoostEnabled).apply()
            refreshBoosts()
        }
        // Restore the last manually adjusted levels first. The Spinner may dispatch
        // its initial selection callback as soon as it is attached; applying the
        // saved values afterwards would overwrite the selected preset and leave
        // the visible sliders at stale (often centered) positions.
        if (savedBandLevels != null) {
            savedBandLevels.forEachIndexed { index, level -> sliders[index].progress = (level / 100 + 15).coerceIn(0, 30) }
            sendEqualizerCustomLevels(savedBandLevels)
        }
        presetPicker.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {}
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) {
                allPresets.getOrNull(position)?.let { applyPreset(it) }
            }
        }
        // Set the selected item only after the listener is installed, so every
        // selection change is guaranteed to pass through applyPreset().
        presetPicker.setSelection(allPresets.indexOfFirst { it.name == selectedPresetName }.takeIf { it >= 0 } ?: 0)
        layout.addView(Button(this).apply {
            text = "＋ ЗБЕРЕГТИ СВІЙ ПРЕСЕТ"; isAllCaps = false
            setOnClickListener {
                val nameInput = EditText(this@MainActivity).apply { hint = "Назва пресета"; setSingleLine(true) }
                AlertDialog.Builder(this@MainActivity).setTitle("Зберегти налаштування").setView(nameInput)
                    .setPositiveButton("ЗБЕРЕГТИ") { _, _ ->
                        val name = nameInput.text.toString().trim().ifBlank { "Мій пресет ${loadCustomEqPresets().size + 1}" }
                        val levels = IntArray(7) { (sliders[it].progress - 15) * 100 }
                        val customs = loadCustomEqPresets().toMutableList()
                        val existing = customs.indexOfFirst { it.name.equals(name, ignoreCase = true) }
                        val preset = EqPreset(name, levels, true)
                        if (existing >= 0) customs[existing] = preset else customs.add(preset)
                        saveCustomEqPresets(customs)
                        Toast.makeText(this@MainActivity, "Пресет «$name» збережено", Toast.LENGTH_SHORT).show()
                        showEqualizerDialog()
                    }.setNegativeButton("СКАСУВАТИ", null).show()
            }
        })
        layout.addView(Button(this).apply {
            text = "ВИДАЛИТИ МІЙ ПРЕСЕТ"; isAllCaps = false
            setOnClickListener {
                val selected = allPresets.getOrNull(presetPicker.selectedItemPosition)
                if (selected == null || !selected.custom) {
                    Toast.makeText(this@MainActivity, "Спочатку обери власний пресет", Toast.LENGTH_SHORT).show()
                } else {
                    saveCustomEqPresets(loadCustomEqPresets().filterNot { it.name == selected.name })
                    Toast.makeText(this@MainActivity, "Пресет видалено", Toast.LENGTH_SHORT).show()
                    showEqualizerDialog()
                }
            }
        })
        AlertDialog.Builder(this).setTitle("Еквалайзер").setView(layout)
            .setPositiveButton("ГОТОВО", null)
            .setNeutralButton("ВИМКНУТИ") { _, _ ->
                eqPrefs.edit().putBoolean("eq_enabled", false).apply()
                sendEqualizerCommand(MusicService.ACTION_EQ_DISABLE)
            }
            .show()
    }

    private fun openVideoPicker() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply { addCategory(Intent.CATEGORY_OPENABLE); type = "video/*"; putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION) }
        try { startActivityForResult(intent, VIDEO_PICK_REQUEST) } catch (_: Exception) { Toast.makeText(this, "Не вдалося відкрити вибір відео", Toast.LENGTH_SHORT).show() }
    }

    private fun openAudioPicker() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "audio/*"
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        }
        try { startActivityForResult(intent, AUDIO_PICK_REQUEST) }
        catch (_: Exception) { Toast.makeText(this, "Не вдалося відкрити вибір файлів", Toast.LENGTH_SHORT).show() }
    }

    private fun openAudioFolderPicker() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        }
        try { startActivityForResult(intent, FOLDER_PICK_REQUEST) }
        catch (_: Exception) { Toast.makeText(this, "Не вдалося відкрити вибір папки", Toast.LENGTH_SHORT).show() }
    }

    private fun importAudioFolder(treeUri: Uri) {
        Thread({
            var added = 0
            var scanned = 0
            val extensions = setOf("mp3", "m4a", "aac", "flac", "wav", "ogg", "opus", "wma")
            fun visit(folder: DocumentFile, depth: Int) {
                if (depth > 8 || scanned >= 500) return
                val children = try { folder.listFiles() } catch (_: Exception) { emptyArray() }
                for (child in children) {
                    if (scanned >= 500) break
                    scanned++
                    if (child.isDirectory) visit(child, depth + 1)
                    else if (child.isFile) {
                        val name = child.name.orEmpty()
                        if (name.substringAfterLast('.', "").lowercase(java.util.Locale.ROOT) in extensions) {
                            val key = "local:${child.uri}"
                            if (!localLibrary.containsKey(key)) {
                                try { localLibrary[key] = readLocalTrack(child.uri, name); added++ } catch (_: Exception) { }
                            }
                        }
                    }
                }
            }
            try { visit(DocumentFile.fromTreeUri(this, treeUri) ?: throw IllegalStateException("Папку не відкрито"), 0) } catch (_: Exception) { }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                saveLocalLibrary()
                status.text = "Додано з папки: $added"
                showLocalLibrary()
                Toast.makeText(this, "Додано аудіофайлів: $added", Toast.LENGTH_LONG).show()
            }
        }, "import-audio-folder").start()
    }

    private fun sortLocalLibrary(mode: Int) {
        val sorted = when (mode) {
            0 -> localLibrary.values.sortedBy { it.name.lowercase(java.util.Locale.ROOT) }
            1 -> localLibrary.values.sortedBy { it.artist.lowercase(java.util.Locale.ROOT) }
            2 -> localLibrary.values.sortedBy { it.album.lowercase(java.util.Locale.ROOT) }
            else -> localLibrary.values.toList()
        }
        localLibrary.clear()
        sorted.forEach { localLibrary[it.id] = it }
        saveLocalLibrary()
        showLocalLibrary()
    }

    private fun moveLocalTrack(track: Track, direction: Int) {
        val ordered = localLibrary.values.toMutableList()
        val index = ordered.indexOfFirst { it.id == track.id }
        val target = index + direction
        if (index !in ordered.indices || target !in ordered.indices) return
        val moved = ordered.removeAt(index)
        ordered.add(target, moved)
        localLibrary.clear()
        ordered.forEach { localLibrary[it.id] = it }
        saveLocalLibrary()
        showLocalLibrary()
    }

    private fun showTrackListActions(track: Track) {
        val options = if (track.id.startsWith("local:")) arrayOf("Перемістити вище", "Перемістити нижче", "Видалити зі списку", "Видалити файл з телефона")
            else arrayOf("Видалити зі списку")
        AlertDialog.Builder(this).setTitle(track.name).setItems(options) { _, which ->
            when (options[which]) {
                "Перемістити вище" -> moveLocalTrack(track, -1)
                "Перемістити нижче" -> moveLocalTrack(track, 1)
                "Видалити зі списку" -> {
                    if (track.id.startsWith("local:")) {
                        localLibrary.remove(track.id); saveLocalLibrary(); showLocalLibrary()
                    } else {
                        currentTracks = currentTracks.filterNot { it.id == track.id }
                        playbackQueue = playbackQueue.filterNot { it.id == track.id }
                        renderTracks(currentTracks)
                    }
                }
                "Видалити файл з телефона" -> AlertDialog.Builder(this)
                    .setTitle("Видалити файл?")
                    .setMessage("Файл «${track.name}» буде видалено з пам’яті телефона, а не лише зі списку. Цю дію не можна скасувати.")
                    .setNegativeButton("СКАСУВАТИ", null)
                    .setPositiveButton("ВИДАЛИТИ ФАЙЛ") { _, _ ->
                        Thread({
                            val deleted = try { contentResolver.delete(Uri.parse(track.preview), null, null) > 0 } catch (_: Exception) { false }
                            runOnUiThread {
                                if (deleted) {
                                    localLibrary.remove(track.id); saveLocalLibrary(); showLocalLibrary()
                                    Toast.makeText(this, "Файл видалено з телефона", Toast.LENGTH_SHORT).show()
                                } else Toast.makeText(this, "Не вдалося видалити файл. Можливо, провайдер не дозволяє видалення.", Toast.LENGTH_LONG).show()
                            }
                        }, "delete-local-audio").start()
                    }.show()
            }
        }.setNegativeButton("ЗАКРИТИ", null).show()
    }


    // Give Media3 an explicit extractor hint for files selected through Android's
    // Storage Access Framework. Some document providers return a generic MIME type,
    // which can make valid WAV/MP3 files fail format sniffing.
    private fun audioMimeTypeForTrack(track: Track): String? {
        if (!track.id.startsWith("local:")) return null
        val uri = Uri.parse(track.preview)
        val providerMime = try { contentResolver.getType(uri)?.lowercase(java.util.Locale.ROOT) } catch (_: Exception) { null }
        val displayName = (try {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0).orEmpty() else ""
            }
        } catch (_: Exception) { null }).orEmpty()
        val extension = displayName.substringAfterLast('.', "").lowercase(java.util.Locale.ROOT)
            .ifBlank { uri.lastPathSegment.orEmpty().substringAfterLast('.', "").lowercase(java.util.Locale.ROOT) }
        val inferred = when (extension) {
            "wav", "wave" -> "audio/wav"
            "mp3" -> "audio/mpeg"
            "m4a", "m4b", "mp4" -> "audio/mp4"
            "aac" -> "audio/aac"
            "flac" -> "audio/flac"
            "ogg", "oga", "opus" -> "audio/ogg"
            else -> null
        }
        // The document provider may report a generic or stale MIME type for
        // ACTION_CREATE_DOCUMENT exports. The actual file extension is the
        // reliable format signal for our own WAV/MP3/M4A exports, so prefer it.
        val mime = inferred ?: providerMime?.takeIf {
            it.startsWith("audio/") && it != "audio/*"
        }
        return when (mime) {
            "audio/x-wav", "audio/wave", "audio/vnd.wave" -> "audio/wav"
            "audio/mp3", "audio/x-mp3" -> "audio/mpeg"
            "audio/x-m4a" -> "audio/mp4"
            else -> mime
        }
    }

    private fun buildTrackMediaItem(track: Track): MediaItem {
        val metadata = MediaMetadata.Builder()
            .setTitle(track.name)
            .setArtist(track.artist)
            .setAlbumTitle(track.album)
            .apply { if (track.artwork.isNotBlank()) setArtworkUri(Uri.parse(track.artwork)) }
            .build()
        return MediaItem.Builder()
            .setMediaId(track.id)
            .setUri(track.preview)
            .apply { if (track.id.startsWith("video:")) { val mime = try { contentResolver.getType(Uri.parse(track.preview)) } catch (_: Exception) { null }; setMimeType(mime?.takeIf { it.startsWith("video/") } ?: "video/mp4") } else audioMimeTypeForTrack(track)?.let { setMimeType(it) } }
            .setMediaMetadata(metadata)
            .build()
    }

    private fun readLocalTrack(uri: Uri, displayName: String): Track {
        var title = displayName.substringBeforeLast('.', displayName).trim().ifBlank { displayName }
        var artist = ""
        var album = ""
        var embeddedArtwork = ""
        val retriever = android.media.MediaMetadataRetriever()
        try {
            retriever.setDataSource(this, uri)
            artist = retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_ARTIST).orEmpty().trim()
            title = retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_TITLE).orEmpty().trim().ifBlank { title }
            album = retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_ALBUM).orEmpty().trim()

            // Artwork explicitly embedded in the local audio file is authoritative.
            // Persist it in the app cache so the player, queue and notification can
            // all load the same image without asking an online catalog.
            val picture = retriever.embeddedPicture
            if (picture != null && picture.isNotEmpty() && picture.size <= 12 * 1024 * 1024) {
                val digest = java.security.MessageDigest.getInstance("SHA-256")
                    .digest(uri.toString().toByteArray(Charsets.UTF_8))
                    .joinToString("") { "%02x".format(it) }
                val artworkDirectory = java.io.File(cacheDir, "embedded_album_artwork").apply { mkdirs() }
                val artworkFile = java.io.File(artworkDirectory, "$digest.jpg")
                if (!artworkFile.exists() || artworkFile.length() != picture.size.toLong()) {
                    artworkFile.writeBytes(picture)
                }
                embeddedArtwork = Uri.fromFile(artworkFile).toString()
            }
        } catch (_: Exception) {
        } finally {
            try { retriever.release() } catch (_: Exception) {}
        }
        if (artist.isBlank() || artist.equals("unknown", true) || album.isBlank() || album.equals("unknown", true)) {
            val clean = displayName.substringBeforeLast('.', displayName)
                .replace(Regex("^\\[?\\d{1,3}\\]?\\s*[-_. ]*"), "")
            val parts = clean.split(Regex("\\s+-\\s+")).map { it.trim() }.filter { it.isNotBlank() }
            if (parts.size >= 3) {
                if (artist.isBlank() || artist.equals("unknown", true)) artist = parts.first().replace(Regex("^\\[?\\d{1,3}\\]?\\s*"), "")
                if (album.isBlank() || album.equals("unknown", true)) album = parts[1]
                if (title.isBlank() || title == displayName.substringBeforeLast('.', displayName)) title = parts.last()
            } else if (parts.size == 2) {
                if (artist.isBlank() || artist.equals("unknown", true)) artist = parts[0].replace(Regex("^\\[?\\d{1,3}\\]?\\s*"), "")
                if (title.isBlank()) title = parts[1]
            }
        }
        if (artist.isBlank() || artist.equals("unknown", true)) artist = "Невідомий виконавець"
        return Track("local:$uri", title, artist, uri.toString(), embeddedArtwork, album)
    }

    private fun updateAudioInfo(track: Track) {
        var bitrate = ""
        var format = ""
        var year = ""
        var album = track.album.trim()
        if (track.id.startsWith("local:")) {
            val retriever = android.media.MediaMetadataRetriever()
            try {
                retriever.setDataSource(this, Uri.parse(track.preview))
                val raw = retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_BITRATE)?.toLongOrNull()
                if (raw != null && raw > 0) bitrate = "${raw / 1000} kbps"
                format = retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_MIMETYPE).orEmpty()
                if (album.isBlank()) album = retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_ALBUM).orEmpty().trim()
                year = retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_YEAR).orEmpty().take(4)
            } catch (_: Exception) {} finally { try { retriever.release() } catch (_: Exception) {} }
        }
        val manualMetadata = manualTrackEdits().optJSONObject(track.id) ?: JSONObject()
        album = manualMetadata.optString("album", album).trim().ifBlank { album }
        year = manualMetadata.optString("year", year).trim().take(4).ifBlank { year }

        if (format.isBlank()) format = when {
            track.preview.contains(".mp3", true) -> "MP3"
            track.preview.contains(".m4a", true) || track.preview.contains(".aac", true) -> "AAC"
            track.preview.contains(".flac", true) -> "FLAC"
            track.preview.contains(".ogg", true) -> "OGG"
            track.preview.contains(".wav", true) -> "WAV"
            else -> "аудіо"
        } else format = when {
            format.contains("mpeg", true) -> "MP3"
            format.contains("aac", true) || format.contains("mp4", true) -> "AAC"
            format.contains("flac", true) -> "FLAC"
            format.contains("ogg", true) -> "OGG"
            format.contains("wav", true) -> "WAV"
            else -> format.substringAfter("/").uppercase()
        }
        val info = listOf(format, bitrate).filter { it.isNotBlank() }.joinToString(" • ")
        val albumInfo = album.ifBlank { "альбом невідомий" }
        val yearInfo = year.ifBlank { "рік невідомий" }
        val tickerText = "${track.artist}  •  ${track.name}  •  Альбом: ${albumInfo}  •  ${yearInfo}  •  ${info.ifBlank { "якість невідома" }}"
        if (audioInfoTicker.text.toString() != tickerText) audioInfoTicker.text = tickerText
        if (!audioInfoTicker.isSelected) audioInfoTicker.isSelected = true
        if (track.id.startsWith("local:") && (album.isBlank() || year.isBlank() || year == "0000")) {
            lookupAlbumAndYear(track, album, year, format, bitrate)
        }
    }

    private fun lookupAlbumAndYear(track: Track, knownAlbum: String, knownYear: String, format: String, bitrate: String) {
        val requestId = coverRequestId
        thumbnailExecutor.execute {
            var foundAlbum = knownAlbum
            var foundYear = knownYear
            try {
                fun fetchJson(url: String): JSONObject {
                    val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                        connectTimeout = 10000
                        readTimeout = 10000
                        requestMethod = "GET"
                        setRequestProperty("User-Agent", "RockMetalHunter/1.3.8 (Android; album metadata lookup)")
                        setRequestProperty("Accept", "application/json")
                    }
                    return try {
                        val stream = if (conn.responseCode in 200..299) conn.inputStream else conn.errorStream
                        JSONObject(stream?.bufferedReader()?.use { it.readText() } ?: "{}")
                    } finally { conn.disconnect() }
                }

                fun clean(value: String): String = Normalizer.normalize(value.lowercase(), Normalizer.Form.NFD)
                    .replace(Regex("\\p{M}+"), "")
                    .replace(Regex("\\(.*?\\)|\\[.*?\\]"), " ")
                    .replace(Regex("[^\\p{L}\\p{N}]+"), " ")
                    .replace(Regex("\\s+"), " ").trim()

                fun similarity(a: String, b: String): Int {
                    val x = clean(a)
                    val y = clean(b)
                    if (x.isBlank() || y.isBlank()) return 0
                    if (x == y) return 20
                    if (x.contains(y) || y.contains(x)) return 10
                    val xs = x.split(" ").toSet()
                    val ys = y.split(" ").toSet()
                    val common = xs.intersect(ys).size
                    return if (common == 0) 0 else (common * 12 / maxOf(xs.size, ys.size)).coerceAtMost(9)
                }

                val artist = track.artist.trim()
                val title = track.name.trim()
                val titleVariants = linkedSetOf(title, title.replace(Regex("\\s*[-–—:]\\s*"), " "), title.replace(Regex("\\s*\\(.*?\\)"), "").trim())
                val artistVariants = linkedSetOf(artist, artist.substringBefore(" feat.", artist), artist.substringBefore(" ft.", artist))
                val queries = linkedSetOf<String>()
                for (a in artistVariants.filter { it.isNotBlank() }) {
                    for (t in titleVariants.filter { it.isNotBlank() }) {
                        queries.add("recording:\"$t\" AND artist:\"$a\"")
                        queries.add("\"$t\" AND artist:\"$a\"")
                        queries.add("$t AND artist:$a")
                    }
                }
                if (artist.isNotBlank() && knownAlbum.isNotBlank()) {
                    queries.add("release:\"$knownAlbum\" AND artist:\"$artist\"")
                }

                var bestMusicBrainzScore = -1
                for (query in queries.take(10)) {
                    val url = "https://musicbrainz.org/ws/2/recording/?query=${URLEncoder.encode(query, "UTF-8")}&fmt=json&inc=releases+artist-credits&limit=100"
                    val recordings = fetchJson(url).optJSONArray("recordings") ?: continue
                    for (i in 0 until recordings.length()) {
                        val rec = recordings.optJSONObject(i) ?: continue
                        val recTitle = rec.optString("title", "")
                        val titleScore = similarity(title, recTitle)
                        if (titleScore < 10) continue
                        val credits = rec.optJSONArray("artist-credit")
                        val creditedArtist = buildString {
                            if (credits != null) for (k in 0 until credits.length()) {
                                val item = credits.optJSONObject(k)
                                append(item?.optJSONObject("artist")?.optString("name", "").orEmpty())
                                append(item?.optString("name", "").orEmpty())
                            }
                        }
                        val artistScore = similarity(artist, creditedArtist)
                        if (artistScore < 8) continue
                        val releases = rec.optJSONArray("releases") ?: continue
                        for (j in 0 until releases.length()) {
                            val rel = releases.optJSONObject(j) ?: continue
                            val relTitle = rel.optString("title", "").trim()
                            val date = rel.optString("date", "")
                            if (relTitle.isBlank()) continue
                            var score = titleScore + artistScore
                            if (knownAlbum.isNotBlank()) score += similarity(knownAlbum, relTitle)
                            if (date.matches(Regex("\\d{4}.*"))) score += 3
                            if (rel.optString("status", "").equals("Official", true)) score += 2
                            if (score > bestMusicBrainzScore) {
                                bestMusicBrainzScore = score
                                foundAlbum = relTitle
                                if (date.length >= 4 && date.take(4).all { it.isDigit() }) foundYear = date.take(4)
                            }
                        }
                    }
                    if (bestMusicBrainzScore >= 45 && foundAlbum.isNotBlank() && foundYear.isNotBlank()) break
                }

                // Deezer returns album release dates and is a useful independent cross-check.
                if (foundAlbum.isBlank() || foundYear.isBlank()) {
                    var bestDeezerScore = -1
                    val deezerQueries = linkedSetOf("$artist $title", "\"$title\" $artist", "$title $artist")
                    for (query in deezerQueries) {
                        val encoded = URLEncoder.encode(query, "UTF-8")
                        val data = fetchJson("https://api.deezer.com/search/track?q=$encoded&limit=100").optJSONArray("data") ?: continue
                        for (i in 0 until data.length()) {
                            val item = data.optJSONObject(i) ?: continue
                            val a = item.optJSONObject("artist")?.optString("name", "").orEmpty()
                            val t = item.optString("title", "")
                            val albumObj = item.optJSONObject("album") ?: continue
                            val albumName = albumObj.optString("title", "").trim()
                            var score = similarity(artist, a) + similarity(title, t)
                            if (knownAlbum.isNotBlank()) score += similarity(knownAlbum, albumName)
                            if (score > bestDeezerScore && score >= 28) {
                                bestDeezerScore = score
                                if (foundAlbum.isBlank()) foundAlbum = albumName
                                if (foundYear.isBlank()) {
                                    val date = item.optString("release_date", "")
                                    if (date.length >= 4 && date.take(4).all { it.isDigit() }) foundYear = date.take(4)
                                }
                            }
                        }
                        if (foundAlbum.isNotBlank() && foundYear.isNotBlank()) break
                    }
                }

                // Apple Search API is a final fallback for tracks missing from the other catalogs.
                if (foundAlbum.isBlank() || foundYear.isBlank()) {
                    var bestAppleScore = -1
                    for (query in linkedSetOf("$artist $title", "\"$title\" $artist")) {
                        val encoded = URLEncoder.encode(query, "UTF-8")
                        val items = fetchJson("https://itunes.apple.com/search?term=$encoded&entity=song&limit=100").optJSONArray("results") ?: continue
                        for (i in 0 until items.length()) {
                            val item = items.optJSONObject(i) ?: continue
                            val a = item.optString("artistName", "")
                            val t = item.optString("trackName", "")
                            var score = similarity(artist, a) + similarity(title, t)
                            val albumName = item.optString("collectionName", "").trim()
                            if (knownAlbum.isNotBlank()) score += similarity(knownAlbum, albumName)
                            if (score > bestAppleScore && score >= 28) {
                                bestAppleScore = score
                                if (foundAlbum.isBlank()) foundAlbum = albumName
                                if (foundYear.isBlank()) {
                                    val date = item.optString("releaseDate", "")
                                    if (date.length >= 4 && date.take(4).all { it.isDigit() }) foundYear = date.take(4)
                                }
                            }
                        }
                        if (foundAlbum.isNotBlank() && foundYear.isNotBlank()) break
                    }
                }
            } catch (_: Exception) {}

            if (foundAlbum.isNotBlank() || foundYear.isNotBlank()) {
                val finalAlbum = foundAlbum
                val finalYear = foundYear
                runOnUiThread {
                    if (requestId == coverRequestId) {
                        val manual = manualTrackEdits().optJSONObject(track.id) ?: JSONObject()
                        val displayAlbum = manual.optString("album", finalAlbum).trim().ifBlank { finalAlbum }
                        val displayYear = manual.optString("year", finalYear).trim().take(4).ifBlank { finalYear }
                        val albumText = displayAlbum.ifBlank { "альбом невідомий" }
                        val yearText = displayYear.ifBlank { "рік невідомий" }
                        val info = listOf(format, bitrate).filter { it.isNotBlank() }.joinToString(" • ")
                        val tickerText = "${track.artist}  •  ${track.name}  •  Альбом: $albumText  •  $yearText  •  ${info.ifBlank { "якість невідома" }}"
                        if (audioInfoTicker.text.toString() != tickerText) audioInfoTicker.text = tickerText
                        if (!audioInfoTicker.isSelected) audioInfoTicker.isSelected = true
                    }
                    if (track.id.startsWith("local:") && finalAlbum.isNotBlank()) {
                        val manualAlbum = manualTrackEdits().optJSONObject(track.id)?.optString("album").orEmpty().trim()
                        localLibrary[track.id] = track.copy(album = manualAlbum.ifBlank { finalAlbum })
                        saveLocalLibrary()
                    }
                }
            }
        }
    }

    private fun findLocalAlbumArtwork(track: Track) {
        val requestId = ++coverRequestId
        coverImage.setImageResource(android.R.drawable.ic_media_play)
        thumbnailExecutor.execute {
            try {
                var artwork = ""
                var artistPhotoFallback = false
                val artist = track.artist.trim()
                val title = track.name.trim()
                val album = track.album.trim()
                fun getJson(url: String, timeoutMs: Int = 6500): JSONObject {
                    val connection = (URL(url).openConnection() as HttpURLConnection).apply {
                        connectTimeout = timeoutMs; readTimeout = timeoutMs + 1000; requestMethod = "GET"
                        setRequestProperty("User-Agent", "RockMetalHunter/1.4 Android")
                        setRequestProperty("Accept", "application/json")
                    }
                    return try {
                        val code = connection.responseCode
                        val stream = if (code in 200..299) connection.inputStream else connection.errorStream
                        JSONObject(stream?.bufferedReader()?.use { it.readText() } ?: "{}")
                    } finally { connection.disconnect() }
                }
                // Fold accents before matching artist names: Ill Niño and Ill Nino
                // must resolve to the same catalog artist across Apple, Deezer and MusicBrainz.
                fun clean(value: String): String {
                    val folded = java.text.Normalizer.normalize(
                        value.lowercase(java.util.Locale.ROOT),
                        java.text.Normalizer.Form.NFD
                    ).replace(Regex("\\p{M}+"), "")
                    return folded
                        .replace(Regex("\\(.*?\\)|\\[.*?\\]"), " ")
                        .replace(Regex("[^\\p{L}\\p{N}]+"), " ")
                        .replace(Regex("\\s+"), " ").trim()
                }
                fun score(a: String, t: String, al: String): Int {
                    val ca = clean(a); val ct = clean(t); val cal = clean(al)
                    val qa = clean(artist); val qt = clean(title); val qal = clean(album)

                    // Artwork must belong to the exact artist. Substring matches such
                    // as "Korn & Chat" for "Korn" are not valid artist matches.
                    if (qa.isNotBlank() && ca != qa) return -100

                    // When the track or album is known, require an exact normalized
                    // metadata match. A shared word is not enough to identify artwork.
                    if (qt.isNotBlank() && ct != qt) return -100
                    if (qal.isNotBlank() && cal != qal) return -100

                    var value = if (qa.isNotBlank()) 20 else 0
                    if (qt.isNotBlank()) value += 30
                    if (qal.isNotBlank()) value += 30
                    return value
                }

                // Reuse verified results and short-lived negative results to avoid repeating
                // catalog requests whenever the same local track is reopened.
                val artworkPrefs = getSharedPreferences("artwork_search_cache", MODE_PRIVATE)
                val cacheDigest = java.security.MessageDigest.getInstance("SHA-256")
                    .digest("${clean(artist)}|${clean(album)}|${clean(title)}".toByteArray(Charsets.UTF_8))
                    .joinToString("") { "%02x".format(it) }
                val cacheValue = artworkPrefs.getString("result_$cacheDigest", null)
                val cacheAge = System.currentTimeMillis() - artworkPrefs.getLong("time_$cacheDigest", 0L)
                val cacheTtl = if (cacheValue == "none") 6L * 60L * 60L * 1000L else 14L * 24L * 60L * 60L * 1000L
                if (!cacheValue.isNullOrBlank() && cacheAge in 0..cacheTtl) {
                    if (cacheValue == "none") {
                        runOnUiThread {
                            if (requestId == coverRequestId) status.text = "Обкладинку не знайдено для ${track.artist} — ${track.name}"
                        }
                    } else {
                        val cachedArtistPhoto = cacheValue.startsWith("artist:")
                        val cachedUrl = cacheValue.substringAfter(":")
                        runOnUiThread {
                            if (requestId == coverRequestId) {
                                loadCover(cachedUrl)
                                if (cachedArtistPhoto) status.text = "Обкладинку не знайдено — використано фото гурту ${track.artist}"
                            }
                            localLibrary[track.id] = track.copy(artwork = cachedUrl)
                            saveLocalLibrary()
                        }
                    }
                    return@execute
                }

                // Apple album search is most reliable when local tags contain an album name.
                if (artist.isNotBlank() && album.isNotBlank()) {
                    val q = URLEncoder.encode("$artist $album", "UTF-8")
                    val items = getJson("https://itunes.apple.com/search?term=$q&entity=album&limit=60").optJSONArray("results") ?: JSONArray()
                    var best = -1
                    for (i in 0 until items.length()) {
                        val item = items.optJSONObject(i) ?: continue
                        val candidateArtist = item.optString("artistName", "")
                        val candidateAlbum = item.optString("collectionName", "")
                        val image = item.optString("artworkUrl100", "").replace("100x100bb", "600x600bb")
                        val candidateScore = score(candidateArtist, "", candidateAlbum)
                        if (image.isNotBlank() && candidateScore > best) { best = candidateScore; artwork = image }
                    }
                    if (best < 28) artwork = ""
                }

                // Then search exact artist + track, keeping only strong metadata matches.
                if (artwork.isBlank() && artist.isNotBlank() && title.isNotBlank()) {
                    val queries = linkedSetOf("$artist $title", "\"$title\" $artist")
                    var best = -1
                    for (term in queries) {
                        val q = URLEncoder.encode(term, "UTF-8")
                        val items = getJson("https://itunes.apple.com/search?term=$q&entity=song&limit=60").optJSONArray("results") ?: continue
                        for (i in 0 until items.length()) {
                            val item = items.optJSONObject(i) ?: continue
                            val candidateArtist = item.optString("artistName", "")
                            val candidateTitle = item.optString("trackName", "")
                            val candidateAlbum = item.optString("collectionName", "")
                            val image = item.optString("artworkUrl100", "").replace("100x100bb", "600x600bb")
                            val candidateScore = score(candidateArtist, candidateTitle, candidateAlbum)
                            if (image.isNotBlank() && candidateScore > best) { best = candidateScore; artwork = image }
                        }
                        if (best >= 34) break
                    }
                    if (best < 25) artwork = ""
                }

                // Deezer is a parallel catalog fallback; reject loose artist-only matches.
                if (artwork.isBlank() && artist.isNotBlank() && title.isNotBlank()) {
                    val q = URLEncoder.encode("$artist $title", "UTF-8")
                    val data = getJson("https://api.deezer.com/search/track?q=$q&limit=50").optJSONArray("data") ?: JSONArray()
                    var best = -1
                    for (i in 0 until data.length()) {
                        val item = data.optJSONObject(i) ?: continue
                        val candidateArtist = item.optJSONObject("artist")?.optString("name", "").orEmpty()
                        val candidateTitle = item.optString("title", "")
                        val candidateAlbum = item.optJSONObject("album")?.optString("title", "").orEmpty()
                        val image = item.optJSONObject("album")?.optString("cover_xl", "").orEmpty()
                        val candidateScore = score(candidateArtist, candidateTitle, candidateAlbum)
                        if (image.isNotBlank() && candidateScore > best) { best = candidateScore; artwork = image }
                    }
                    if (best < 25) artwork = ""
                }

                // Cover Art Archive fallback uses album + artist release search, not loose recording matches.
                if (artwork.isBlank() && artist.isNotBlank() && album.isNotBlank()) {
                    val query = URLEncoder.encode("release:\"$album\" AND artist:\"$artist\"", "UTF-8")
                    val releases = getJson("https://musicbrainz.org/ws/2/release/?query=$query&fmt=json&limit=15").optJSONArray("releases") ?: JSONArray()
                    var bestRelease = -1
                    val releaseIds = ArrayList<String>()
                    for (i in 0 until releases.length()) {
                        val release = releases.optJSONObject(i) ?: continue
                        val releaseArtist = release.optJSONArray("artist-credit")?.optJSONObject(0)?.optJSONObject("artist")?.optString("name", "").orEmpty()
                        val releaseTitle = release.optString("title", "")
                        val candidateScore = score(releaseArtist, "", releaseTitle)
                        val id = release.optString("id", "")
                        if (id.isNotBlank() && candidateScore > bestRelease) {
                            bestRelease = candidateScore
                            releaseIds.add(0, id)
                        }
                    }
                    for (id in releaseIds.take(5)) {
                        try {
                            val images = getJson("https://coverartarchive.org/release/$id").optJSONArray("images") ?: continue
                            for (i in 0 until images.length()) {
                                val image = images.optJSONObject(i) ?: continue
                                if (image.optBoolean("front", i == 0)) {
                                    artwork = image.optJSONObject("thumbnails")?.optString("large", "").orEmpty().ifBlank { image.optString("image", "") }
                                    if (artwork.isNotBlank()) break
                                }
                            }
                        } catch (_: Exception) {}
                        if (artwork.isNotBlank()) break
                    }
                }

                // Cover Art Archive release-group fallback. Some albums have artwork
                // attached to the release group rather than an individual release.
                // Require the exact normalized artist before accepting any image.
                if (artwork.isBlank() && artist.isNotBlank() && album.isNotBlank()) {
                    val query = URLEncoder.encode("releasegroup:\"$album\" AND artist:\"$artist\"", "UTF-8")
                    val groups = getJson("https://musicbrainz.org/ws/2/release-group/?query=$query&fmt=json&limit=25")
                        .optJSONArray("release-groups") ?: JSONArray()
                    val groupIds = ArrayList<String>()
                    var bestGroup = -1
                    for (i in 0 until groups.length()) {
                        val group = groups.optJSONObject(i) ?: continue
                        val groupArtist = group.optJSONArray("artist-credit")?.optJSONObject(0)
                            ?.optJSONObject("artist")?.optString("name", "").orEmpty()
                        if (clean(groupArtist) != clean(artist)) continue
                        val groupTitle = group.optString("title", "")
                        val candidateScore = score(groupArtist, "", groupTitle)
                        val id = group.optString("id", "")
                        if (id.isNotBlank() && candidateScore > bestGroup) {
                            bestGroup = candidateScore
                            groupIds.add(0, id)
                        }
                    }
                    for (id in groupIds.take(5)) {
                        try {
                            val images = getJson("https://coverartarchive.org/release-group/$id")
                                .optJSONArray("images") ?: continue
                            for (i in 0 until images.length()) {
                                val image = images.optJSONObject(i) ?: continue
                                if (image.optBoolean("front", i == 0)) {
                                    artwork = image.optJSONObject("thumbnails")?.optString("large", "").orEmpty()
                                        .ifBlank { image.optString("image", "") }
                                    if (artwork.isNotBlank()) break
                                }
                            }
                        } catch (_: Exception) { }
                        if (artwork.isNotBlank()) break
                    }
                }

                // Wider album catalog fallback: search Deezer albums directly when
                // Apple and MusicBrainz do not return a confident album match.
                if (artwork.isBlank() && artist.isNotBlank() && album.isNotBlank()) {
                    val queries = linkedSetOf("$artist $album", "$album $artist")
                    var best = -1
                    for (term in queries) {
                        val q = URLEncoder.encode(term, "UTF-8")
                        val data = getJson("https://api.deezer.com/search/album?q=$q&limit=50").optJSONArray("data") ?: continue
                        for (i in 0 until data.length()) {
                            val item = data.optJSONObject(i) ?: continue
                            val candidateArtist = item.optJSONObject("artist")?.optString("name", "").orEmpty()
                            val candidateAlbum = item.optString("title", "")
                            val image = item.optString("cover_xl", "")
                            val candidateScore = score(candidateArtist, "", candidateAlbum)
                            if (image.isNotBlank() && candidateScore > best) {
                                best = candidateScore
                                artwork = image
                            }
                        }
                        if (best >= 36) break
                    }
                    if (best < 28) artwork = ""
                }

                // TheAudioDB is an additional independent album-art source.
                // Accept only a result whose artist AND album match the local tags
                // after conservative Unicode/punctuation normalization.
                if (artwork.isBlank() && artist.isNotBlank() && album.isNotBlank()) {
                    val q = URLEncoder.encode(artist, "UTF-8")
                    val data = getJson("https://www.theaudiodb.com/api/v1/json/2/searchalbum.php?s=$q")
                        .optJSONArray("album") ?: JSONArray()
                    for (i in 0 until data.length()) {
                        val item = data.optJSONObject(i) ?: continue
                        val candidateArtist = item.optString("strArtist", "")
                        val candidateAlbum = item.optString("strAlbum", "")
                        if (clean(candidateArtist) != clean(artist)) continue
                        if (clean(candidateAlbum) != clean(album)) continue
                        val image = item.optString("strAlbumThumb", "").trim()
                        if (image.startsWith("https://", true) || image.startsWith("http://", true)) {
                            artwork = image
                            break
                        }
                    }
                }

                // Wikimedia Commons is a final album-cover source. Since Commons lacks
                // structured artist/album metadata, require both complete names in the
                // normalized filename before accepting an image.
                if (artwork.isBlank() && artist.isNotBlank() && album.isNotBlank()) {
                    try {
                        val term = URLEncoder.encode("\"$artist\" \"$album\"", "UTF-8")
                        val response = getJson(
                            "https://commons.wikimedia.org/w/api.php?action=query&generator=search&gsrsearch=$term&gsrnamespace=6&gsrlimit=25&prop=imageinfo&iiprop=url&iiurlwidth=1000&format=json",
                            3500
                        )
                        val pages = response.optJSONObject("query")?.optJSONObject("pages")
                        if (pages != null) {
                            val keys = pages.keys()
                            while (keys.hasNext() && artwork.isBlank()) {
                                val page = pages.optJSONObject(keys.next()) ?: continue
                                val fileName = page.optString("title", "").removePrefix("File:")
                                val normalizedFile = clean(fileName)
                                val exactPair = normalizedFile.contains(clean("$artist $album")) ||
                                    normalizedFile.contains(clean("$album $artist"))
                                if (!exactPair) continue
                                val info = page.optJSONArray("imageinfo")?.optJSONObject(0) ?: continue
                                val image = info.optString("thumburl", "").ifBlank { info.optString("url", "") }
                                if (image.startsWith("https://", true)) artwork = image
                            }
                        }
                    } catch (_: Exception) { }
                }

                // If no verified album cover exists, use a verified photo of the
                // exact artist/band as a distinct visual fallback. Never use a loose
                // substring match: similarly named bands must not share portraits.
                if (artwork.isBlank() && artist.isNotBlank()) {
                    val q = URLEncoder.encode(artist, "UTF-8")
                    try {
                        val artists = getJson("https://api.deezer.com/search/artist?q=$q&limit=50")
                            .optJSONArray("data") ?: JSONArray()
                        for (i in 0 until artists.length()) {
                            val item = artists.optJSONObject(i) ?: continue
                            val candidateArtist = item.optString("name", "").trim()
                            if (clean(candidateArtist) != clean(artist)) continue
                            val image = item.optString("picture_xl", "")
                                .ifBlank { item.optString("picture_big", "") }
                                .ifBlank { item.optString("picture_medium", "") }
                            if (image.startsWith("https://", true) || image.startsWith("http://", true)) {
                                artwork = image
                                artistPhotoFallback = true
                                break
                            }
                        }
                    } catch (_: Exception) { }

                    // TheAudioDB is an independent artist-photo source if Deezer
                    // has no exact artist entry.
                    if (artwork.isBlank()) {
                        try {
                            val artists = getJson("https://www.theaudiodb.com/api/v1/json/2/search.php?s=$q")
                                .optJSONArray("artists") ?: JSONArray()
                            for (i in 0 until artists.length()) {
                                val item = artists.optJSONObject(i) ?: continue
                                if (clean(item.optString("strArtist", "")) != clean(artist)) continue
                                val image = item.optString("strArtistThumb", "").trim()
                                if (image.startsWith("https://", true) || image.startsWith("http://", true)) {
                                    artwork = image
                                    artistPhotoFallback = true
                                    break
                                }
                            }
                        } catch (_: Exception) { }
                    }
                }

                if (artwork.isNotBlank()) {
                    val result = artwork.replace("100x100bb", "600x600bb")
                    runOnUiThread {
                        if (requestId == coverRequestId) {
                            loadCover(result)
                            if (artistPhotoFallback) {
                                status.text = "Обкладинку не знайдено — використано фото гурту ${track.artist}"
                            }
                        }
                        artworkPrefs.edit()
                            .putString("result_$cacheDigest", (if (artistPhotoFallback) "artist:" else "album:") + result)
                            .putLong("time_$cacheDigest", System.currentTimeMillis())
                            .apply()
                        localLibrary[track.id] = track.copy(artwork = result)
                        saveLocalLibrary()
                    }
                } else {
                    artworkPrefs.edit()
                        .putString("result_$cacheDigest", "none")
                        .putLong("time_$cacheDigest", System.currentTimeMillis())
                        .apply()
                    runOnUiThread {
                        if (requestId == coverRequestId) status.text = "Обкладинку не знайдено для ${track.artist} — ${track.name}"
                    }
                }
            } catch (_: Exception) {
                runOnUiThread { if (requestId == coverRequestId) status.text = "Помилка пошуку обкладинки. Перевір інтернет." }
            }
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: android.content.Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == MP3_EXPORT_REQUEST) {
            val pending = pendingMp3Export
            pendingMp3Export = null
            val destination = if (resultCode == RESULT_OK) data?.data else null
            if (pending == null || destination == null) {
                Toast.makeText(this, "Експорт MP3 скасовано. Дані залишилися в додатку.", Toast.LENGTH_LONG).show()
                return
            }
            Thread({
                var error = ""
                try {
                    Id3MetadataWriter.write(contentResolver, pending.source, cacheDir, pending.title, pending.artist, pending.album, pending.year, pending.externalId, pending.artwork, destination)
                } catch (e: Exception) { error = e.localizedMessage ?: "Помилка експорту MP3" }
                runOnUiThread {
                    val message = if (error.isBlank()) "MP3 з тегами та обкладинкою збережено як окремий файл" else "Не вдалося створити MP3-копію: $error"
                    Toast.makeText(this, message, Toast.LENGTH_LONG).show()
                }
            }, "export-mp3-metadata").start()
            return
        }
        if (requestCode == TRACK_ARTWORK_PICK_REQUEST) {
            if (resultCode == RESULT_OK) {
                val uri = data?.data
                if (uri != null && pendingArtworkTrackId.isNotBlank()) {
                    try {
                        val flags = (data.flags and android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        contentResolver.takePersistableUriPermission(uri, flags)
                    } catch (_: Exception) { }
                    saveManualTrackField(pendingArtworkTrackId, "artwork", uri.toString())
                    refreshTrackListsAfterEdit(pendingArtworkTrackId)
                    Toast.makeText(this, "Обкладинку збережено", Toast.LENGTH_SHORT).show()
                }
            }
            return
        }
        if (requestCode == FOLDER_PICK_REQUEST) {
            val folderResult = data
            if (resultCode == RESULT_OK && folderResult != null) {
                folderResult.data?.let { treeUri ->
                    try {
                        val flags = folderResult.flags and (Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                        contentResolver.takePersistableUriPermission(treeUri, flags)
                    } catch (_: Exception) { }
                    importAudioFolder(treeUri)
                }
            }
            return
        }
        if (requestCode == STEM_SEPARATION_REQUEST) {
            if (resumePlaybackAfterStem) controller?.play()
            resumePlaybackAfterStem = false
            return
        }
        if (requestCode == VIDEO_PICK_REQUEST) {
            if (resultCode != RESULT_OK || data == null) return
            val uris = LinkedHashSet<Uri>(); data.data?.let { uris.add(it) }; data.clipData?.let { clip -> for (i in 0 until clip.itemCount) uris.add(clip.getItemAt(i).uri) }
            var added = 0
            uris.forEach { uri ->
                try { contentResolver.takePersistableUriPermission(uri, data.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) { }
                val id = "video:$uri"
                if (!localLibrary.containsKey(id)) {
                    var name = uri.lastPathSegment?.substringAfterLast('/')?.substringBeforeLast('.') ?: "Відео"
                    try { contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) name = c.getString(0)?.substringBeforeLast('.') ?: name } } catch (_: Exception) { }
                    var title = name
                    var artist = "Невідомий виконавець"
                    var album = ""
                    val retriever = android.media.MediaMetadataRetriever()
                    try {
                        retriever.setDataSource(this, uri)
                        title = retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_TITLE).orEmpty().ifBlank { title }
                        artist = retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_ARTIST).orEmpty().ifBlank { artist }
                        album = retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_ALBUM).orEmpty()
                    } catch (_: Exception) { } finally { try { retriever.release() } catch (_: Exception) { } }
                    localLibrary[id] = Track(id, title, artist, uri.toString(), "", album, "Відео"); added++
                }
            }
            saveLocalLibrary(); status.text = "Додано відео: $added"; showLocalLibrary(); return
        }
        if (requestCode != AUDIO_PICK_REQUEST || resultCode != RESULT_OK || data == null) return
        val uris = LinkedHashSet<Uri>()
        data.data?.let { uris.add(it) }
        data.clipData?.let { clip -> for (i in 0 until clip.itemCount) uris.add(clip.getItemAt(i).uri) }
        var added = 0
        uris.forEach { uri ->
            try {
                val flags = data.flags and (
                    android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or
                        android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                    )
                contentResolver.takePersistableUriPermission(uri, flags)
            } catch (_: Exception) { }
            val key = "local:$uri"
            if (!localLibrary.containsKey(key)) {
                var displayName = "Аудіофайл"
                try {
                    contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                        if (cursor.moveToFirst()) displayName = cursor.getString(0) ?: displayName
                    }
                } catch (_: Exception) { }
                val imported = readLocalTrack(uri, displayName)
                localLibrary[key] = imported
                added++
            }
        }
        saveLocalLibrary()
        status.text = "Додано файлів: $added"
        showLocalLibrary()
    }

    private fun manualTrackEdits(): JSONObject {
        return try {
            JSONObject(getSharedPreferences("rockmetal", MODE_PRIVATE).getString("manual_track_edits", "{}").orEmpty())
        } catch (_: Exception) { JSONObject() }
    }

    private fun withManualTrackEdits(track: Track): Track {
        val edit = manualTrackEdits().optJSONObject(track.id) ?: return track
        return track.copy(
            name = edit.optString("title", track.name).ifBlank { track.name },
            artist = edit.optString("artist", track.artist).ifBlank { track.artist },
            artwork = edit.optString("artwork", track.artwork).ifBlank { track.artwork },
            album = edit.optString("album", track.album).ifBlank { track.album }
        )
    }

    private fun saveManualTrackField(trackId: String, field: String, value: String) {
        val all = manualTrackEdits()
        val edit = all.optJSONObject(trackId) ?: JSONObject()
        edit.put(field, value)
        all.put(trackId, edit)
        getSharedPreferences("rockmetal", MODE_PRIVATE).edit()
            .putString("manual_track_edits", all.toString()).apply()
    }

    private fun showTrackEditor(track: Track) {
        val saved = manualTrackEdits().optJSONObject(track.id) ?: JSONObject()
        val idInput = EditText(this).apply {
            hint = "ID треку"
            setSingleLine(true)
            setText(saved.optString("externalId", track.id))
        }
        val artistInput = EditText(this).apply {
            hint = "Назва гурту / виконавця"
            setSingleLine(true)
            setText(saved.optString("artist", track.artist))
        }
        val titleInput = EditText(this).apply {
            hint = "Назва пісні"
            setSingleLine(true)
            setText(saved.optString("title", track.name))
        }
        val albumInput = EditText(this).apply {
            hint = "Назва альбому"
            setSingleLine(true)
            setText(saved.optString("album", track.album))
        }
        val yearInput = EditText(this).apply {
            hint = "Рік випуску"
            setSingleLine(true)
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            setText(saved.optString("year", ""))
        }
        val coverStatus = TextView(this).apply {
            text = if (saved.optString("artwork", track.artwork).isNotBlank()) "Обкладинка вибрана" else "Обкладинку ще не вибрано"
            setTextColor(0xFF9CB9CA.toInt())
            textSize = 12f
            setPadding(0, dp(4), 0, dp(4))
        }
        val coverButton = Button(this).apply {
            text = "ЗАВАНТАЖИТИ ОБКЛАДИНКУ З ТЕЛЕФОНА"
            isAllCaps = false
            setOnClickListener {
                pendingArtworkTrackId = track.id
                val intent = android.content.Intent(android.content.Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(android.content.Intent.CATEGORY_OPENABLE)
                    type = "image/*"
                    addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
                }
                try { startActivityForResult(intent, TRACK_ARTWORK_PICK_REQUEST) }
                catch (_: Exception) { Toast.makeText(this@MainActivity, "Не вдалося відкрити галерею", Toast.LENGTH_SHORT).show() }
            }
        }
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(8), dp(18), dp(4))
            addView(TextView(this@MainActivity).apply {
                text = "ID треку"
                setTextColor(0xFF83E9F2.toInt())
            })
            addView(idInput)
            addView(TextView(this@MainActivity).apply {
                text = "Гурт / виконавець"
                setTextColor(0xFF83E9F2.toInt())
            })
            addView(artistInput)
            addView(TextView(this@MainActivity).apply {
                text = "Назва пісні"
                setTextColor(0xFF83E9F2.toInt())
            })
            addView(titleInput)
            addView(TextView(this@MainActivity).apply {
                text = "Назва альбому"
                setTextColor(0xFF83E9F2.toInt())
            })
            addView(albumInput)
            addView(TextView(this@MainActivity).apply {
                text = "Рік випуску"
                setTextColor(0xFF83E9F2.toInt())
            })
            addView(yearInput)
            addView(coverButton)
            addView(coverStatus)
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("Налаштування треку")
            .setView(layout)
            .setPositiveButton("ЗБЕРЕГТИ", null)
            .setNegativeButton("СКАСУВАТИ", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val idValue = idInput.text.toString().trim()
                val artistValue = artistInput.text.toString().trim()
                val titleValue = titleInput.text.toString().trim()
                val albumValue = albumInput.text.toString().trim()
                val yearValue = yearInput.text.toString().trim()
                if (idValue.isBlank() || artistValue.isBlank() || titleValue.isBlank()) {
                    Toast.makeText(this, "Заповни ID, гурт і назву пісні", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                val all = manualTrackEdits()
                val edit = all.optJSONObject(track.id) ?: JSONObject()
                edit.put("externalId", idValue)
                    .put("artist", artistValue)
                    .put("title", titleValue)
                    .put("album", albumValue)
                    .put("year", yearValue)
                all.put(track.id, edit)
                val persisted = getSharedPreferences("rockmetal", MODE_PRIVATE).edit()
                    .putString("manual_track_edits", all.toString()).commit()
                if (!persisted) {
                    Toast.makeText(this, "Не вдалося зберегти дані в додатку", Toast.LENGTH_LONG).show()
                    return@setOnClickListener
                }

                val localUri = if (track.id.startsWith("local:")) Uri.parse(track.preview) else null
                val mime = localUri?.let { try { contentResolver.getType(it).orEmpty() } catch (_: Exception) { "" } }.orEmpty()
                val displayName = localUri?.let { uri ->
                    try {
                        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                            if (cursor.moveToFirst()) cursor.getString(0).orEmpty() else ""
                        }.orEmpty()
                    } catch (_: Exception) { "" }
                }.orEmpty()
                val isMp3 = localUri != null && (
                    displayName.endsWith(".mp3", true) || mime.equals("audio/mpeg", true)
                )
                val artworkValue = manualTrackEdits().optJSONObject(track.id)?.optString("artwork", "").orEmpty()
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = false
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).text = "ЗБЕРІГАЮ…"

                Thread({
                    var fileWriteError = ""
                    if (isMp3 && localUri != null) {
                        try {
                            Id3MetadataWriter.write(
                                resolver = contentResolver,
                                uri = localUri,
                                cacheDir = cacheDir,
                                title = titleValue,
                                artist = artistValue,
                                album = albumValue,
                                year = yearValue,
                                externalId = idValue,
                                artworkUri = artworkValue.takeIf { it.isNotBlank() }?.let { Uri.parse(it) }
                            )
                        } catch (error: Exception) {
                            fileWriteError = error.localizedMessage ?: "Помилка запису ID3"
                        }
                    }
                    runOnUiThread {
                        if (isDestroyed) return@runOnUiThread
                        refreshTrackListsAfterEdit(track.id)
                        dialog.dismiss()
                        if (isMp3 && fileWriteError.isNotBlank() && localUri != null) {
                            pendingMp3Export = PendingMp3Export(
                                localUri, titleValue, artistValue, albumValue, yearValue, idValue,
                                artworkValue.takeIf { it.isNotBlank() }?.let { Uri.parse(it) },
                                (displayName.substringBeforeLast('.', displayName) + "-edited.mp3").ifBlank { "track-edited.mp3" }
                            )
                            val exportIntent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                                addCategory(Intent.CATEGORY_OPENABLE)
                                type = "audio/mpeg"
                                putExtra(Intent.EXTRA_TITLE, pendingMp3Export?.suggestedName ?: "track-edited.mp3")
                                addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            try {
                                startActivityForResult(exportIntent, MP3_EXPORT_REQUEST)
                                Toast.makeText(this, "Оригінал недоступний для запису. Вибери місце для MP3-копії.", Toast.LENGTH_LONG).show()
                            } catch (_: Exception) {
                                pendingMp3Export = null
                                Toast.makeText(this, "Теги збережено в додатку, але не вдалося відкрити експорт MP3.", Toast.LENGTH_LONG).show()
                            }
                        } else {
                            val message = when {
                                isMp3 -> "ID3-теги та обкладинку записано у MP3-файл"
                                localUri != null -> "Зміни збережено в додатку. Запис ID3 доступний для MP3."
                                else -> "Дані треку збережено в додатку"
                            }
                            Toast.makeText(this, message, Toast.LENGTH_LONG).show()
                        }
                    }
                }, "save-track-metadata").start()
            }
        }
        dialog.show()
    }

    private fun refreshTrackListsAfterEdit(trackId: String) {
        val updated = listOfNotNull(
            localLibrary[trackId], favorites[trackId], history[trackId],
            currentTracks.firstOrNull { it.id == trackId },
            playbackQueue.firstOrNull { it.id == trackId },
            activeTrack?.takeIf { it.id == trackId }
        ).firstOrNull()?.let { withManualTrackEdits(it) }
        if (updated != null) {
            localLibrary[trackId]?.let { localLibrary[trackId] = updated }
            favorites[trackId]?.let { favorites[trackId] = updated }
            history[trackId]?.let { history[trackId] = updated }
            currentTracks = currentTracks.map { if (it.id == trackId) updated else it }
            playbackQueue = playbackQueue.map { if (it.id == trackId) updated else it }
            if (activeTrack?.id == trackId) {
                activeTrack = updated
                playerTrackTitle.text = updated.name
                playerArtist.text = updated.artist
                if (updated.artwork.isNotBlank()) loadCover(updated.artwork)
                updateAudioInfo(updated)
                refreshFavoriteStar(animate = false)
            }
            saveLocalLibrary()
            saveFavorites()
            saveHistory()
        }
        if (showingFavorites) renderFavorites()
        else if (showingHistory) renderHistory()
        else renderTracks(currentTracks.ifEmpty { localLibrary.values.toList() })
    }

    private fun loadLocalLibrary() {
        // Restore the lightweight saved index only. MediaMetadataRetriever can be
        // slow on large libraries and some cloud-backed document providers; doing
        // this work in onCreate made the whole application appear frozen at launch.
        // Embedded tags are refreshed in the background only when the user opens
        // "Моя музика".
        try {
            val array = JSONArray(getSharedPreferences("rockmetal", MODE_PRIVATE).getString("local_library", "[]"))
            for (i in 0 until array.length()) {
                val item = array.getJSONObject(i)
                val saved = Track(item.getString("id"), item.getString("name"), item.getString("artist"), item.getString("preview"), item.optString("artwork", ""), item.optString("album", ""), item.optString("source", if (item.optString("id").startsWith("video:")) "Відео" else "Локальна музика"))
                // Do not reuse potentially mismatched artwork saved by older versions.
                val track = if (saved.id.startsWith("local:")) saved.copy(artwork = "") else saved
                localLibrary[track.id] = withManualTrackEdits(track)
            }
        } catch (_: Exception) { localLibrary.clear() }
    }

    private fun refreshLocalLibraryMetadataInBackground() {
        if (localLibraryMetadataRefreshStarted || localLibrary.isEmpty()) return
        localLibraryMetadataRefreshStarted = true
        val snapshot = localLibrary.values.filter { it.id.startsWith("local:") }
        if (snapshot.isEmpty()) return
        Thread({
            val refreshed = ArrayList<Track>(snapshot.size)
            for (saved in snapshot) {
                val fresh = try {
                    val metadata = readLocalTrack(Uri.parse(saved.preview), saved.name)
                    metadata.copy(
                        artwork = "",
                        album = metadata.album.ifBlank { saved.album },
                        artist = metadata.artist.ifBlank { saved.artist }
                    )
                } catch (_: Exception) { saved.copy(artwork = "") }
                refreshed.add(withManualTrackEdits(fresh))
            }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                refreshed.forEach { localLibrary[it.id] = it }
                saveLocalLibrary()
                if (::status.isInitialized && status.text.toString().startsWith("Моя музика:")) {
                    showLocalLibrary()
                }
            }
        }, "local-library-metadata").start()
    }

    private fun saveLocalLibrary() {
        val array = JSONArray()
        localLibrary.values.forEach { track ->
            array.put(JSONObject().put("id", track.id).put("name", track.name).put("artist", track.artist).put("preview", track.preview).put("artwork", track.artwork).put("album", track.album).put("source", track.source))
        }
        getSharedPreferences("rockmetal", MODE_PRIVATE).edit().putString("local_library", array.toString()).apply()
    }

    private fun showLocalLibrary() {
        refreshLocalLibraryMetadataInBackground()
        // Invalidate pending searches before showing the phone library.
        contentRequestId++
        showingFavorites = false
        showingHistory = false
        val tracks = localLibrary.values.toList()
        status.text = "Моя музика: ${tracks.size} файлів"
        results.removeAllViews()
        val actions = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, 0, 0, dp(8)) }
        fun libraryAction(label: String, action: () -> Unit) = Button(this).apply {
            text = label; textSize = 11f; isAllCaps = false; minWidth = 0; minHeight = dp(42)
            setPadding(dp(5), 0, dp(5), 0)
            background = roundedBackground(0xFF142638.toInt(), 0xFF4A91A5.toInt())
            setTextColor(0xFFF7F3F2.toInt()); stateListAnimator = null
            setOnClickListener { action() }
        }
        val addActions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        addActions.addView(libraryAction("＋ ПІСНЯ") { openAudioPicker() }, LinearLayout.LayoutParams(0, dp(42), 1f).apply { rightMargin = dp(3) })
        addActions.addView(libraryAction("▶ ВІДЕО") { openVideoPicker() }, LinearLayout.LayoutParams(0, dp(42), 1f).apply { leftMargin = dp(3); rightMargin = dp(3) })
        addActions.addView(libraryAction("▣ ПАПКА") { openAudioFolderPicker() }, LinearLayout.LayoutParams(0, dp(42), 1f).apply { leftMargin = dp(3) })
        actions.addView(addActions)
        val manageActions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(6), 0, 0) }
        manageActions.addView(libraryAction("↕ ПЕРЕМІСТИТИ") {
            AlertDialog.Builder(this).setTitle("Переміщення пісень")
                .setMessage("Натисни ⋮ праворуч від пісні та вибери «Перемістити вище» або «Перемістити нижче».")
                .setPositiveButton("ЗРОЗУМІЛО", null).show()
        }, LinearLayout.LayoutParams(0, dp(40), 1f).apply { rightMargin = dp(4) })
        manageActions.addView(libraryAction("⇅ СОРТУВАТИ") {
            AlertDialog.Builder(this).setTitle("Сортувати список")
                .setItems(arrayOf("За назвою пісні", "За виконавцем", "За альбомом", "За порядком додавання")) { _, which -> sortLocalLibrary(which) }.show()
        }, LinearLayout.LayoutParams(0, dp(40), 1f).apply { leftMargin = dp(4); rightMargin = dp(4) })
        manageActions.addView(libraryAction("ОЧИСТИТИ") {
            AlertDialog.Builder(this).setTitle("Очистити список?")
                .setMessage("Пісні буде прибрано з «Моя музика». Файли в пам’яті телефона залишаться.")
                .setNegativeButton("СКАСУВАТИ", null)
                .setPositiveButton("ОЧИСТИТИ") { _, _ -> localLibrary.clear(); saveLocalLibrary(); showLocalLibrary() }.show()
        }, LinearLayout.LayoutParams(0, dp(40), 1f).apply { leftMargin = dp(4) })
        actions.addView(manageActions)
        if (tracks.isNotEmpty()) {
            renderTracks(tracks)
            results.addView(actions, 0)
        } else {
            results.addView(actions)
            results.addView(TextView(this).apply {
                text = "Тут з’являться вибрані аудіофайли з телефона. Натисни «Додати музику»."
                setTextColor(0xFFE0E0E0.toInt()); textSize = 14f; setPadding(dp(8), dp(16), dp(8), dp(16))
            })
        }
        horizontalPages.post { horizontalPages.smoothScrollTo(horizontalPages.width, 0) }
    }

    private fun openSavedPlaybackList() {
        val raw = getSharedPreferences("rockmetal", MODE_PRIVATE)
            .getString("last_playback", null)
        if (raw.isNullOrBlank()) {
            Toast.makeText(this, "Збереженого списку ще немає", Toast.LENGTH_SHORT).show()
            return
        }
        try {
            val saved = JSONObject(raw)
            val savedQueue = saved.optJSONArray("queue")
            val tracks = ArrayList<Track>()
            if (savedQueue != null) {
                for (i in 0 until savedQueue.length()) {
                    val item = savedQueue.optJSONObject(i) ?: continue
                    val id = item.optString("id", "")
                    val uri = item.optString("preview", "")
                    if (id.isBlank() || uri.isBlank() || id.startsWith("radio:")) continue
                    tracks.add(Track(
                        id,
                        item.optString("name", "Невідомий трек"),
                        item.optString("artist", ""),
                        uri,
                        item.optString("artwork", ""),
                        item.optString("album", ""),
                        item.optString("source", "Збережений список")
                    ))
                }
            }
            if (tracks.isEmpty()) {
                val id = saved.optString("id", "")
                val uri = saved.optString("preview", "")
                if (id.isNotBlank() && uri.isNotBlank() && !id.startsWith("radio:")) {
                    tracks.add(Track(id, saved.optString("name", "Невідомий трек"),
                        saved.optString("artist", ""), uri, saved.optString("artwork", ""),
                        saved.optString("album", ""), saved.optString("source", "Збережений список")))
                }
            }
            if (tracks.isEmpty()) {
                Toast.makeText(this, "У збереженому списку немає доступних треків", Toast.LENGTH_LONG).show()
                return
            }
            currentTracks = tracks.toList()
            showingFavorites = false
            showingHistory = false
            renderTracks(tracks)
            status.text = "ОСТАННІЙ СПИСОК • ${tracks.size} треків"
            horizontalPages.post { horizontalPages.smoothScrollTo(horizontalPages.width, 0) }
        } catch (error: Exception) {
            status.text = "Не вдалося відкрити збережений список: " + (error.localizedMessage ?: "помилка")
        }
    }

    private fun saveLastPlayback(p: Player?, trackOverride: Track? = null) {
        val player = p ?: return
        val item = player.currentMediaItem ?: return
        val mediaId = item.mediaId
        if (mediaId.isBlank() || mediaId.startsWith("radio:")) return
        val track = trackOverride
            ?: playbackQueue.firstOrNull { it.id == mediaId }
            ?: currentTracks.firstOrNull { it.id == mediaId }
            ?: localLibrary[mediaId]
            ?: favorites[mediaId]
            ?: history[mediaId]
        val uri = item.localConfiguration?.uri?.toString().orEmpty()
        if (uri.isBlank()) return
        val metadata = item.mediaMetadata
        val current = track ?: Track(
            mediaId,
            metadata.title?.toString().orEmpty(),
            metadata.artist?.toString().orEmpty(),
            uri,
            metadata.artworkUri?.toString().orEmpty(),
            metadata.albumTitle?.toString().orEmpty(),
            "Відновлений трек"
        )
        // Persist the actual Media3 timeline, not only the UI-side queue.
        // This prevents a background/UI state change from shrinking the saved playlist
        // to the currently playing item.
        val queueToSave = (0 until player.mediaItemCount).mapNotNull { index ->
            val media = player.getMediaItemAt(index)
            val mediaIdAtIndex = media.mediaId
            val known = playbackQueue.firstOrNull { it.id == mediaIdAtIndex }
                ?: currentTracks.firstOrNull { it.id == mediaIdAtIndex }
                ?: localLibrary[mediaIdAtIndex]
                ?: favorites[mediaIdAtIndex]
                ?: history[mediaIdAtIndex]
            val mediaUri = media.localConfiguration?.uri?.toString().orEmpty()
            if (mediaIdAtIndex.isBlank() || mediaUri.isBlank()) null
            else known ?: Track(
                mediaIdAtIndex,
                media.mediaMetadata.title?.toString().orEmpty(),
                media.mediaMetadata.artist?.toString().orEmpty(),
                mediaUri,
                media.mediaMetadata.artworkUri?.toString().orEmpty(),
                media.mediaMetadata.albumTitle?.toString().orEmpty(),
                "Відновлений трек"
            )
        }.ifEmpty { listOf(current) }
        val queueJson = JSONArray()
        queueToSave.forEach { queued ->
            queueJson.put(JSONObject()
                .put("id", queued.id)
                .put("name", queued.name)
                .put("artist", queued.artist)
                .put("preview", queued.preview)
                .put("artwork", queued.artwork)
                .put("album", queued.album)
                .put("source", queued.source))
        }
        val saved = JSONObject()
            .put("id", current.id)
            .put("name", current.name)
            .put("artist", current.artist)
            .put("preview", current.preview)
            .put("artwork", current.artwork)
            .put("album", current.album)
            .put("source", current.source)
            .put("position", player.currentPosition.coerceAtLeast(0L))
            .put("index", player.currentMediaItemIndex.coerceAtLeast(0))
            .put("queue", queueJson)
        getSharedPreferences("rockmetal", MODE_PRIVATE).edit()
            .putString("last_playback", saved.toString()).apply()
    }

    private fun restoreLastPlayback(player: Player?) {
        val p = player ?: return
        if (p.mediaItemCount > 0) return
        val raw = getSharedPreferences("rockmetal", MODE_PRIVATE)
            .getString("last_playback", null) ?: return
        try {
            val saved = JSONObject(raw)
            val uri = saved.optString("preview", "")
            val id = saved.optString("id", "")
            if (uri.isBlank() || id.isBlank() || id.startsWith("radio:")) return
            val title = saved.optString("name", "Невідомий трек")
            val artist = saved.optString("artist", "")
            val artwork = saved.optString("artwork", "")
            val album = saved.optString("album", "")
            val position = saved.optLong("position", 0L).coerceAtLeast(0L)
            val savedQueue = saved.optJSONArray("queue")
            val restoredQueue = ArrayList<Track>()
            if (savedQueue != null) {
                for (i in 0 until savedQueue.length()) {
                    val item = savedQueue.optJSONObject(i) ?: continue
                    val trackId = item.optString("id", "")
                    val trackUri = item.optString("preview", "")
                    if (trackId.isBlank() || trackUri.isBlank()) continue
                    restoredQueue.add(Track(
                        trackId,
                        item.optString("name", "Невідомий трек"),
                        item.optString("artist", ""),
                        trackUri,
                        item.optString("artwork", ""),
                        item.optString("album", ""),
                        item.optString("source", "Відновлений трек")
                    ))
                }
            }
            if (restoredQueue.isEmpty()) {
                restoredQueue.add(Track(id, title, artist, uri, artwork, album, saved.optString("source", "Відновлений трек")))
            }
            var restoredIndex = saved.optInt("index", restoredQueue.indexOfFirst { it.id == id })
            if (restoredIndex !in restoredQueue.indices) restoredIndex = restoredQueue.indexOfFirst { it.id == id }.coerceAtLeast(0)
            // Keep the original source list and current position, not just a single MediaItem.
            playbackQueue = restoredQueue.toList()
            currentTracks = restoredQueue.toList()
            val mediaItems = restoredQueue.map { track -> buildTrackMediaItem(track) }
            p.setMediaItems(mediaItems, restoredIndex, position)
            p.prepare()
            nowPlaying.text = "ОСТАННІЙ ТРЕК"
            playerTrackTitle.text = restoredQueue[restoredIndex].name
            playerArtist.text = restoredQueue[restoredIndex].artist
            updateAudioInfo(restoredQueue[restoredIndex])
            results.removeAllViews()
            renderTracks(restoredQueue)
            status.text = "Відновлено список: ${restoredQueue.size} треків"
            val restoredTrack = restoredQueue[restoredIndex]
            activeTrack = restoredTrack
            refreshFavoriteStar(animate = false)
            infoLyricsRow.visibility = View.VISIBLE
            // Re-resolve local-file artwork after restoring the queue; do not reuse
            // potentially mismatched artwork stored in the Media3 item or old track metadata.
            if (restoredTrack.id.startsWith("local:")) {
                if (restoredTrack.artwork.isNotBlank()) loadCover(restoredTrack.artwork)
                else findLocalAlbumArtwork(restoredTrack)
            } else {
                val restoredArtwork = restoredTrack.artwork.ifBlank {
                    p.currentMediaItem?.mediaMetadata?.artworkUri?.toString().orEmpty()
                }
                if (restoredArtwork.isNotBlank()) loadCover(restoredArtwork)
                else findLocalAlbumArtwork(restoredTrack)
            }
            Toast.makeText(this, "Відновлено останній трек і список відтворення. Натисни ▶ для продовження.", Toast.LENGTH_LONG).show()
        } catch (error: Exception) {
            // Keep the saved session intact if a UI/artwork step fails.
            // A transient rendering error must never erase the user's playlist.
            status.text = "Не вдалося повністю відновити список: " + (error.localizedMessage ?: "помилка")
        }
    }

    private fun addToHistory(track: Track) {
        history.remove(track.id)
        history[track.id] = track
        while (history.size > 50) history.remove(history.keys.first())
        saveHistory()
    }

    private fun loadHistory() {
        try {
            val array = JSONArray(getSharedPreferences("rockmetal", MODE_PRIVATE).getString("history", "[]"))
            for (i in 0 until array.length()) {
                val item = array.getJSONObject(i)
                val track = Track(item.getString("id"), item.getString("name"), item.getString("artist"), item.getString("preview"), item.optString("artwork", ""))
                history[track.id] = track
            }
        } catch (_: Exception) { history.clear() }
    }

    private fun saveHistory() {
        val array = JSONArray()
        history.values.forEach { track ->
            array.put(JSONObject().put("id", track.id).put("name", track.name).put("artist", track.artist).put("preview", track.preview).put("artwork", track.artwork))
        }
        getSharedPreferences("rockmetal", MODE_PRIVATE).edit().putString("history", array.toString()).apply()
    }

    private fun loadFavorites() {
        try {
            val array = JSONArray(getSharedPreferences("rockmetal", MODE_PRIVATE).getString("favorites", "[]"))
            for (i in 0 until array.length()) {
                val item = array.getJSONObject(i)
                val track = Track(item.getString("id"), item.getString("name"), item.getString("artist"), item.getString("preview"), item.optString("artwork", ""))
                favorites[track.id] = track
            }
        } catch (_: Exception) { favorites.clear() }
    }

    private fun refreshFavoriteStar(animate: Boolean) {
        if (!::favoriteStarButton.isInitialized) return
        val selected = activeTrack?.let { favorites.containsKey(it.id) } == true
        val target = if (selected) 1f else 0f
        favoriteStarButton.contentDescription = if (selected) "Видалити поточний трек з обраного" else "Додати поточний трек до обраного"
        favoriteStarButton.animate().cancel()
        if (animate && favoriteStarProgress != target) {
            android.animation.ValueAnimator.ofFloat(favoriteStarProgress, target).apply {
                duration = 260L
                interpolator = android.view.animation.AccelerateDecelerateInterpolator()
                addUpdateListener {
                    favoriteStarProgress = it.animatedValue as Float
                    favoriteStarButton.invalidate()
                }
                start()
            }
        } else {
            favoriteStarProgress = target
            favoriteStarButton.invalidate()
        }
    }

    private fun refreshFavoritesCount() {
        val label = "★ ОБРАНЕ (${favorites.size})"
        if (::favoritesButton.isInitialized) {
            favoritesButton.text = label
        }
        (navigationDrawer as? ViewGroup)?.let { drawer ->
            for (index in 0 until drawer.childCount) {
                val item = drawer.getChildAt(index)
                if (item is TextView && item.text.toString().startsWith("★  Обране")) {
                    item.text = "★  Обране (${favorites.size})"
                    break
                }
            }
        }
    }

    private fun toggleActiveFavorite() {
        val track = activeTrack
        if (track == null) {
            Toast.makeText(this, "Спочатку увімкни будь-який трек", Toast.LENGTH_SHORT).show()
            return
        }
        if (favorites.containsKey(track.id)) favorites.remove(track.id) else favorites[track.id] = track
        saveFavorites()
        refreshFavoritesCount()
        refreshFavoriteStar(animate = true)
        if (showingFavorites) renderFavorites()
    }

    private fun saveFavorites() {
        val array = JSONArray()
        favorites.values.forEach { track ->
            array.put(JSONObject().put("id", track.id).put("name", track.name).put("artist", track.artist).put("preview", track.preview).put("artwork", track.artwork))
        }
        getSharedPreferences("rockmetal", MODE_PRIVATE).edit().putString("favorites", array.toString()).apply()
    }


    private fun openFavoritesFromDrawer() {
        showingFavorites = true
        showingHistory = false
        renderFavorites()
        horizontalPages.post { horizontalPages.smoothScrollTo(horizontalPages.width, 0) }
    }

    private fun toggleNavigationDrawer() {
        val drawer = navigationDrawer ?: return
        if (drawer.translationX < 0f) openNavigationDrawer() else closeNavigationDrawer()
    }

    private fun openNavigationDrawer() {
        val drawer = navigationDrawer ?: return
        val scrim = navigationScrim ?: return
        scrim.visibility = View.VISIBLE
        scrim.animate().alpha(1f).setDuration(180L).start()
        drawer.animate().translationX(0f).setDuration(220L)
            .setInterpolator(android.view.animation.DecelerateInterpolator()).start()
    }

    private fun closeNavigationDrawer() {
        val drawer = navigationDrawer ?: return
        val scrim = navigationScrim ?: return
        drawer.animate().translationX(-drawer.width.toFloat()).setDuration(200L).withEndAction {
            if ((radioDrawer?.translationX ?: 1f) >= (radioDrawer?.width ?: 0).toFloat()) {
                scrim.visibility = View.GONE
            }
        }.start()
        scrim.animate().alpha(0f).setDuration(180L).start()
    }

    private fun openRadioDrawer() {
        val panel = radioDrawer ?: return
        navigationScrim?.let {
            it.visibility = View.VISIBLE
            it.animate().alpha(1f).setDuration(180L).start()
        }
        panel.animate().translationX(0f).setDuration(240L)
            .setInterpolator(android.view.animation.DecelerateInterpolator()).start()
    }

    private fun closeRadioDrawer() {
        val panel = radioDrawer ?: return
        panel.animate().translationX(panel.width.toFloat()).setDuration(200L).withEndAction {
            if ((navigationDrawer?.translationX ?: -1f) < 0f) {
                navigationScrim?.visibility = View.GONE
            }
        }.start()
        navigationScrim?.animate()?.alpha(0f)?.setDuration(180L)?.start()
    }

    private fun isRadioItem(item: MediaItem?): Boolean =
        item?.mediaId?.startsWith("radio:") == true

    private fun updatePlaybackTimeVisibility(player: Player?) {
        val isRadio = isRadioItem(player?.currentMediaItem)
        playbackTimeRow?.visibility = if (isRadio) View.GONE else View.VISIBLE
        if (isRadio) {
            userSeeking = false
            if (::progressBar.isInitialized) progressBar.progress = 0
            if (::timeLabel.isInitialized) timeLabel.text = "LIVE"
            if (::endTimeLabel.isInitialized) endTimeLabel.text = ""
        }
    }

    private fun playRadioStation(station: RadioStation) {
        currentRadioStationIndex = radioStations.indexOfFirst { it.streamUrl == station.streamUrl }
        val player = controller
        if (player == null) {
            Toast.makeText(this, "Плеєр ще запускається. Спробуй трохи пізніше.", Toast.LENGTH_SHORT).show()
            return
        }
        try {
            val metadata = MediaMetadata.Builder()
                .setTitle(station.name)
                .setArtist("📻 ${station.country} • ${station.genre}")
                .build()
            val item = MediaItem.Builder()
                .setMediaId("radio:${station.name}")
                .setUri(station.streamUrl)
                .setMediaMetadata(metadata)
                .build()
            playbackQueue = emptyList()
            activeTrack = null
            refreshFavoriteStar(animate = true)
            infoLyricsRow.visibility = View.GONE
            hideExtraInfoPanel()
            player.setMediaItem(item)
            player.prepare()
            player.play()
            nowPlaying.text = "РАДІО • ${station.name}"
            closeRadioDrawer()
            closeNavigationDrawer()
            Toast.makeText(this, "Ефір: ${station.name}", Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            Toast.makeText(this, "Не вдалося запустити радіостанцію", Toast.LENGTH_LONG).show()
        }
    }

    private fun switchRadioStation(direction: Int) {
        if (radioStations.isEmpty()) return
        val current = currentRadioStationIndex.takeIf { it in radioStations.indices }
            ?: radioStations.indexOfFirst { it.streamUrl == controller?.currentMediaItem?.localConfiguration?.uri?.toString() }
        val nextIndex = if (current < 0) {
            if (direction >= 0) 0 else radioStations.lastIndex
        } else {
            (current + direction + radioStations.size) % radioStations.size
        }
        playRadioStation(radioStations[nextIndex])
    }

    private fun showSkinPicker() {
        val names = skins.map { it.name }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Оформлення плеєра")
            .setSingleChoiceItems(names, selectedSkin) { dialog, which ->
                selectedSkin = which
                getSharedPreferences("rockmetal", MODE_PRIVATE).edit().putInt("player_skin", which).apply()
                applySkin()
                dialog.dismiss()
                Toast.makeText(this, "Скін: ${skins[which].name}", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("ЗАКРИТИ", null)
            .show()
    }

    private fun animateTransportButton(button: View, primary: Boolean) {
        // A short tactile pulse; avoid perpetual animation to keep playback lightweight.
        button.animate().cancel()
        button.pivotX = button.width / 2f
        button.pivotY = button.height / 2f
        button.animate()
            .scaleX(if (primary) 0.90f else 0.86f)
            .scaleY(if (primary) 0.90f else 0.86f)
            .rotation(if (primary) 0f else if (button.contentDescription == "Наступний трек") 7f else -7f)
            .setDuration(85L)
            .setInterpolator(android.view.animation.AccelerateDecelerateInterpolator())
            .withEndAction {
                button.animate().scaleX(1f).scaleY(1f).rotation(0f)
                    .setDuration(190L)
                    .setInterpolator(android.view.animation.OvershootInterpolator(1.35f))
                    .start()
            }.start()
    }

    private fun updatePlayerPulse(level: Float) {
        // Keep the frame perfectly even; only its color reacts to the beat.
        val pulse = (level.coerceIn(0f, 1f) * 2.7f).coerceIn(0f, 1f)
        val vividPulse = pulse * pulse * (3f - 2f * pulse)
        val skin = skins[selectedSkin]
        val color = android.animation.ArgbEvaluator().evaluate(vividPulse, skin.border, skin.accent) as Int
        playerPanelBackground?.setStroke(dp(3), color)
        playerPanel.invalidate()
    }

    private fun launchShazam() {
        val launchIntent = packageManager.getLaunchIntentForPackage("com.shazam.android")
        if (launchIntent != null) {
            try {
                startActivity(launchIntent)
            } catch (_: Exception) {
                openShazamInstallPage()
            }
        } else {
            AlertDialog.Builder(this)
                .setTitle("Shazam не встановлено")
                .setMessage("Встанови Shazam, щоб розпізнавати музику через мікрофон телефона.")
                .setPositiveButton("ВСТАНОВИТИ") { _, _ -> openShazamInstallPage() }
                .setNegativeButton("СКАСУВАТИ", null)
                .show()
        }
    }

    private fun openShazamInstallPage() {
        try {
            startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW,
                Uri.parse("https://play.google.com/store/apps/details?id=com.shazam.android")))
        } catch (_: Exception) {
            Toast.makeText(this, "Не вдалося відкрити сторінку Shazam", Toast.LENGTH_SHORT).show()
        }
    }

    private fun applySkin() {
        if (!::mainPage.isInitialized || !::resultsPage.isInitialized || !::playerPanel.isInitialized) return
        val skin = skins[selectedSkin]
        mainPage.setBackgroundColor(skin.background)
        resultsPage.setBackgroundColor(skin.background)
        playerPanelBackground = GradientDrawable(GradientDrawable.Orientation.TL_BR,
            intArrayOf(skin.panelTop, skin.panelBottom, skin.background)).apply {
            cornerRadius = dp(30).toFloat()
            setStroke(dp(1), skin.border)
        }
        playerPanel.background = playerPanelBackground
        appTitle.setTextColor(skin.accent)
        status.setTextColor(skin.muted)
        nowPlaying.setTextColor(skin.accent)
        playerTrackTitle.setTextColor(skin.text)
        playerArtist.setTextColor(skin.muted)
        audioInfoTicker.setTextColor(skin.accent)
        timeLabel.setTextColor(skin.muted)
        endTimeLabel.setTextColor(skin.muted)
        progressBar.progressTintList = android.content.res.ColorStateList.valueOf(skin.accent)
        progressBar.thumbTintList = android.content.res.ColorStateList.valueOf(skin.secondary)
        auroraVisualizer.setThemeColors(skin.accent, skin.secondary)
        styleSkinTree(mainPage, skin)
        styleSkinTree(resultsPage, skin)
        playPauseButton.background = circleButtonBackground(skin.accent)
        playPauseButton.setTextColor(skin.background)
    }

    private fun styleSkinTree(view: View, skin: PlayerSkin) {
        when (view) {
            is Button -> {
                val label = view.text?.toString().orEmpty()
                if (view === playPauseButton) {
                    view.background = circleButtonBackground(skin.accent)
                    view.setTextColor(skin.background)
                } else {
                    view.background = roundedBackground(skin.button, skin.border)
                    view.setTextColor(if (label == "☰") skin.accent else skin.text)
                }
            }
            is EditText -> {
                view.setTextColor(skin.text)
                view.setHintTextColor(skin.muted)
                view.background = roundedBackground(skin.button, skin.border)
            }
            is TextView -> {
                if (view === appTitle || view === nowPlaying || view === audioInfoTicker ||
                    view.text?.toString()?.contains("ЗАРАЗ ГРАЄ") == true ||
                    view.text?.toString()?.contains("ЗНАЙДЕНІ ТРЕКИ") == true) view.setTextColor(skin.accent)
                else if (view === playerTrackTitle) view.setTextColor(skin.text)
                else view.setTextColor(skin.muted)
            }
        }
        if (view is ViewGroup) for (i in 0 until view.childCount) styleSkinTree(view.getChildAt(i), skin)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 731 && grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
            if (::auroraVisualizer.isInitialized) refreshAuroraVisualizer()
        }
    }

    override fun onPause() {
        progressTask?.let { progressHandler.removeCallbacks(it) }
        if (::auroraVisualizer.isInitialized) auroraVisualizer.stopAnimation()
        super.onPause()
    }

    // Rebind the in-app cover when the Activity returns from background.
    // The playback service can retain notification artwork while the Activity's
    // ImageView needs its own drawable restored after controller reconnection.
    private fun refreshCurrentTrackArtwork(player: Player) {
        val item = player.currentMediaItem ?: return
        val mediaId = item.mediaId
        if (mediaId.isBlank()) return
        if (isRadioItem(item)) {
            loadCover("")
            return
        }
        val baseTrack = playbackQueue.firstOrNull { it.id == mediaId }
            ?: currentTracks.firstOrNull { it.id == mediaId }
            ?: localLibrary[mediaId]
            ?: favorites[mediaId]
            ?: history[mediaId]
            ?: Track(
                mediaId,
                item.mediaMetadata.title?.toString().orEmpty(),
                item.mediaMetadata.artist?.toString().orEmpty(),
                item.localConfiguration?.uri?.toString().orEmpty(),
                item.mediaMetadata.artworkUri?.toString().orEmpty(),
                item.mediaMetadata.albumTitle?.toString().orEmpty()
            )
        val track = withManualTrackEdits(baseTrack)
        val manualArtwork = manualTrackEdits().optJSONObject(mediaId)?.optString("artwork").orEmpty()
        when {
            manualArtwork.isNotBlank() -> loadCover(manualArtwork)
            item.mediaMetadata.artworkData?.isNotEmpty() == true &&
                loadCoverFromMediaMetadata(mediaId, item.mediaMetadata.artworkData!!) -> Unit
            track.id.startsWith("local:") && track.artwork.isNotBlank() -> loadCover(track.artwork)
            track.id.startsWith("local:") -> findLocalAlbumArtwork(track)
            else -> {
                val artwork = item.mediaMetadata.artworkUri?.toString().orEmpty().ifBlank { track.artwork }
                if (artwork.isNotBlank()) loadCover(artwork)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // Returning from background must not reopen the search keyboard.
        if (::searchInput.isInitialized) {
            searchInput.clearFocus()
            (getSystemService(Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager)
                .hideSoftInputFromWindow(searchInput.windowToken, 0)
        }
        progressTask?.let { progressHandler.removeCallbacks(it); progressHandler.post(it) }
        // Reconnect may finish just after onResume. Retry once so the main player
        // restores its own image even when the notification already has artwork.
        progressHandler.postDelayed({
            val current = controller
            if (current != null) {
                refreshCurrentTrackArtwork(current)
            } else {
                progressHandler.postDelayed({
                    controller?.let { refreshCurrentTrackArtwork(it) }
                }, 700L)
            }
        }, 450L)
        if (::auroraVisualizer.isInitialized) {
            refreshAuroraVisualizer()
            // The service/session can become ready just after Activity.onResume().
            // Retry briefly instead of leaving the visualizer detached from audio.
            progressHandler.postDelayed({ refreshAuroraVisualizer() }, 300L)
            progressHandler.postDelayed({ refreshAuroraVisualizer() }, 900L)
            progressHandler.postDelayed({ refreshAuroraVisualizer() }, 1800L)
        }
    }

    override fun onStart() {
        super.onStart()
        if (controllerFuture == null) connectMediaController()
    }

    override fun onStop() {
        // Media3 requires internal MediaControllers to be unbound when the task is
        // dismissed. Releasing on every stop is safe: the service/session continues
        // playback while minimized, and onStart reconnects the UI controller.
        saveLastPlayback(controller)
        releaseMediaController()
        super.onStop()
    }

    override fun onDestroy() {
        saveLastPlayback(controller)
        if (::embeddedVideoView.isInitialized) embeddedVideoView.releaseView()
        releaseMediaController()
        // Do not close MusicService from Activity.onDestroy(): Android may destroy
        // the Activity while the app is merely in the background (for example under
        // memory pressure). The playback service must keep its MediaSession and
        // notification card alive. MusicService.onTaskRemoved() owns full cleanup
        // when the user actually dismisses the app task from Recents.
        progressTask?.let { progressHandler.removeCallbacks(it) }
        progressHandler.removeCallbacksAndMessages(null)
        if (::auroraVisualizer.isInitialized) auroraVisualizer.stopAnimation()
        executor.shutdownNow()
        thumbnailExecutor.shutdownNow()
        super.onDestroy()
    }
    // Prefer artwork bytes already supplied by the active MediaSession. Android's
    // notification can have a decoded cover even when the corresponding URI is absent
    // or not usable by the Activity (common with embedded local-file artwork).
    private fun loadCoverFromMediaMetadata(
        mediaId: String,
        artworkBytes: ByteArray,
        onFailure: (() -> Unit)? = null
    ): Boolean {
        if (!::coverImage.isInitialized || mediaId.isBlank() || artworkBytes.isEmpty()) return false
        val requestId = ++coverRequestId
        val digest = java.security.MessageDigest.getInstance("SHA-256")
            .digest(artworkBytes)
            .take(8)
            .joinToString("") { "%02x".format(it) }
        val cacheKey = "media-session:$mediaId:$digest"
        coverMemoryCache.get(cacheKey)?.let { cached ->
            if (controller?.currentMediaItem?.mediaId == mediaId) coverImage.setImageBitmap(cached)
            return true
        }
        thumbnailExecutor.execute {
            try {
                val bitmap = decodeArtwork(artworkBytes, 1200)
                if (bitmap == null) {
                    runOnUiThread {
                        if (requestId == coverRequestId &&
                            controller?.currentMediaItem?.mediaId == mediaId) {
                            onFailure?.invoke()
                        }
                    }
                    return@execute
                }
                coverMemoryCache.put(cacheKey, bitmap)
                runOnUiThread {
                    if (requestId == coverRequestId &&
                        controller?.currentMediaItem?.mediaId == mediaId) {
                        coverImage.setImageBitmap(bitmap)
                    }
                }
            } catch (_: Exception) {
                runOnUiThread {
                    if (requestId == coverRequestId &&
                        controller?.currentMediaItem?.mediaId == mediaId) {
                        onFailure?.invoke()
                    }
                }
            }
        }
        return true
    }

}