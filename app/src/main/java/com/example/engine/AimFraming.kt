package com.example.engine

import kotlin.math.max
import kotlin.math.min

/**
 * Enquadramento usado enquanto o jogador puxa a mira: atirador, alvo e trajetória visíveis,
 * fora da faixa da tela coberta pelo polegar.
 */
object AimFraming {

    /** Folgas em unidades do mundo ao redor dos pés dos ninjas. */
    private const val SIDE_MARGIN = 110f
    private const val HEAD_ROOM = 230f
    private const val FOOT_ROOM = 70f
    /** Folga ao redor dos pontos da trajetória prevista. */
    private const val PATH_MARGIN = 40f

    /** A faixa do polegar nunca toma mais que isto da largura da tela. */
    const val MAX_THUMB_RESERVE_RATIO = 0.42f

    data class Frame(val centerX: Float, val centerY: Float, val zoom: Float)

    private class Box(var left: Float, var top: Float, var right: Float, var bottom: Float) {
        val width get() = right - left
        val height get() = bottom - top
        val centerX get() = (left + right) / 2f
        val centerY get() = (top + bottom) / 2f

        fun addFeet(x: Float, y: Float) {
            left = min(left, x - SIDE_MARGIN)
            right = max(right, x + SIDE_MARGIN)
            top = min(top, y - HEAD_ROOM)
            bottom = max(bottom, y + FOOT_ROOM)
        }

        fun addPoint(x: Float, y: Float) {
            left = min(left, x - PATH_MARGIN)
            right = max(right, x + PATH_MARGIN)
            top = min(top, y - PATH_MARGIN)
            bottom = max(bottom, y + PATH_MARGIN)
        }

        companion object {
            fun empty() = Box(Float.MAX_VALUE, Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE)
        }
    }

    /**
     * Largura da faixa do polegar, em dp: da borda da zona do estilingue até o ponto em que o
     * polegar encostou, mais o alcance do elástico.
     */
    fun thumbReserveDp(anchorXDp: Float, thumbOnRight: Boolean, viewWidthDp: Float, maxPullDp: Float): Float {
        val fromEdge = if (thumbOnRight) viewWidthDp - anchorXDp else anchorXDp
        return (fromEdge + maxPullDp * 0.6f).coerceIn(0f, viewWidthDp * MAX_THUMB_RESERVE_RATIO)
    }

    /**
     * @param shooter pés do atirador
     * @param target pés do inimigo mirado; sempre fica no quadro junto com o atirador
     * @param others pés dos demais inimigos vivos; entram quando cabem no zoom mínimo
     * @param path pontos da trajetória prevista, já limitados ao mundo
     * @param baseZoom maior zoom permitido (o de antes da mira); o enquadramento só afasta
     * @param minZoom menor zoom que o cenário permite
     * @param thumbReserveDp largura da tela coberta pelo polegar, em dp
     * @param thumbOnRight de que lado fica essa faixa
     * @param topReserveDp altura coberta pelo HUD no topo do campo, em dp
     */
    fun fit(
        shooter: Pair<Float, Float>,
        target: Pair<Float, Float>?,
        others: List<Pair<Float, Float>>,
        path: List<Pair<Float, Float>>,
        viewWidthDp: Float,
        viewHeightDp: Float,
        baseZoom: Float,
        minZoom: Float,
        thumbReserveDp: Float = 0f,
        thumbOnRight: Boolean = false,
        topReserveDp: Float = 0f,
    ): Frame {
        var reserve = thumbReserveDp.coerceIn(0f, viewWidthDp)
        var usableW = max(1f, viewWidthDp - reserve)
        val usableH = max(1f, viewHeightDp - topReserveDp)

        // O que não pode sair do quadro: atirador, alvo e o início da trajetória
        val priority = Box.empty().apply {
            addFeet(shooter.first, shooter.second)
            target?.let { addFeet(it.first, it.second) }
            path.take(PRIORITY_PATH_POINTS).forEach { addPoint(it.first, it.second) }
        }
        val all = Box(priority.left, priority.top, priority.right, priority.bottom).apply {
            others.forEach { addFeet(it.first, it.second) }
            path.forEach { addPoint(it.first, it.second) }
        }

        val wanted = min(usableW / max(1f, all.width), usableH / max(1f, all.height))
        val zoom = max(minZoom, min(baseZoom, wanted))

        // Se nem o essencial cabe ao lado do polegar, cede parte da faixa: ver o alvo vale mais
        if (priority.width * zoom > usableW) {
            reserve = max(0f, viewWidthDp - priority.width * zoom)
            usableW = max(1f, viewWidthDp - reserve)
        }

        // Centro do quadro inteiro, puxado só o necessário para o essencial caber
        val halfW = usableW / 2f / zoom
        val halfH = usableH / 2f / zoom
        val cx = keepInside(all.centerX, priority.left, priority.right, halfW)
        val cy = keepInside(all.centerY, priority.top, priority.bottom, halfH)

        // A área livre fica deslocada para longe do polegar e abaixo do HUD
        val offsetX = if (thumbOnRight) -reserve / 2f else reserve / 2f
        val offsetY = topReserveDp / 2f
        return Frame(cx - offsetX / zoom, cy - offsetY / zoom, zoom)
    }

    /** Pontos iniciais da trajetória tratados como essenciais (~0,4 s de voo). */
    private const val PRIORITY_PATH_POINTS = 8

    private fun keepInside(center: Float, low: Float, high: Float, half: Float): Float {
        if (high - low >= half * 2f) return (low + high) / 2f
        return center.coerceIn(high - half, low + half)
    }
}
