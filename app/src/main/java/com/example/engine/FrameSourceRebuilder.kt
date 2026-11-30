package com.example.engine

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Corrige, na importação, animações cujo spritesheet o Studio reduziu sem avisar.
 *
 * Nas animações grandes (perseguição, ultimate) o `*_completo.zip` traz a grade encolhida para
 * caber no limite do navegador (12288 px / 64 MP), mas o JSON continua dizendo `scale "1"` e não
 * informa `worldToPixelScale`. O jogo então desenha o ninja menor do que no idle. Os quadros em
 * `frames/` saem no tamanho nativo, então a proporção entre a célula da grade e o quadro dá a
 * redução exata.
 *
 * Só aumentar a escala esticaria a imagem reduzida (ninja desfocado). Por isso os quadros são
 * remontados a partir de `frames/`, na resolução nativa sempre que o orçamento de memória
 * permite, em páginas PNG (sem perda). As coordenadas do JSON continuam nas unidades da grade
 * original (pivô, eventos, alcance do impacto não mudam); só as páginas têm mais pixels por unidade.
 */
object FrameSourceRebuilder {

    /** Chave gravada em `meta` das animações remontadas. */
    const val META_MARKER = "hdSource"

    private const val PAGE_SIDE = 2048
    /** Pixels máximos gravados por animação (48 MB em ARGB); o carregamento ainda pode reduzir. */
    private const val IMPORT_PIXEL_BUDGET = 12L * 1024 * 1024
    /** A grade só é tratada como reduzida abaixo disto. */
    private const val MAX_REDUCTION = 0.97f
    /** Remonta só quando ganha pelo menos isto de resolução sobre a grade. */
    private const val MIN_GAIN = 1.05f
    /** Margem, em unidades da grade, em volta da área visível de cada quadro. */
    private const val BOX_MARGIN = 1

    /** Resultado da correção de uma animação. */
    sealed class Outcome {
        /** Quadros remontados: [pageNames] substituem o spritesheet original (já apagado). */
        class Rebuilt(val pageNames: List<String>, val reduction: Float) : Outcome()
        /** Só a escala foi corrigida no JSON (não havia ganho de resolução ou a remontagem falhou). */
        class ScaleOnly(val reduction: Float) : Outcome()
    }

    /** Largura e altura de um PNG lidas do cabeçalho, sem decodificar a imagem. */
    fun pngSize(file: File): Pair<Int, Int>? = try {
        file.inputStream().use { ins ->
            val hdr = ByteArray(24)
            var read = 0
            while (read < 24) {
                val n = ins.read(hdr, read, 24 - read)
                if (n <= 0) break
                read += n
            }
            if (read != 24 || hdr[0] != 0x89.toByte() || hdr[1] != 0x50.toByte()) return@use null
            fun int32(at: Int) = ((hdr[at].toInt() and 0xFF) shl 24) or ((hdr[at + 1].toInt() and 0xFF) shl 16) or
                ((hdr[at + 2].toInt() and 0xFF) shl 8) or (hdr[at + 3].toInt() and 0xFF)
            int32(16) to int32(20)
        }
    } catch (_: Exception) {
        null
    }

