package com.slideshowpro.android

import android.content.Context
import android.content.SharedPreferences
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject

/** Background music player (local audio files picked by the teacher). */
class MusicPlayer(private val context: Context, private val onState: (String) -> Unit) {
    private var player: MediaPlayer? = null
    private val tracks = mutableListOf<Uri>()
    private var index = -1
    private var pausedByWorkout = false
    var playing: Boolean = false
        private set
    var volume: Float = 0.35f
        set(value) {
            field = value.coerceIn(0f, 1f)
            try { player?.setVolume(field, field) } catch (_: Exception) {}
        }

    val count: Int get() = tracks.size
    val currentName: String get() = if (index in tracks.indices) "Трек ${index + 1} / $count" else "Музыка не выбрана"

    fun addTracks(uris: List<Uri>) {
        tracks.addAll(uris)
        if (index < 0 && tracks.isNotEmpty()) index = 0
        onState(currentName)
    }

    fun play() {
        if (tracks.isEmpty()) {
            onState("Музыка не выбрана")
            return
        }
        if (index !in tracks.indices) index = 0
        releasePlayer()
        try {
            val mp = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                setDataSource(context, tracks[index])
                setVolume(volume, volume)
                isLooping = false
                setOnCompletionListener { next() }
                prepare()
                start()
            }
            player = mp
            playing = true
            onState(currentName)
        } catch (_: Exception) {
            playing = false
            onState("Не удалось воспроизвести трек")
        }
    }

    fun pause() {
        try { player?.pause() } catch (_: Exception) {}
        playing = false
        onState("Пауза: $currentName")
    }

    fun toggle() {
        if (playing) pause() else play()
    }

    fun next() {
        if (tracks.isEmpty()) return
        index = (index + 1) % tracks.size
        play()
    }

    fun pauseForWorkout() {
        if (playing) {
            pausedByWorkout = true
            pause()
        }
    }

    fun resumeAfterWorkout() {
        if (pausedByWorkout) {
            pausedByWorkout = false
            play()
        }
    }

    fun stop() {
        pausedByWorkout = false
        releasePlayer()
        playing = false
        onState(currentName)
    }

    private fun releasePlayer() {
        try { player?.release() } catch (_: Exception) {}
        player = null
    }
}

/** Star points by participant name, persisted like in the desktop version. */
class StarStore(context: Context) {
    private val prefs: SharedPreferences =
        context.getSharedPreferences("slideshow_pro_stars", Context.MODE_PRIVATE)

    fun names(): List<String> {
        val raw = prefs.getString("names", "") ?: ""
        if (raw.isBlank()) return listOf("Мама", "Папа")
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { arr.getString(it) }
        } catch (_: Exception) {
            listOf("Мама", "Папа")
        }
    }

    fun counts(): Map<String, Int> {
        val raw = prefs.getString("counts", "{}") ?: "{}"
        return try {
            val obj = JSONObject(raw)
            val out = mutableMapOf<String, Int>()
            for (name in names()) out[name] = obj.optInt(name, 0)
            out
        } catch (_: Exception) {
            names().associateWith { 0 }
        }
    }

    fun addPoints(name: String, delta: Int = 1) {
        val c = counts().toMutableMap()
        c[name] = (c[name] ?: 0) + delta
        save(c)
    }

    fun addName(name: String) {
        val trimmed = name.trim()
        if (trimmed.isEmpty() || trimmed in names()) return
        prefs.edit().putString("names", JSONArray(names() + trimmed).toString()).apply()
    }

    fun removeName(name: String) {
        val c = counts().toMutableMap()
        c.remove(name)
        prefs.edit()
            .putString("names", JSONArray(names().filter { it != name }).toString())
            .putString("counts", toJson(c).toString())
            .apply()
    }

    fun reset() {
        prefs.edit().putString("counts", JSONObject().toString()).apply()
    }

    private fun save(counts: Map<String, Int>) {
        prefs.edit().putString("counts", toJson(counts).toString()).apply()
    }

    private fun toJson(counts: Map<String, Int>): JSONObject {
        val obj = JSONObject()
        for ((name, value) in counts) obj.put(name, value)
        return obj
    }
}
