package com.example.engine

import kotlin.math.max

/** Arruma retângulos em páginas quadradas, em prateleiras (os mais altos primeiro). */
object SheetPacker {

    data class Size(val width: Int, val height: Int)
    data class Spot(val page: Int, val x: Int, val y: Int)
    data class Layout(val spots: List<Spot>, val pages: List<Size>)

    /** Espaço entre quadros, para a filtragem não puxar pixels do vizinho. */
    const val GUTTER = 2

    /** @return posições na mesma ordem de [sizes], ou null se algum retângulo não couber na página. */
    fun pack(sizes: List<Size>, maxSide: Int): Layout? {
        if (sizes.any { it.width > maxSide || it.height > maxSide }) return null
        val spots = arrayOfNulls<Spot>(sizes.size)
        val pages = mutableListOf<Size>()
        var x = 0
        var y = 0
        var shelf = 0
        var usedW = 0
        var usedH = 0
        for (i in sizes.indices.sortedByDescending { sizes[it].height }) {
            val s = sizes[i]
            if (x + s.width > maxSide) {
                y += shelf + GUTTER
                x = 0
                shelf = 0
            }
            if (y + s.height > maxSide) {
                pages.add(Size(usedW, usedH))
                x = 0
                y = 0
                shelf = 0
                usedW = 0
                usedH = 0
            }
            spots[i] = Spot(pages.size, x, y)
            usedW = max(usedW, x + s.width)
            usedH = max(usedH, y + s.height)
            shelf = max(shelf, s.height)
            x += s.width + GUTTER
        }
        if (usedW > 0 && usedH > 0) pages.add(Size(usedW, usedH))
        return Layout(spots.map { it!! }, pages)
    }
}
