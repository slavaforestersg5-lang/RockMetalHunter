package com.rockmetalhunter

import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView

/**
 * Inline video surface owned by MainActivity. The same Media3 Player instance is
 * temporarily attached to a fullscreen PlayerView; playback is never recreated.
 */
@UnstableApi
class EmbeddedVideoView(context: Context) : FrameLayout(context) {
    private val inlinePlayerView = PlayerView(context)
    private var fullscreenDialog: Dialog? = null
    private var currentPlayer: Player? = null

    init {
        setBackgroundColor(Color.BLACK)
        clipToPadding = true
        clipChildren = true

        inlinePlayerView.useController = false
        inlinePlayerView.resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
        inlinePlayerView.setShutterBackgroundColor(Color.BLACK)
        addView(inlinePlayerView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

        val fullscreen = TextView(context).apply {
            text = "⛶"
            textSize = 27f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            contentDescription = "На весь екран"
            setBackgroundColor(0x99000000.toInt())
            setPadding(10, 2, 10, 2)
            isClickable = true
            isFocusable = true
            setOnClickListener { showFullscreen() }
        }
        addView(fullscreen, LayoutParams(dp(48), dp(44), Gravity.BOTTOM or Gravity.END).apply {
            rightMargin = dp(8)
            bottomMargin = dp(8)
        })
    }

    fun setPlayer(player: Player?) {
        currentPlayer = player
        if (fullscreenDialog == null) inlinePlayerView.player = player
    }

    fun releaseView() {
        fullscreenDialog?.dismiss()
        fullscreenDialog = null
        inlinePlayerView.player = null
        currentPlayer = null
    }

    private fun showFullscreen() {
        val player = currentPlayer ?: return
        if (fullscreenDialog?.isShowing == true) return

        val dialog = Dialog(context, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        val container = FrameLayout(context).apply { setBackgroundColor(Color.BLACK) }
        val fullscreenPlayerView = PlayerView(context).apply {
            useController = true
            controllerShowTimeoutMs = 2500
            resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
            setShutterBackgroundColor(Color.BLACK)
            this.player = player
        }
        container.addView(fullscreenPlayerView, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        ))
        dialog.setContentView(container)
        dialog.setOnDismissListener {
            fullscreenPlayerView.player = null
            inlinePlayerView.player = currentPlayer
            fullscreenDialog = null
        }
        fullscreenDialog = dialog
        inlinePlayerView.player = null
        dialog.show()
        dialog.window?.apply {
            setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT)
            decorView.systemUiVisibility = (
                View.SYSTEM_UI_FLAG_FULLSCREEN or
                    View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                    View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
                    View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                    View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                )
        }
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt().coerceAtLeast(1)
}
