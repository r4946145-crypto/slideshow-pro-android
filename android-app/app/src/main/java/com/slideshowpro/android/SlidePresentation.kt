package com.slideshowpro.android

import android.content.Context
import android.content.DialogInterface
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.VideoView
import androidx.core.view.WindowCompat
import android.app.Presentation
import android.view.Display

/**
 * AudienceView for Android: a borderless Presentation window on the external
 * TV/projector display. It contains ONLY ONE current slide (or blank/freeze/video)
 * stretched to 100% of the display. No presenter widgets ever live here.
 */
class SlidePresentation(
    context: Context,
    display: Display,
    private val onDismissed: () -> Unit,
    private val onVideoEnd: () -> Unit = {}
) : Presentation(context, display) {

    private lateinit var root: FrameLayout
    private lateinit var slideView: ImageView
    private lateinit var videoView: VideoView
    private var lastBitmap: Bitmap? = null
    private var blank: Int? = null
    private var frozen: Bitmap? = null
    private var videoUri: Uri? = null
    private var playingUri: Uri? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window?.let { w ->
            // Presentation sets TYPE_PRESENTATION itself.
            w.addFlags(
                WindowManager.LayoutParams.FLAG_FULLSCREEN or
                    WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
            )
            w.setLayout(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT
            )
            WindowCompat.setDecorFitsSystemWindows(w, false)
            // Presentation has no title bar; make absolutely sure there is no decoration.
            if (Build.VERSION.SDK_INT >= 30) {
                w.setDecorFitsSystemWindows(false)
            }
            w.attributes = w.attributes.apply {
                gravity = Gravity.FILL
                flags = flags or WindowManager.LayoutParams.FLAG_FULLSCREEN
            }
        }

        root = FrameLayout(context).apply { setBackgroundColor(Color.BLACK) }
        slideView = ImageView(context).apply {
            scaleType = ImageView.ScaleType.FIT_XY // fill 100% width and height, no borders/letterbox
        }
        videoView = VideoView(context).apply {
            visibility = View.GONE
            setOnCompletionListener { clearVideo(); onVideoEnd() }
            setOnErrorListener { _, _, _ -> clearVideo(); onVideoEnd(); true }
        }
        root.addView(slideView, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        root.addView(videoView, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        setContentView(root)
        setOnDismissListener(DialogInterface.OnDismissListener { onDismissed() })
        render()
    }

    /** Show exactly one current slide on the whole external display. */
    fun showSlide(bitmap: Bitmap?) {
        lastBitmap = bitmap
        blank = null
        frozen = null
        videoUri = null
        render()
    }

    fun showBlank(color: Int?) {
        blank = color
        render()
    }

    /** Freeze the TV on the given frame while the presenter keeps navigating. */
    fun showFrozen(bitmap: Bitmap?) {
        frozen = bitmap
        blank = null
        videoUri = null
        render()
    }

    /** Play a workout (or any) video on the external display. */
    fun showVideo(uri: Uri?): Boolean {
        return try {
            videoUri = uri
            blank = null
            frozen = null
            render()
            true
        } catch (_: Exception) {
            false
        }
    }

    fun clearVideo() {
        videoUri = null
        render()
    }

    private fun render() {
        if (!::slideView.isInitialized) return
        try {
            if (videoUri != null) {
                videoView.visibility = View.VISIBLE
                slideView.visibility = View.GONE
                if (playingUri != videoUri || !videoView.isPlaying) {
                    playingUri = videoUri
                    videoView.setVideoURI(videoUri)
                    videoView.start()
                }
                return
            }
            playingUri = null
            videoView.visibility = View.GONE
            videoView.stopPlayback()
            slideView.visibility = View.VISIBLE
            when {
                blank != null -> {
                    root.setBackgroundColor(blank!!)
                    slideView.setImageDrawable(null)
                }
                frozen != null -> {
                    root.setBackgroundColor(Color.BLACK)
                    slideView.setImageBitmap(frozen)
                }
                else -> {
                    root.setBackgroundColor(Color.BLACK)
                    slideView.setImageBitmap(lastBitmap)
                }
            }
        } catch (_: Exception) {
            // Display may have been disconnected mid-render; onDismiss will clean up.
        }
    }

    override fun onStop() {
        try {
            if (::videoView.isInitialized) videoView.stopPlayback()
        } catch (_: Exception) {
        }
        super.onStop()
    }
}
