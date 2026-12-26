package com.slideshowpro.android

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.RectF
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import java.io.File
import java.util.regex.Pattern
import java.util.zip.ZipFile

/**
 * Lightweight offline PPTX reader/renderer using only standard Android APIs
 * (ZipFile + XmlPullParser + Canvas). Draws pictures and text at their real
 * positions and extracts speaker notes, so imported PPTX presentations keep
 * the same presenter/TV separation as the bundled deck.
 */
object PptxParser {
    data class Picture(val path: String, val x: Double, val y: Double, val w: Double, val h: Double)
    data class TextLine(
        val text: String, val x: Double, val y: Double, val w: Double,
        val sizePt: Float, val color: Int, val bold: Boolean, val centered: Boolean
    )
    data class SlideData(
        val bg: Int,
        val slideWidth: Double,
        val slideHeight: Double,
        val pictures: List<Picture>,
        val texts: List<TextLine>,
        val notes: String,
        val title: String
    )

    private val SLIDE_RE = Pattern.compile("^ppt/slides/slide(\\d+)\\.xml$")
    private const val DEFAULT_BG = 0xFF0F1F4D.toInt()

    fun parse(zip: ZipFile): List<SlideData> {
        val size = readSlideSize(zip)
        val slideWidth = size.first
        val slideHeight = size.second
        val entries = zip.entries().toList()
            .mapNotNull { e -> SLIDE_RE.matcher(e.name).let { m -> if (m.matches()) m.group(1).toInt() to e.name else null } }
            .sortedBy { it.first }

        return entries.map { (num, path) ->
            val rels = readRels(zip, "ppt/slides/_rels/slide$num.xml.rels")
            val xml = zip.getInputStream(zip.getEntry(path)).use { it.readBytes() }
            parseSlide(zip, xml, rels, slideWidth, slideHeight)
        }
    }

