package com.slideshowpro.android

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import org.json.JSONObject
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

/** A presentation source: bundled assets or an imported PPTX file. */
interface Deck {
    val name: String
    val count: Int
    fun title(index: Int): String
    fun notes(index: Int): String
    fun bitmap(context: Context, index: Int): Bitmap?
    fun close() {}
}

/**
 * Default presentation bundled in app/assets/deck: several small slides_XX.zip
 * parts (each < 25 MB for GitHub web upload) + deck.json with notes. Parts are
 * copied once into cacheDir so ZipFile can read entries fast with random access.
 */
class AssetDeck(context: Context) : Deck {
    private val json: JSONObject = JSONObject(
        context.assets.open("deck/deck.json").use { it.bufferedReader().readText() }
    )
    private val titles: List<String> = json.optJSONArray("titles")?.let { arr ->
        (0 until arr.length()).map { arr.optString(it, "") }
    } ?: emptyList()
    private val notesList: List<String> = json.optJSONArray("notes")?.let { arr ->
        (0 until arr.length()).map { arr.optString(it, "") }
    } ?: emptyList()
    private val cache = LruCache<Int, Bitmap>(6)
    private val zips: List<ZipFile>
    private val entries: Array<Pair<ZipFile, ZipEntry>?>

    init {
        val partNames: List<String> = json.optJSONArray("parts")?.let { arr ->
            (0 until arr.length()).map { arr.getString(it) }
        } ?: listOf("slides_00.zip")
        val partSizes = json.optJSONArray("partBytes")
        zips = partNames.mapIndexed { i, name ->
            val local = File(context.cacheDir, "asset_" + name)
            val expected = partSizes?.optLong(i, -1L) ?: -1L
            if (!local.exists() || (expected > 0 && local.length() != expected)) {
                context.assets.open("deck/$name").use { input ->
                    local.outputStream().use { output -> input.copyTo(output) }
                }
            }
            ZipFile(local)
        }
        entries = arrayOfNulls(count)
        for (i in 0 until count) {
            val name = "slide_%04d.png".format(i)
            for (z in zips) {
                val e = z.getEntry(name)
                if (e != null) {
                    entries[i] = z to e
                    break
                }
            }
        }
    }

    override val name: String get() = json.optString("name", "Города России")
    override val count: Int get() = json.optInt("count", notesList.size)

    override fun title(index: Int): String = titles.getOrNull(index) ?: "Слайд ${index + 1}"
    override fun notes(index: Int): String = notesList.getOrNull(index) ?: ""

    override fun bitmap(context: Context, index: Int): Bitmap? {
        if (index !in 0 until count) return null
        cache.get(index)?.let { return it }
        val entry = entries.getOrNull(index) ?: return null
        val bmp = try {
            entry.first.getInputStream(entry.second).use { BitmapFactory.decodeStream(it) }
        } catch (_: Exception) {
            null
        }
        if (bmp != null) cache.put(index, bmp)
        return bmp
    }

    override fun close() {
        cache.evictAll()
        for (z in zips) {
            try { z.close() } catch (_: Exception) {}
        }
    }
}

/** Presentation imported from a .pptx file on the phone. */
class PptxDeck(
    private val zip: ZipFile,
    private val slides: List<PptxParser.SlideData>,
    override val name: String
) : Deck {
    private val cache = LruCache<Int, Bitmap>(4)
    override val count: Int get() = slides.size

    override fun title(index: Int): String = slides.getOrNull(index)?.title ?: "Слайд ${index + 1}"
    override fun notes(index: Int): String = slides.getOrNull(index)?.notes ?: ""

    override fun bitmap(context: Context, index: Int): Bitmap? {
        val data = slides.getOrNull(index) ?: return null
        cache.get(index)?.let { return it }
        val bmp = try {
            PptxParser.render(zip, data)
        } catch (_: Exception) {
            null
        }
        if (bmp != null) cache.put(index, bmp)
        return bmp
    }

    override fun close() {
        cache.evictAll()
        try { zip.close() } catch (_: Exception) {}
    }

    companion object {
        fun fromFile(file: File, displayName: String): PptxDeck {
            val zip = ZipFile(file)
            return try {
                val slides = PptxParser.parse(zip)
                if (slides.isEmpty()) {
                    zip.close()
                    throw IllegalArgumentException("В PPTX не найдено слайдов")
                }
                PptxDeck(zip, slides, displayName.substringBeforeLast('.'))
            } catch (e: Exception) {
                try { zip.close() } catch (_: Exception) {}
                throw e
            }
        }
    }
}
