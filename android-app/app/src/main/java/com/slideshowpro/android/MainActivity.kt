package com.slideshowpro.android

import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.app.Presentation
import android.content.Context
import android.content.DialogInterface
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.hardware.display.DisplayManager
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Display
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.Window
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import android.widget.VideoView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import java.io.File

/**
 * PresenterView on the phone/tablet: current + next slide, notes, controls.
 * AudienceView (SlidePresentation) lives on the external TV/projector display
 * and receives ONLY the single current slide, stretched to 100% of that display.
 */
class MainActivity : AppCompatActivity() {

    private lateinit var imgCurrent: ImageView
    private lateinit var imgNext: ImageView
    private lateinit var tvCurrentLabel: TextView
    private lateinit var tvNextLabel: TextView
    private lateinit var tvNotes: TextView
    private lateinit var tvStatus: TextView
    private lateinit var tvStars: TextView
    private lateinit var tvTimer: TextView
    private lateinit var btnTimer: Button
    private lateinit var btnMusic: Button
    private lateinit var btnFreeze: Button

    private lateinit var deck: Deck
    private var index = 0
    private var blankMode: Int? = null
    private var frozenBitmap: Bitmap? = null
    private var presentation: SlidePresentation? = null
    private var suppressDismiss = false
    private var rehearsalDialog: Dialog? = null
    private var rehearsalImage: ImageView? = null
    private var workoutPlaying = false
    private var workoutUris: List<Uri> = emptyList()
    private var timerSeconds = 0
    private var timerRunning = false
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var starStore: StarStore
    private lateinit var music: MusicPlayer