    private fun readSlideSize(zip: ZipFile): Pair<Double, Double> {
        val entry = zip.getEntry("ppt/presentation.xml") ?: return 12192000.0 to 6858000.0
        val p = Xml.newPullParser().apply { setInput(zip.getInputStream(entry), null) }
        var event = p.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG && p.name == "sldSz") {
                val cx = attr(p, "cx")?.toDoubleOrNull() ?: 12192000.0
                val cy = attr(p, "cy")?.toDoubleOrNull() ?: 6858000.0
                if (cx > 0 && cy > 0) return cx to cy
            }
            event = p.next()
        }
        return 12192000.0 to 6858000.0
    }

    private fun readRels(zip: ZipFile, path: String): Map<String, Pair<String, String>> {
        val entry = zip.getEntry(path) ?: return emptyMap()
        val p = Xml.newPullParser().apply { setInput(zip.getInputStream(entry), null) }
        val out = mutableMapOf<String, Pair<String, String>>()
        var event = p.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG && p.name == "Relationship") {
                val id = attr(p, "Id")
                val type = attr(p, "Type") ?: ""
                val target = attr(p, "Target") ?: ""
                if (id != null) out[id] = resolveRel("ppt/slides", target) to type
            }
            event = p.next()
        }
        return out
    }

    private fun resolveRel(base: String, target: String): String {
        if (target.startsWith("/")) return target.trimStart('/')
        val parts = (base + "/" + target).split('/').toMutableList()
        val result = mutableListOf<String>()
        for (part in parts) {
            when (part) {
                ".." -> if (result.isNotEmpty()) result.removeAt(result.size - 1)
                ".", "" -> {}
                else -> result.add(part)
            }
        }
        return result.joinToString("/")
    }

    private fun attr(p: XmlPullParser, local: String): String? {
        for (i in 0 until p.attributeCount) {
            val n = p.getAttributeName(i)
            if (n == local || n.endsWith(":$local")) return p.getAttributeValue(i)
        }
        return null
    }

    private fun parseSlide(
        zip: ZipFile,
        xml: ByteArray,
        rels: Map<String, Pair<String, String>>,
        slideWidth: Double,
        slideHeight: Double
    ): SlideData {
        val p = Xml.newPullParser().apply { setInput(xml.inputStream(), null) }
        var bg = DEFAULT_BG
        val pictures = mutableListOf<Picture>()
        val texts = mutableListOf<TextLine>()

        var inPic = false
        var inSp = false
        var inBg = false
        var curEmbed: String? = null
        var offX = 0.0; var offY = 0.0; var extCx = 0.0; var extCy = 0.0
        var curSizePt = 20f
        var curColor: Int? = null
        var curBold = false
        var curCentered = false
        val paraTexts = mutableListOf<String>()
        val para = StringBuilder()

        var event = p.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> {
                    when (p.name) {
                        "bg" -> inBg = true
                        "pic" -> {
                            inPic = true
                            curEmbed = null; offX = 0.0; offY = 0.0; extCx = 0.0; extCy = 0.0
                        }
                        "sp" -> {
                            inSp = true
                            offX = 0.0; offY = 0.0; extCx = 0.0; extCy = 0.0
                            curSizePt = 20f; curColor = null; curBold = false; curCentered = false
                            paraTexts.clear(); para.setLength(0)
                        }
                        "blip" -> if (inPic) curEmbed = attr(p, "embed")
                        "off" -> {
                            offX = attr(p, "x")?.toDoubleOrNull() ?: offX
                            offY = attr(p, "y")?.toDoubleOrNull() ?: offY
                        }
                        "ext" -> {
                            extCx = attr(p, "cx")?.toDoubleOrNull() ?: extCx
                            extCy = attr(p, "cy")?.toDoubleOrNull() ?: extCy
                        }
                        "rPr", "defRPr", "endParaRPr" -> {
                            if (inSp) {
                                attr(p, "sz")?.toFloatOrNull()?.let { curSizePt = it / 100f }
                                if (attr(p, "b") == "1") curBold = true
                            }
                        }
                        "pPr" -> {
                            if (inSp && (attr(p, "algn") == "ctr" || attr(p, "algn") == "center")) {
                                curCentered = true
                            }
                        }
                        "srgbClr" -> {
                            val v = attr(p, "val")
                            if (!v.isNullOrBlank() && v.length == 6) {
                                val rgb = try { Color.parseColor("#$v") } catch (_: Exception) { null }
                                if (rgb != null) {
                                    if (inBg) bg = rgb or (0xFF shl 24).toInt()
                                    else if (inSp && curColor == null) curColor = rgb or (0xFF shl 24).toInt()
                                }
                            }
                        }
                        "t" -> if (inSp) para.append(p.text ?: "")
                    }
                }
                XmlPullParser.END_TAG -> {
                    when (p.name) {
                        "bg" -> inBg = false
                        "p" -> if (inSp) {
                            val line = para.toString().trim()
                            if (line.isNotEmpty()) paraTexts.add(line)
                            para.setLength(0)
                        }
                        "pic" -> {
                            inPic = false
                            val path = curEmbed?.let { rels[it]?.first }
                            if (path != null && extCx > 0 && extCy > 0) {
                                pictures.add(Picture(path, offX, offY, extCx, extCy))
                            }
                        }
                        "sp" -> {
                            inSp = false
                            val text = paraTexts.joinToString("\n").trim()
                            if (text.isNotEmpty()) {
                                val fg = curColor ?: if (isDark(bg)) Color.WHITE else Color.rgb(17, 24, 39)
                                texts.add(TextLine(
                                    text,
                                    if (extCx > 0) offX else slideWidth * 0.05,
                                    if (extCy > 0) offY else slideHeight * 0.05,
                                    if (extCx > 0) extCx else slideWidth * 0.9,
                                    curSizePt, fg, curBold, curCentered
                                ))
                            }
                        }
                    }
                }
            }
            event = p.next()
        }

        val notesEntry = rels.values.firstOrNull { it.second.contains("/notesSlide") }?.first
        val notes = if (notesEntry != null) readNotes(zip, notesEntry) else ""
        val title = notes.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() && !it.matches(Regex("\\d+")) }
            ?.take(70) ?: ""
        return SlideData(bg, slideWidth, slideHeight, pictures, texts, notes, title)
    }

    private fun readNotes(zip: ZipFile, path: String): String {
        val entry = zip.getEntry(path) ?: return ""
        val p = Xml.newPullParser().apply { setInput(zip.getInputStream(entry), null) }
        val lines = mutableListOf<String>()
        val buf = StringBuilder()
        var event = p.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> if (p.name == "t") buf.append(p.text ?: "")
                XmlPullParser.END_TAG -> if (p.name == "p") {
                    val s = buf.toString().trim()
                    if (s.isNotEmpty() && !s.matches(Regex("\\d+"))) lines.add(s)
                    buf.setLength(0)
                }
            }
            event = p.next()
        }
        return lines.joinToString("\n")
    }

    private fun isDark(color: Int): Boolean {
        val r = Color.red(color); val g = Color.green(color); val b = Color.blue(color)
        return (r * 299 + g * 587 + b * 114) / 1000 < 140
    }

    fun render(zip: ZipFile, data: SlideData): Bitmap {
        val w = 1280
        val h = if (data.slideWidth > 0) {
            (w * (data.slideHeight / data.slideWidth)).toInt().coerceIn(360, 2560)
        } else 720
        val scale = w / data.slideWidth
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(data.bg)

        for (pic in data.pictures) {
            val entry = zip.getEntry(pic.path) ?: continue
            val src = try {
                zip.getInputStream(entry).use { BitmapFactory.decodeStream(it) }
            } catch (_: Exception) { null } ?: continue
            val rect = RectF(
                (pic.x * scale).toFloat(), (pic.y * scale).toFloat(),
                ((pic.x + pic.w) * scale).toFloat(), ((pic.y + pic.h) * scale).toFloat()
            )
            canvas.drawBitmap(src, null, rect, null)
            if (src != bmp && !src.isRecycled) src.recycle()
        }

        for (line in data.texts) {
            val paint = TextPaint().apply {
                isAntiAlias = true
                color = line.color
                textSize = (line.sizePt * w * 12700.0 / data.slideWidth).toFloat().coerceIn(12f, 180f)
                isFakeBoldText = line.bold
            }
            val width = (line.w * scale).toInt().coerceIn(40, w)
            val layout = StaticLayout.Builder.obtain(line.text, 0, line.text.length, paint, width)
                .setAlignment(if (line.centered) Layout.Alignment.ALIGN_CENTER else Layout.Alignment.ALIGN_NORMAL)
                .setIncludePad(false)
                .build()
            canvas.save()
            canvas.translate((line.x * scale).toFloat(), (line.y * scale).toFloat())
            layout.draw(canvas)
            canvas.restore()
        }
        return bmp
    }
}