    /**
     * @param sheet `<anim>_spritesheet.png` em grade, já copiado para o diretório do ninja
     * @param json o `_spritesheet.json` ao lado dele (reescrito quando há correção)
     * @param frameFiles os PNGs de `frames/` da animação, no tamanho nativo
     * @return o que foi feito, ou null quando a animação não precisava (ou não pôde) ser corrigida
     */
    fun process(sheet: File, json: File, frameFiles: List<File>, slug: String): Outcome? {
        if (frameFiles.isEmpty() || !sheet.exists() || !json.exists()) return null
        val original = try { JSONObject(json.readText()) } catch (_: Exception) { return null }
        val meta = original.optJSONObject("meta") ?: return null
        if (original.has("textures") || meta.has(META_MARKER)) return null
        val anim = try {
            SpriteAnimator.parseSpritesheetJson(original, slug, "", listOf(sheet.name), 1f)
        } catch (_: Exception) {
            return null
        }
        val frames = anim.frames
        if (frames.isEmpty()) return null
        val cellW = frames.first().w
        val cellH = frames.first().h
        val gridOnly = frames.all {
            !it.rotated && it.pageIndex == 0 && it.w == cellW && it.h == cellH &&
                it.spriteSourceSize.x == 0 && it.spriteSourceSize.y == 0 &&
                it.spriteSourceSize.w == cellW && it.spriteSourceSize.h == cellH
        }
        if (!gridOnly || cellW <= 0 || cellH <= 0) return null

        // cada quadro da grade precisa do seu PNG nativo
        val byName = frameFiles.associateBy { it.name.lowercase() }
        val sorted = frameFiles.sortedBy { it.name }
        val sources = frames.mapIndexed { i, f ->
            byName[f.filename.lowercase()] ?: byName["${f.filename.lowercase()}.png"]
                ?: if (sorted.size == frames.size) sorted[i] else return null
        }
        val native = pngSize(sources.first()) ?: return null
        if (native.first <= 0 || native.second <= 0) return null
        val reduction = cellW.toFloat() / native.first
        val reductionH = cellH.toFloat() / native.second
        if (reduction >= MAX_REDUCTION || reduction < 0.05f || abs(reduction - reductionH) > 0.02f) return null

        // a escala real vale também para o caminho sem remontagem
        val anchor = meta.optJSONObject("anchor") ?: JSONObject().also { meta.put("anchor", it) }
        val declared = anchor.optDouble("worldToPixelScale", 1.0).takeIf { it > 0.0 } ?: 1.0
        anchor.put("worldToPixelScale", declared * reduction)

        val scaleOnlyJson = original.toString()

        val outDir = sheet.parentFile ?: return null
        val pages = try {
            rebuild(sheet, frames, sources, reduction)
        } catch (_: Exception) {
            null
        } catch (_: OutOfMemoryError) {
            null
        }
        if (pages == null) {
            json.writeText(scaleOnlyJson)
            return Outcome.ScaleOnly(reduction)
        }

        val stem = sheet.name.substringBeforeLast('.')
        val written = mutableListOf<File>()
        try {
            val textures = JSONArray()
            for ((p, page) in pages.withIndex()) {
                val name = "${stem}_hd_p$p.png"
                val target = File(outDir, name)
                written.add(target)
                val ok = FileOutputStream(target).use { page.bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
                page.bitmap.recycle()
                if (!ok) throw IllegalStateException("Falha ao gravar $name")
                textures.put(
                    JSONObject()
                        .put("image", name)
                        .put("size", JSONObject().put("w", page.naturalWidth).put("h", page.naturalHeight))
                        .put("frames", page.frames),
                )
            }
            // meta.size faria o jogo medir a página pelo tamanho da grade antiga
            meta.remove("size")
            meta.remove("image")
            meta.put(
                META_MARKER,
                JSONObject()
                    .put("from", "frames")
                    .put("reduction", reduction.toDouble())
                    .put("nativeWidth", native.first)
                    .put("nativeHeight", native.second),
            )
            original.remove("frames")
            original.put("textures", textures)
            json.writeText(original.toString())
            sheet.delete()
            return Outcome.Rebuilt(written.map { it.name }, reduction)
        } catch (_: Exception) {
            pages.forEach { if (!it.bitmap.isRecycled) it.bitmap.recycle() }
            written.forEach { it.delete() }
            json.writeText(scaleOnlyJson)
            return Outcome.ScaleOnly(reduction)
        } catch (_: OutOfMemoryError) {
            pages.forEach { if (!it.bitmap.isRecycled) it.bitmap.recycle() }
            written.forEach { it.delete() }
            json.writeText(scaleOnlyJson)
            return Outcome.ScaleOnly(reduction)
        }
    }

    private class Page(
        val bitmap: Bitmap,
        val naturalWidth: Int,
        val naturalHeight: Int,
        val frames: JSONArray,
    )

    /**
     * Remonta os quadros em páginas. Coordenadas em unidades da grade; cada página tem
     * `bitmap.width / naturalWidth` pixels por unidade.
     */
    private fun rebuild(
        sheet: File,
        frames: List<com.example.model.SpriteFrameRect>,
        sources: List<File>,
        reduction: Float,
    ): List<Page>? {
        val cellW = frames.first().w
        val cellH = frames.first().h

        // 1ª passada: área visível de cada quadro, lida na grade reduzida (barata)
        val boxes = arrayOfNulls<Rect>(frames.size)
        @Suppress("DEPRECATION")
        val reader = BitmapRegionDecoder.newInstance(sheet.absolutePath, false) ?: return null
        try {
            if (frames.any { it.x < 0 || it.y < 0 || it.x + it.w > reader.width || it.y + it.h > reader.height }) return null
            OversizedSheet.forEachFrame(reader, frames) { index, row, left ->
                val f = frames[index]
                val b = OversizedSheet.opaqueBox(row, left, f.w, f.h)
                boxes[index] = Rect(
                    max(0, b.left - BOX_MARGIN),
                    max(0, b.top - BOX_MARGIN),
                    min(cellW, b.right + BOX_MARGIN),
                    min(cellH, b.bottom + BOX_MARGIN),
                )
            }
        } finally {
            reader.recycle()
        }
        val rects = boxes.map { it ?: return null }

        // pixels da página por unidade da grade: nativo (1 / reduction), limitado pela memória
        val nativeArea = rects.sumOf { it.width().toDouble() * it.height() } / (reduction.toDouble() * reduction)
        val nativeFraction = min(1.0, sqrt(IMPORT_PIXEL_BUDGET / max(1.0, nativeArea))).toFloat()
        val largest = rects.maxOf { max(it.width(), it.height()) }
        val density = min(nativeFraction / reduction, (PAGE_SIDE - 1f) / (largest + SheetPacker.GUTTER))
        if (density < MIN_GAIN) return null

        val sizes = rects.map { SheetPacker.Size(it.width(), it.height()) }
        val maxSide = floor((PAGE_SIDE - 1) / density).toInt()
        val layout = SheetPacker.pack(sizes, maxSide) ?: return null

        val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        val matrix = Matrix()
        val built = mutableListOf<Page>()
        try {
            for ((p, size) in layout.pages.withIndex()) {
                val bmpW = min(PAGE_SIDE, max(1, ceil(size.width * density).toInt()))
                // a mesma conta que o jogo faz ao desenhar (sampleScaleX vale para os dois eixos)
                val k = bmpW.toFloat() / size.width
                val bmpH = min(PAGE_SIDE, max(1, ceil(size.height * k).toInt()))
                val bitmap = Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888)
                built.add(Page(bitmap, size.width, size.height, JSONArray()))
                val canvas = Canvas(bitmap)
                val pageFrames = built.last().frames

                for (index in frames.indices) {
                    val spot = layout.spots[index]
                    if (spot.page != p) continue
                    val frame = frames[index]
                    val box = rects[index]

                    // decodifica já reduzido em potência de 2 quando a página usa menos que metade
                    val needed = k * reduction // pixels da página por pixel nativo
                    var sample = 1
                    while (sample * 2 * needed <= 1f) sample *= 2
                    val opts = BitmapFactory.Options().apply {
                        inSampleSize = sample
                        inPreferredConfig = Bitmap.Config.ARGB_8888
                    }
                    val src = BitmapFactory.decodeFile(sources[index].absolutePath, opts)
                        ?: throw IllegalStateException("Falha ao ler ${sources[index].name}")
                    try {
                        // pixel decodificado -> unidade da grade -> pixel da página
                        val toGridX = cellW.toFloat() / src.width
                        val toGridY = cellH.toFloat() / src.height
                        val scaleX = toGridX * k
                        val scaleY = toGridY * k
                        val dx = (spot.x - box.left) * k
                        val dy = (spot.y - box.top) * k
                        if (abs(scaleX - 1f) < 0.01f && abs(scaleY - 1f) < 0.01f) {
                            // resolução nativa: cópia pixel a pixel (deslocamento inteiro, sem reamostrar)
                            matrix.setTranslate(dx.roundToInt().toFloat(), dy.roundToInt().toFloat())
                        } else {
                            matrix.setScale(scaleX, scaleY)
                            matrix.postTranslate(dx, dy)
                        }
                        canvas.save()
                        canvas.clipRect(spot.x * k, spot.y * k, (spot.x + box.width()) * k, (spot.y + box.height()) * k)
                        canvas.drawBitmap(src, matrix, paint)
                        canvas.restore()
                    } finally {
                        src.recycle()
                    }

                    val obj = JSONObject()
                        .put("filename", frame.filename)
                        .put("frame", rectJson(spot.x, spot.y, box.width(), box.height()))
                        .put("rotated", false)
                        .put("trimmed", true)
                        .put("spriteSourceSize", rectJson(box.left, box.top, box.width(), box.height()))
                        .put("sourceSize", JSONObject().put("w", cellW).put("h", cellH))
                        .put("duration", frame.durationMs)
                    frame.pivotX?.let { px ->
                        obj.put("pivot", JSONObject().put("x", px.toDouble()).put("y", (frame.pivotY ?: 0f).toDouble()))
                    }
                    pageFrames.put(obj)
                }
            }
        } catch (e: Throwable) {
            built.forEach { it.bitmap.recycle() }
            throw e
        }
        return built
    }

    private fun rectJson(x: Int, y: Int, w: Int, h: Int) =
        JSONObject().put("x", x).put("y", y).put("w", w).put("h", h)
}
