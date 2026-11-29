package com.example.engine

import kotlin.math.max
import kotlin.math.min

/** Enquadramento usado enquanto o jogador puxa a mira: atirador e alvos sempre visíveis. */
object AimFraming {

    /** Folgas em unidades do mundo ao redor dos pés dos ninjas. */
    private const val SIDE_MARGIN = 110f
    private const val HEAD_ROOM = 230f
    private const val FOOT_ROOM = 70f

    data class Frame(val centerX: Float, val centerY: Float, val zoom: Float)

    /**
     * @param feet posições (x, y) dos pés do atirador e dos inimigos vivos
     * @param baseZoom zoom antes da mira; o enquadramento só afasta, nunca aproxima
     * @param minZoom menor zoom que o cenário permite
     */
    fun fit(
        feet: List<Pair<Float, Float>>,
        viewWidthDp: Float,
        viewHeightDp: Float,
        baseZoom: Float,
        minZoom: Float,
    ): Frame {
        val left = feet.minOf { it.first } - SIDE_MARGIN
        val right = feet.maxOf { it.first } + SIDE_MARGIN
        val top = feet.minOf { it.second } - HEAD_ROOM
        val bottom = feet.maxOf { it.second } + FOOT_ROOM
        val wanted = min(viewWidthDp / max(1f, right - left), viewHeightDp / max(1f, bottom - top))
        val zoom = max(minZoom, min(baseZoom, wanted))
        return Frame((left + right) / 2f, (top + bottom) / 2f, zoom)
    }
}
