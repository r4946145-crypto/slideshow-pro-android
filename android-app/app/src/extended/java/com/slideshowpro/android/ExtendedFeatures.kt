package com.slideshowpro.android

import android.app.AlertDialog
import android.content.Context
import android.graphics.Color
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import kotlin.random.Random

/**
 * Extra teacher tools bundled only in the "extended" product flavor:
 * random student picker, built-in teacher's guide with search, auto-advance,
 * screen wake lock, haptics, slide progress bar and extended settings.
 */
object ExtendedFeatures {
    private const val PREFS = "slideshow_pro_extended"
    private val handler = Handler(Looper.getMainLooper())
    private var autoRunnable: Runnable? = null
    private var watchRunnable: Runnable? = null
    private var lastIndex = -1
    private var progressBar: ProgressBar? = null

    @JvmStatic
    fun install(activity: MainActivity) {
        val prefs = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val stars = StarStore(activity)

        if (prefs.getBoolean("keep_awake", true)) {
            activity.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }

        // Progress bar at the top of the presenter screen (never appears on TV)
        val root = activity.findViewById<View>(R.id.root) as? LinearLayout
        if (root != null) {
            val bar = ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply {
                max = 100
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    (3 * activity.resources.displayMetrics.density).toInt()
                )
                progressTintList = android.content.res.ColorStateList.valueOf(Color.parseColor("#FFD166"))
            }
            root.addView(bar, 1)
            progressBar = bar
        }

        // Extra buttons on the third controls row
        val anchor = activity.findViewById<View>(R.id.btnTimerReset)
        val row = anchor.parent as? LinearLayout
        if (row != null) {
            fun add(text: String, click: (View) -> Unit) {
                row.addView(Button(activity).apply {
                    this.text = text
                    setTextColor(Color.parseColor("#F1F5FF"))
                    setBackgroundColor(Color.parseColor("#1A2B58"))
                    setPadding(24, 16, 24, 16)
                    setOnClickListener(click)
                })
            }
            add("🎲 Кто ответит?") { showRandomPicker(activity, stars) }
            add("📖 Методичка") { showManualDialog(activity) }
            add("🖼 Все слайды") { showSlideBrowser(activity) }
            add("⏱ Авто-показ") { toggleAutoAdvance(activity, prefs) }
            add("⚙️ Ещё") { showSettings(activity, prefs) }
        }