    private val displayManager by lazy { getSystemService(Context.DISPLAY_SERVICE) as DisplayManager }
    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) = syncPresentation()
        override fun onDisplayRemoved(displayId: Int) = syncPresentation()
        override fun onDisplayChanged(displayId: Int) = syncPresentation()
    }
    private val timerTick = object : Runnable {
        override fun run() {
            if (timerRunning) {
                timerSeconds++
                updateTimer()
                handler.postDelayed(this, 1000)
            }
        }
    }

    private val openPptxLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) importPptx(uri)
    }
    private val pickMusicLauncher = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) {
            music.addTracks(uris)
            music.play()
            updateStatus()
        }
    }
    private val pickVideoLauncher = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) {
            workoutUris = uris
            if (uris.size == 1) playWorkout(uris.first())
            else {
                val names = uris.mapIndexed { i, u -> "${i + 1}. " + (u.lastPathSegment ?: "Видео $i") }.toTypedArray()
                AlertDialog.Builder(this)
                    .setTitle("Выберите видео для разминки")
                    .setItems(names) { _, which -> playWorkout(uris[which]) }
                    .setNegativeButton("Отмена", null)
                    .show()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_NO)
        setContentView(R.layout.activity_presenter)
        window?.let { WindowCompat.setDecorFitsSystemWindows(it, true) }

        imgCurrent = findViewById(R.id.imgCurrent)
        imgNext = findViewById(R.id.imgNext)
        tvCurrentLabel = findViewById(R.id.tvCurrentLabel)
        tvNextLabel = findViewById(R.id.tvNextLabel)
        tvNotes = findViewById(R.id.tvNotes)
        tvStatus = findViewById(R.id.tvStatus)
        tvStars = findViewById(R.id.tvStars)
        tvTimer = findViewById(R.id.tvTimer)
        btnTimer = findViewById(R.id.btnTimer)
        btnMusic = findViewById(R.id.btnMusic)
        btnFreeze = findViewById(R.id.btnFreeze)

        deck = AssetDeck(this)
        starStore = StarStore(this)
        music = MusicPlayer(this) { updateStatus() }

        findViewById<Button>(R.id.btnPrev).setOnClickListener { previousSlide() }
        findViewById<Button>(R.id.btnNext).setOnClickListener { nextSlide() }
        findViewById<Button>(R.id.btnGo).setOnClickListener { askSlideNumber() }
        findViewById<Button>(R.id.btnBlack).setOnClickListener { toggleBlank(Color.BLACK) }
        findViewById<Button>(R.id.btnWhite).setOnClickListener { toggleBlank(Color.WHITE) }
        btnFreeze.setOnClickListener { toggleFreeze() }
        findViewById<Button>(R.id.btnStars).setOnClickListener { showStarsDialog() }
        findViewById<Button>(R.id.btnVideo).setOnClickListener {
            pickVideoLauncher.launch(arrayOf("video/*"))
        }
        findViewById<Button>(R.id.btnRehearsal).setOnClickListener { showRehearsal() }
        findViewById<Button>(R.id.btnRescan).setOnClickListener {
            syncPresentation()
            Toast.makeText(this,
                if (presentation != null) "Внешний экран подключён" else "Внешний экран не найден",
                Toast.LENGTH_SHORT).show()
        }
        findViewById<Button>(R.id.btnOpen).setOnClickListener {
            openPptxLauncher.launch(arrayOf(
                "application/vnd.openxmlformats-officedocument.presentationml.presentation",
                "application/zip", "*/*"))
        }
        btnMusic.setOnClickListener {
            if (music.count == 0) pickMusicLauncher.launch(arrayOf("audio/*"))
            else music.toggle()
        }
        findViewById<Button>(R.id.btnWorkout).setOnClickListener {
            pickVideoLauncher.launch(arrayOf("video/*"))
        }
        btnTimer.setOnClickListener {
            timerRunning = !timerRunning
            btnTimer.text = if (timerRunning) "Таймер ⏸" else "Таймер ▶"
            if (timerRunning) handler.post(timerTick)
        }
        findViewById<Button>(R.id.btnTimerReset).setOnClickListener {
            timerRunning = false
            timerSeconds = 0
            btnTimer.text = "Таймер ▶"
            handler.removeCallbacks(timerTick)
            updateTimer()
        }

        // Swipe left/right on the current slide to navigate
        var touchX = 0f
        imgCurrent.setOnTouchListener { _, ev ->
            when (ev.action) {
                MotionEvent.ACTION_DOWN -> touchX = ev.x
                MotionEvent.ACTION_UP -> {
                    val dx = ev.x - touchX
                    if (dx < -40) nextSlide()
                    else if (dx > 40) previousSlide()
                }
            }
            false
        }

        updateStars()
        showSlide(0)
        syncPresentation()
        // Extended edition adds extra teacher tools (only present in the "extended" flavor).
        try {
            Class.forName("com.slideshowpro.android.ExtendedFeatures")
                .getMethod("install", MainActivity::class.java)
                .invoke(null, this)
        } catch (_: Throwable) {
        }
    }

    override fun onResume() {
        super.onResume()
        displayManager.registerDisplayListener(displayListener, null)
        syncPresentation()
    }

    override fun onPause() {
        try { displayManager.unregisterDisplayListener(displayListener) } catch (_: Exception) {}
        super.onPause()
    }

    override fun onDestroy() {
        handler.removeCallbacks(timerTick)
        music.stop()
        dismissPresentation()
        rehearsalDialog?.dismiss()
        deck.close()
        super.onDestroy()
    }

    // ---------- Presentation API (TV / external display) ----------

    private fun syncPresentation() {
        val displays = try {
            displayManager.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION)
                .filter { it.displayId != Display.DEFAULT_DISPLAY }
        } catch (_: Exception) { emptyList() }
        val currentId = presentation?.display?.displayId
        val target = if (currentId != null && displays.any { it.displayId == currentId }) {
            displays.first { it.displayId == currentId }
        } else displays.firstOrNull()

        if (target == null) {
            dismissPresentation()
            updateStatus()
            return
        }
        if (presentation == null || presentation?.display?.displayId != target.displayId) {
            dismissPresentation()
            try {
                presentation = SlidePresentation(
                    context = this,
                    display = target,
                    onDismissed = {
                        if (!suppressDismiss) {
                            presentation = null
                            syncPresentation()
                        }
                    },
                    onVideoEnd = {
                        workoutPlaying = false
                        music.resumeAfterWorkout()
                        pushToPresentation()
                    }
                )
                presentation?.show()
            } catch (_: Exception) {
                presentation = null
            }
        }
        pushToPresentation()
        updateStatus()
    }

    private fun dismissPresentation() {
        suppressDismiss = true
        try { presentation?.dismiss() } catch (_: Exception) {}
        suppressDismiss = false
        presentation = null
    }

    /** The ONLY place that sends pixels to the TV: one current slide. */
    private fun pushToPresentation() {
        val p = presentation ?: return
        if (workoutPlaying) return
        try {
            when {
                blankMode != null -> p.showBlank(blankMode)
                frozenBitmap != null -> p.showFrozen(frozenBitmap)
                else -> p.showSlide(deck.bitmap(this, index))
            }
        } catch (_: Exception) {}
    }

    // ---------- Slides ----------

    private fun showSlide(newIndex: Int) {
        index = newIndex.coerceIn(0, deck.count - 1)
        imgCurrent.setImageBitmap(deck.bitmap(this, index))
        imgNext.setImageBitmap(deck.bitmap(this, index + 1))
        tvCurrentLabel.text = getString(R.string.current_label, index + 1, deck.count)
        tvNextLabel.text = if (index + 1 < deck.count) {
            getString(R.string.next_label, deck.title(index + 1))
        } else "Далее: конец презентации"
        tvNotes.text = deck.notes(index).ifBlank { getString(R.string.notes_empty) }
        pushToPresentation()
        updateRehearsalImage()
        updateStatus()
    }

    private fun nextSlide() = showSlide(index + 1)
    private fun previousSlide() = showSlide(index - 1)

    private fun toggleBlank(color: Int) {
        blankMode = if (blankMode == color) null else color
        pushToPresentation()
        updateStatus()
    }

    private fun toggleFreeze() {
        frozenBitmap = if (frozenBitmap == null) {
            deck.bitmap(this, index)?.copy(Bitmap.Config.ARGB_8888, false)
        } else null
        btnFreeze.text = if (frozenBitmap != null) "Разморозить ТВ" else "Заморозка ТВ"
        pushToPresentation()
        Toast.makeText(this,
            if (frozenBitmap != null) "ТВ заморожен, вы листаете слайды" else "ТВ снова показывает слайды",
            Toast.LENGTH_SHORT).show()
    }

    private fun askSlideNumber() {
        val input = EditText(this).apply {
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            hint = "1..${deck.count}"
        }
        AlertDialog.Builder(this)
            .setTitle("Перейти к слайду")
            .setView(input)
            .setPositiveButton("Перейти") { _, _ ->
                val n = input.text.toString().toIntOrNull()
                if (n != null && n in 1..deck.count) showSlide(n - 1)
                else Toast.makeText(this, "Введите число от 1 до ${deck.count}", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun importPptx(uri: Uri) {
        try {
            val tmp = File(cacheDir, "imported.pptx")
            contentResolver.openInputStream(uri)?.use { input ->
                tmp.outputStream().use { output -> input.copyTo(output) }
            } ?: throw IllegalStateException("Не удалось прочитать файл")
            val newDeck = PptxDeck.fromFile(tmp, uri.lastPathSegment ?: "Презентация")
            deck.close()
            deck = newDeck
            index = 0
            blankMode = null
            frozenBitmap = null
            btnFreeze.text = "Заморозка ТВ"
            showSlide(0)
            syncPresentation()
            Toast.makeText(this, "Загружено: ${deck.name} (${deck.count} слайдов)", Toast.LENGTH_LONG).show()
        } catch (e: Exception) {
            Toast.makeText(this, "Ошибка открытия PPTX: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    // ---------- Music / Workouts ----------

    private fun playWorkout(uri: Uri) {
        workoutPlaying = true
        music.pauseForWorkout()
        val onTv = try { presentation?.showVideo(uri) ?: false } catch (_: Exception) { false }
        if (!onTv) showPhoneVideoDialog(uri)
        updateStatus()
    }

    private fun showPhoneVideoDialog(uri: Uri) {
        var dialog: Dialog? = null
        val v = VideoView(this).apply {
            setVideoURI(uri)
            setOnCompletionListener {
                workoutPlaying = false
                dialog?.dismiss()
                music.resumeAfterWorkout()
                pushToPresentation()
            }
            setOnErrorListener { _, _, _ ->
                workoutPlaying = false
                dialog?.dismiss()
                music.resumeAfterWorkout()
                pushToPresentation()
                true
            }
        }
        val d = Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        dialog = d
        d.setContentView(v, WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT))
        d.setOnDismissListener {
            workoutPlaying = false
            music.resumeAfterWorkout()
            pushToPresentation()
        }
        d.show()
        v.start()
    }

    // ---------- Rehearsal (single slide on phone, when no TV) ----------

    private fun showRehearsal() {
        if (rehearsalDialog != null) {
            rehearsalDialog?.dismiss()
            return
        }
        val img = ImageView(this).apply { scaleType = ImageView.ScaleType.FIT_XY }
        rehearsalImage = img
        val dialog = Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        dialog.setContentView(img, WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT))
        dialog.window?.let { w ->
            w.addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN or WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            WindowCompat.setDecorFitsSystemWindows(w, false)
            if (android.os.Build.VERSION.SDK_INT >= 30) w.setDecorFitsSystemWindows(false)
            WindowInsetsControllerCompat(w, img).hide(WindowInsetsCompat.Type.systemBars())
        }
        rehearsalDialog = dialog
        dialog.setOnDismissListener {
            rehearsalDialog = null
            rehearsalImage = null
            WindowCompat.setDecorFitsSystemWindows(window, true)
        }
        dialog.show()
        updateRehearsalImage()
    }

    private fun updateRehearsalImage() {
        rehearsalImage?.setImageBitmap(deck.bitmap(this, index))
    }

    // ---------- Stars / Timer / Status ----------

    private fun showStarsDialog() {
        val names = starStore.names()
        val counts = starStore.counts()
        val items = names.map { "${it}: ⭐ ${counts[it] ?: 0}" }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("⭐ +1 кому?")
            .setItems(items) { _, which ->
                starStore.addPoints(names[which], 1)
                updateStars()
                showStarsDialog()
            }
            .setPositiveButton("+ Имя") { _, _ -> askStarName() }
            .setNeutralButton("Сброс") { _, _ -> starStore.reset(); updateStars() }
            .setNegativeButton("Закрыть", null)
            .show()
    }

    private fun askStarName() {
        val input = EditText(this).apply { hint = "Имя участника" }
        AlertDialog.Builder(this)
            .setTitle("Добавить участника")
            .setView(input)
            .setPositiveButton("Добавить") { _, _ ->
                val name = input.text.toString().trim()
                if (name.isNotEmpty()) {
                    starStore.addName(name)
                    updateStars()
                }
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun updateStars() {
        val c = starStore.counts()
        tvStars.text = "⭐ " + c.entries.joinToString("  •  ") { "${it.key}: ${it.value}" }
    }

    private fun updateTimer() {
        val m = timerSeconds / 60
        val s = timerSeconds % 60
        tvTimer.text = "%02d:%02d".format(m, s)
    }

    private fun updateStatus() {
        val tv = if (presentation != null) {
            "ТВ: только слайд ${index + 1} / ${deck.count}"
        } else getString(R.string.tv_disconnected)
        tvStatus.text = "$tv  •  ${deck.name}  •  ${music.currentName}"
    }

    // ---------- Hardware keys (Bluetooth keyboard / TV remote) ----------

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_SPACE, KeyEvent.KEYCODE_PAGE_DOWN -> { nextSlide(); return true }
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_PAGE_UP -> { previousSlide(); return true }
            KeyEvent.KEYCODE_B -> { toggleBlank(Color.BLACK); return true }
            KeyEvent.KEYCODE_W -> { toggleBlank(Color.WHITE); return true }
            KeyEvent.KEYCODE_F -> { toggleFreeze(); return true }
            KeyEvent.KEYCODE_ESCAPE -> {
                if (rehearsalDialog != null) rehearsalDialog?.dismiss()
                else dismissPresentation()
                updateStatus()
                return true
            }
        }
        return super.onKeyDown(keyCode, event)
    }
}
