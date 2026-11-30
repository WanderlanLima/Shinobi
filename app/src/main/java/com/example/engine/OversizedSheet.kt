package com.example.engine

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import com.example.model.CompiledAnimation
import com.example.model.IntRectData
import com.example.model.LoadedBitmapPage
import com.example.model.SpriteFrameRect
import java.io.File
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Carrega spritesheets em grade grandes demais para uma textura (o pacote `*_completo.zip` do
 * Studio chega a 12288 px). Reduzir a imagem inteira deixava o ninja com 1/4 da resolução.
 * Aqui a grade é lida uma linha por vez, a sobra transparente de cada quadro é cortada e os
 * quadros são reunidos em páginas menores, reduzindo só o que a memória exigir.
 */
object OversizedSheet {

    private const val PAGE_SIDE = 2048
    private const val MIN_ALPHA = 6

    /**
     * @param pixelBudget máximo de pixels que a animação pode ocupar depois de reempacotada
     * @return a animação com as novas páginas, ou null para usar o carregamento comum
     */
    fun load(file: File, anim: CompiledAnimation, pixelBudget: Long): CompiledAnimation? {
        val unsupported = anim.frames.any {
            it.rotated || it.pageIndex != 0 || it.spriteSourceSize.w != it.w || it.spriteSourceSize.h != it.h
        }
        if (anim.frames.isEmpty() || unsupported) return null
        val made = mutableListOf<Bitmap>()
        var decoder: BitmapRegionDecoder? = null
        return try {
            @Suppress("DEPRECATION")
            val reader = BitmapRegionDecoder.newInstance(file.absolutePath, false) ?: return null
            decoder = reader
            // o JSON precisa descrever esta imagem no tamanho original
            if (anim.frames.any { it.x < 0 || it.y < 0 || it.x + it.w > reader.width || it.y + it.h > reader.height }) {
                return null
            }

            // 1ª passada: área ocupada por cada quadro
            val boxes = arrayOfNulls<Rect>(anim.frames.size)
            forEachFrame(reader, anim.frames) { index, row, left ->
                val frame = anim.frames[index]
                boxes[index] = opaqueBox(row, left, frame.w, frame.h)
            }

            val area = boxes.sumOf { it!!.width().toLong() * it.height() }
            var scale = min(1f, sqrt(pixelBudget.toFloat() / max(1L, area)))
            val largest = boxes.maxOf { max(it!!.width(), it.height()) }
            scale = min(scale, (PAGE_SIDE - 1f) / largest)

            val sizes = boxes.map {
                SheetPacker.Size(
                    max(1, (it!!.width() * scale).roundToInt()),
                    max(1, (it.height() * scale).roundToInt()),
                )
            }
            val layout = SheetPacker.pack(sizes, PAGE_SIDE) ?: return null
            layout.pages.forEach { made.add(Bitmap.createBitmap(it.width, it.height, Bitmap.Config.ARGB_8888)) }
            val canvases = made.map { Canvas(it) }
            val paint = Paint(Paint.FILTER_BITMAP_FLAG)

            // 2ª passada: copia cada recorte para a sua página
            forEachFrame(reader, anim.frames) { index, row, left ->
                val box = boxes[index]!!
                val spot = layout.spots[index]
                val size = sizes[index]
                canvases[spot.page].drawBitmap(
                    row,
                    Rect(left + box.left, box.top, left + box.right, box.bottom),
                    Rect(spot.x, spot.y, spot.x + size.width, spot.y + size.height),
                    paint,
                )
            }

            // coordenadas em pixels originais; a página informa quanto foi reduzida
            val frames = anim.frames.mapIndexed { index, frame ->
                val box = boxes[index]!!
                val spot = layout.spots[index]
                val trim = frame.spriteSourceSize
                frame.copy(
                    pageIndex = spot.page,
                    x = (spot.x / scale).roundToInt(),
                    y = (spot.y / scale).roundToInt(),
                    w = box.width(),
                    h = box.height(),
                    trimmed = true,
                    spriteSourceSize = IntRectData(trim.x + box.left, trim.y + box.top, box.width(), box.height()),
                )
            }
            val result = anim.copy(frames = frames, sheetWidth = null)
            result.pages = made.map {
                LoadedBitmapPage(it, (it.width / scale).roundToInt(), (it.height / scale).roundToInt())
            }
            result
        } catch (_: Exception) {
            made.forEach { it.recycle() }
            null
        } catch (_: OutOfMemoryError) {
            made.forEach { it.recycle() }
            null
        } finally {
            decoder?.recycle()
        }
    }

    /** Decodifica uma linha da grade por vez e entrega cada quadro com sua posição nela. */
    internal inline fun forEachFrame(
        decoder: BitmapRegionDecoder,
        frames: List<SpriteFrameRect>,
        action: (index: Int, row: Bitmap, left: Int) -> Unit,
    ) {
        val options = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 }
        for ((_, indices) in frames.indices.groupBy { frames[it].y to frames[it].h }) {
            val first = frames[indices.first()]
            val left = indices.minOf { frames[it].x }
            val right = indices.maxOf { frames[it].x + frames[it].w }
            val row = decoder.decodeRegion(Rect(left, first.y, right, first.y + first.h), options)
                ?: throw IllegalStateException("Falha ao ler a spritesheet")
            try {
                for (i in indices) action(i, row, frames[i].x - left)
            } finally {
                row.recycle()
            }
        }
    }

    /** Menor retângulo com pixels visíveis; um quadro vazio vira 1x1. */
    internal fun opaqueBox(row: Bitmap, left: Int, width: Int, height: Int): Rect {
        val line = IntArray(width)
        var minX = width
        var minY = height
        var maxX = -1
        var maxY = -1
        for (y in 0 until min(height, row.height)) {
            row.getPixels(line, 0, width, left, y, width, 1)
            for (x in 0 until width) {
                if ((line[x] ushr 24) > MIN_ALPHA) {
                    if (x < minX) minX = x
                    if (x > maxX) maxX = x
                    if (y < minY) minY = y
                    maxY = y
                }
            }
        }
        return if (maxX < 0) Rect(0, 0, 1, 1) else Rect(minX, minY, maxX + 1, maxY + 1)
    }
}