        // Watch slide index: haptics + progress bar
        val indexField = try {
            MainActivity::class.java.getDeclaredField("index").apply { isAccessible = true }
        } catch (_: Throwable) {
            null
        }
        watchRunnable = object : Runnable {
            override fun run() {
                val idx = try { indexField?.getInt(activity) ?: -1 } catch (_: Throwable) { -1 }
                val count = try {
                    MainActivity::class.java.getDeclaredField("deck")
                        .apply { isAccessible = true }.get(activity)
                        .let { (it as Deck).count }
                } catch (_: Throwable) { 100 }
                if (idx >= 0) {
                    progressBar?.max = count.coerceAtLeast(1)
                    progressBar?.progress = idx + 1
                    if (lastIndex != -1 && idx != lastIndex && prefs.getBoolean("haptics", true)) {
                        vibrate(activity)
                    }
                    lastIndex = idx
                }
                handler.postDelayed(this, 350)
            }
        }
        handler.post(watchRunnable!!)
        syncAutoAdvance(activity, prefs)
    }

    private fun vibrate(context: Context) {
        try {
            val v = context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator ?: return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                v.vibrate(VibrationEffect.createOneShot(18, 70))
            } else {
                @Suppress("DEPRECATION")
                v.vibrate(18)
            }
        } catch (_: Throwable) {
        }
    }

    private fun nextSlide(activity: MainActivity) {
        activity.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_RIGHT))
        activity.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_RIGHT))
        activity.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_RIGHT))
    }

    private fun syncAutoAdvance(activity: MainActivity, prefs: android.content.SharedPreferences) {
        autoRunnable?.let { handler.removeCallbacks(it) }
        autoRunnable = null
        val seconds = prefs.getInt("auto_advance_sec", 0)
        if (seconds <= 0) return
        val task = object : Runnable {
            override fun run() {
                nextSlide(activity)
                handler.postDelayed(this, seconds * 1000L)
            }
        }
        autoRunnable = task
        handler.postDelayed(task, seconds * 1000L)
    }

    private fun toggleAutoAdvance(activity: MainActivity, prefs: android.content.SharedPreferences) {
        val current = prefs.getInt("auto_advance_sec", 0)
        if (current > 0) {
            prefs.edit().putInt("auto_advance_sec", 0).apply()
            syncAutoAdvance(activity, prefs)
            Toast.makeText(activity, "Авто-переход выключен", Toast.LENGTH_SHORT).show()
        } else {
            showSettings(activity, prefs)
        }
    }

    private fun showRandomPicker(activity: MainActivity, stars: StarStore) {
        val names = stars.names()
        if (names.isEmpty()) {
            Toast.makeText(activity, "Сначала добавьте имена в «⭐ +1 кому?»", Toast.LENGTH_LONG).show()
            return
        }
        var last = ""
        val tv = TextView(activity).apply {
            text = "Нажмите «Выбрать»"
            textSize = 28f
            gravity = Gravity.CENTER
            setPadding(24, 36, 24, 36)
            setTextColor(Color.parseColor("#FFD166"))
        }
        val dlg = AlertDialog.Builder(activity)
            .setTitle("🎲 Кто ответит?")
            .setView(tv)
            .setPositiveButton("Выбрать") { _, _ -> }
            .setNeutralButton("⭐ +1 выбранному") { _, _ ->
                val name = tv.text.toString()
                if (name in names) {
                    stars.addPoints(name, 1)
                    Toast.makeText(activity, "⭐ $name: ${stars.counts()[name] ?: 0}", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("Закрыть", null)
            .create()
        dlg.setOnShowListener {
            dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val pool = if (names.size > 1) names.filter { it != last } else names
                val chosen = pool[Random.nextInt(pool.size)]
                last = chosen
                tv.text = chosen
                vibrate(activity)
            }
        }
        dlg.show()
    }

    private fun readAsset(activity: MainActivity, name: String): String = try {
        activity.assets.open("metodichka/$name").use { it.bufferedReader().readText() }
    } catch (_: Throwable) {
        "Файл не найден: $name"
    }

    private fun showManualDialog(activity: MainActivity) {
        val files = try {
            activity.assets.list("metodichka")?.filter { it.endsWith(".txt") }?.sorted() ?: emptyList()
        } catch (_: Throwable) {
            emptyList()
        }
        if (files.isEmpty()) {
            Toast.makeText(activity, "Методичка не включена в эту сборку", Toast.LENGTH_SHORT).show()
            return
        }
        val tv = TextView(activity).apply {
            textSize = 15f
            setTextColor(Color.parseColor("#E6EEFF"))
            setPadding(20, 16, 20, 20)
        }
        val search = android.widget.EditText(activity).apply {
            hint = "Поиск по методичке..."
            setTextColor(Color.parseColor("#F1F5FF"))
            setHintTextColor(Color.parseColor("#90A4C8"))
            setPadding(20, 12, 20, 12)
        }
        val scroll = ScrollView(activity).apply { addView(tv) }
        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            addView(search)
            addView(scroll, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        }
        var current = files.first()
        fun paint(query: String = "") {
            val txt = readAsset(activity, current)
            tv.text = if (query.isBlank()) txt else {
                val lines = txt.lineSequence().filter { it.contains(query, true) }.toList()
                if (lines.isEmpty()) "Ничего не найдено по запросу «$query»"
                else "Найдено строк: ${lines.size}\n\n" + lines.joinToString("\n")
            }
            scroll.scrollTo(0, 0)
        }
        paint()
        search.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = paint(s.toString())
            override fun afterTextChanged(s: android.text.Editable?) {}
        })
        val dlg = AlertDialog.Builder(activity)
            .setTitle("📖 Методичка учителя")
            .setView(box)
            .setPositiveButton("Файл") { _, _ ->
                AlertDialog.Builder(activity)
                    .setTitle("Выберите документ")
                    .setItems(files.toTypedArray()) { _, i -> current = files[i]; paint(search.text.toString()) }
                    .show()
            }
            .setNegativeButton("Закрыть", null)
            .create()
        dlg.show()
        dlg.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
    }

    /** Full-resolution slide browser: thumbnails from bundled slides_hd, tap to jump. */
    private fun showSlideBrowser(activity: MainActivity) {
        val names = try {
            activity.assets.list("slides_hd")?.filter { it.endsWith(".png") }?.sorted() ?: emptyList()
        } catch (_: Throwable) {
            emptyList()
        }
        if (names.isEmpty()) {
            Toast.makeText(activity, "Галерея слайдов не включена в сборку", Toast.LENGTH_SHORT).show()
            return
        }
        val current = try {
            MainActivity::class.java.getDeclaredField("index").apply { isAccessible = true }.getInt(activity)
        } catch (_: Throwable) { 0 }
        showSlideBrowserAt(activity, names, current.coerceIn(0, names.size - 1))
    }

    private fun showSlideBrowserAt(activity: MainActivity, names: List<String>, start: Int) {
        var at = start
        val showMethod = try {
            MainActivity::class.java.getDeclaredMethod("showSlide", Int::class.javaPrimitiveType)
                .apply { isAccessible = true }
        } catch (_: Throwable) { null }
        val pic = android.widget.ImageView(activity).apply {
            adjustViewBounds = true
            scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
            setPadding(16, 12, 16, 12)
        }
        val label = TextView(activity).apply {
            textSize = 16f
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#14203D"))
        }
        fun paint() {
            val opts = android.graphics.BitmapFactory.Options().apply { inSampleSize = 6 }
            val bmp = try {
                activity.assets.open("slides_hd/" + names[at]).use { s ->
                    android.graphics.BitmapFactory.decodeStream(s, null, opts)
                }
            } catch (_: Throwable) { null }
            pic.setImageBitmap(bmp)
            label.text = "Слайд ${at + 1} из ${names.size}"
        }
        paint()
        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            addView(label)
            addView(pic, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        }
        AlertDialog.Builder(activity)
            .setTitle("🖼 Галерея слайдов")
            .setView(box)
            .setPositiveButton("Перейти") { _, _ -> showMethod?.invoke(activity, at) }
            .setNeutralButton("Следующий →") { _, _ -> showSlideBrowserAt(activity, names, (at + 1) % names.size) }
            .setNegativeButton("Закрыть", null)
            .show()
    }

    private fun showSettings(activity: MainActivity, prefs: android.content.SharedPreferences) {
        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(22, 10, 22, 10)
        }
        val keep = CheckBox(activity).apply {
            text = "Не гасить экран во время показа"
            isChecked = prefs.getBoolean("keep_awake", true)
        }
        val vibe = CheckBox(activity).apply {
            text = "Вибрация при смене слайда"
            isChecked = prefs.getBoolean("haptics", true)
        }
        val secLabel = TextView(activity).apply {
            text = "Авто-переход: ${prefs.getInt("auto_advance_sec", 0)} с (0 = выключен)"
            setPadding(0, 12, 0, 4)
            textSize = 14f
        }
        val seek = SeekBar(activity).apply {
            max = 60
            progress = prefs.getInt("auto_advance_sec", 0)
        }
        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                secLabel.text = "Авто-переход: $p с (0 = выключен)"
            }
            override fun onStartTrackingTouch(s: SeekBar?) {}
            override fun onStopTrackingTouch(s: SeekBar?) {}
        })
        box.addView(keep); box.addView(vibe); box.addView(secLabel); box.addView(seek)
        AlertDialog.Builder(activity)
            .setTitle("⚙️ Расширенные настройки")
            .setView(box)
            .setPositiveButton("Сохранить") { _, _ ->
                val sec = seek.progress
                prefs.edit()
                    .putBoolean("keep_awake", keep.isChecked)
                    .putBoolean("haptics", vibe.isChecked)
                    .putInt("auto_advance_sec", sec)
                    .apply()
                if (keep.isChecked) activity.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                else activity.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                syncAutoAdvance(activity, prefs)
                Toast.makeText(activity, "Настройки сохранены", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Отмена", null)
            .show()
    }
}
