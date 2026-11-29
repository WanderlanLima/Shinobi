package com.example.engine

import android.graphics.BlendMode
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LightingColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RectF
import android.os.Build
import com.example.model.*
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

data class ActiveEffectInstance(
    val id: Int,
    val kind: String, // "spritesheet" | "legacy-spine"
    val layer: String, // "behind" | "front"
    val anchorMode: String, // "attacker" | "target" | "world" | "screen"
    val fighterIndex: Int? = null,
    val worldX: Float,
    val worldY: Float,
    val dir: Int,
    val nativeFacing: String,
    val charWorldScale: Float,
    val startMs: Long,
    val durationMs: Long,
    val sheetAnim: CompiledAnimation? = null,
    val spineData: LegacySpineData? = null,
    val spineAnimName: String? = null,
)

data class SpineBounds(
    val minX: Float,
    val maxX: Float,
    val minCanvasY: Float,
    val maxCanvasY: Float,
) {
    val width: Float get() = maxX - minX
    val height: Float get() = maxCanvasY - minCanvasY
    val centerX: Float get() = (minX + maxX) * 0.5f
    val centerCanvasY: Float get() = (minCanvasY + maxCanvasY) * 0.5f
}

object EffectRenderer {

    private val spinePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val addMode = PorterDuffXfermode(PorterDuff.Mode.ADD)
    private val screenMode = PorterDuffXfermode(PorterDuff.Mode.SCREEN)
    private val srcRectTmp = Rect()
    private val dstRectTmp = RectF()
    private val matrixTmp = Matrix()

    private data class SpineSlotRect(
        val minX: Float,
        val maxX: Float,
        val minCanvasY: Float,
        val maxCanvasY: Float,
        val area: Float,
    ) {
        val width: Float get() = maxX - minX
        val height: Float get() = maxCanvasY - minCanvasY
        val centerX: Float get() = (minX + maxX) * 0.5f
        val centerCanvasY: Float get() = (minCanvasY + maxCanvasY) * 0.5f
    }

    private data class CachedBoundsEntry(val bounds: SpineBounds?)
    private val screenBoundsCache = ConcurrentHashMap<String, CachedBoundsEntry>()

    fun parseHexRgba(s: String?): FloatArray {
        val hex = s ?: "ffffffff"
        fun comp(start: Int): Float {
            return if (hex.length >= start + 2) {
                (hex.substring(start, start + 2).toIntOrNull(16) ?: 255) / 255f
            } else {
                1f
            }
        }
        return floatArrayOf(comp(0), comp(2), comp(4), comp(6))
    }

    private fun solveBezier(f: SpineKeyframe, t: Float): Float {
        return when (f.curveType) {
            null -> t
            "stepped" -> 0f
            else -> {
                val x1 = f.c1
                val y1 = f.c2
                val x2 = f.c3
                val y2 = f.c4
                var lo = 0f
                var hi = 1f
                var s = t
                for (i in 0 until 14) {
                    s = (lo + hi) * 0.5f
                    val q = 1f - s
                    val x = 3f * q * q * s * x1 + 3f * q * s * s * x2 + s * s * s
                    if (x < t) lo = s else hi = s
                }
                val q = 1f - s
                3f * q * q * s * y1 + 3f * q * s * s * y2 + s * s * s
            }
        }
    }

    private fun sampleVec2Timeline(frames: List<SpineKeyframe>, t: Float, defX: Float, defY: Float): FloatArray? {
        if (frames.isEmpty()) return null
        val t0 = frames[0].time
        if (t < t0 - 1e-5f) return floatArrayOf(defX, defY)
        if (t <= t0) return floatArrayOf(frames[0].x ?: defX, frames[0].y ?: defY)
        val last = frames.last()
        if (t >= last.time) return floatArrayOf(last.x ?: defX, last.y ?: defY)
        var i = 0
        while (i < frames.size - 2 && frames[i + 1].time <= t) i++
        val a = frames[i]
        val b = frames[i + 1]
        val dt = max(0.0001f, b.time - a.time)
        val p = solveBezier(a, (t - a.time) / dt)
        val ax = a.x ?: defX
        val ay = a.y ?: defY
        val bx = b.x ?: defX
        val by = b.y ?: defY
        return floatArrayOf(ax + (bx - ax) * p, ay + (by - ay) * p)
    }

    private fun sampleAngleTimeline(frames: List<SpineKeyframe>, t: Float): Float? {
        if (frames.isEmpty()) return null
        val t0 = frames[0].time
        if (t < t0 - 1e-5f) return 0f
        if (t <= t0) return frames[0].angle ?: 0f
        val last = frames.last()
        if (t >= last.time) return last.angle ?: 0f
        var i = 0
        while (i < frames.size - 2 && frames[i + 1].time <= t) i++
        val a = frames[i]
        val b = frames[i + 1]
        val dt = max(0.0001f, b.time - a.time)
        val p = solveBezier(a, (t - a.time) / dt)
        val ax = a.angle ?: 0f
        val bx = b.angle ?: 0f
        var d = bx - ax
        d -= floor((d + 180f) / 360f) * 360f
        return ax + d * p
    }

    private fun sampleColorTimeline(frames: List<SpineKeyframe>, t: Float): FloatArray {
        if (frames.isEmpty()) return floatArrayOf(1f, 1f, 1f, 1f)
        val t0 = frames[0].time
        if (t < t0 - 1e-5f) return floatArrayOf(1f, 1f, 1f, 1f)
        if (t <= t0) return frames[0].rgba ?: floatArrayOf(1f, 1f, 1f, 1f)
        val last = frames.last()
        if (t >= last.time) return last.rgba ?: floatArrayOf(1f, 1f, 1f, 1f)
        var i = 0
        while (i < frames.size - 2 && frames[i + 1].time <= t) i++
        val a = frames[i]
        val b = frames[i + 1]
        val dt = max(0.0001f, b.time - a.time)
        val p = solveBezier(a, (t - a.time) / dt)
        val ca = a.rgba ?: floatArrayOf(1f, 1f, 1f, 1f)
        val cb = b.rgba ?: floatArrayOf(1f, 1f, 1f, 1f)
        return floatArrayOf(
            ca[0] + (cb[0] - ca[0]) * p,
            ca[1] + (cb[1] - ca[1]) * p,
            ca[2] + (cb[2] - ca[2]) * p,
            ca[3] + (cb[3] - ca[3]) * p,
        )
    }

    private class WorldBone(
        val a: Float,
        val b: Float,
        val c: Float,
        val d: Float,
        val x: Float,
        val y: Float,
    )

    private fun computeSpinePose(sp: LegacySpineData, animName: String, t: Float): List<WorldBone> {
        val animBones = sp.anims[animName]?.bones.orEmpty()
        val world = ArrayList<WorldBone>(sp.bones.size)
        val deg = (PI / 180.0).toFloat()
        for (b in sp.bones) {
            val tl = animBones[b.name]
            var x = b.x
            var y = b.y
            var r = b.rotation
            var sx = b.scaleX
            var sy = b.scaleY
            var hx = b.shearX
            var hy = b.shearY

            tl?.translate?.let { trList ->
                sampleVec2Timeline(trList, t, 0f, 0f)?.let {
                    x += it[0]
                    y += it[1]
                }
            }
            tl?.rotate?.let { rotList ->
                sampleAngleTimeline(rotList, t)?.let { r += it }
            }
            tl?.scale?.let { scList ->
                sampleVec2Timeline(scList, t, 1f, 1f)?.let {
                    sx *= it[0]
                    sy *= it[1]
                }
            }
            tl?.shear?.let { shList ->
                sampleVec2Timeline(shList, t, 0f, 0f)?.let {
                    hx += it[0]
                    hy += it[1]
                }
            }

            val a = cos((r + hx) * deg) * sx
            val bb = cos((r + 90f + hy) * deg) * sy
            val c = sin((r + hx) * deg) * sx
            val d = sin((r + 90f + hy) * deg) * sy
            val parentIdx = b.parent?.let { sp.bi[it] }
            val parent = if (parentIdx != null && parentIdx in world.indices) world[parentIdx] else null
            world.add(
                if (parent != null) {
                    WorldBone(
                        a = parent.a * a + parent.b * c,
                        b = parent.a * bb + parent.b * d,
                        c = parent.c * a + parent.d * c,
                        d = parent.c * bb + parent.d * d,
                        x = parent.a * x + parent.b * y + parent.x,
                        y = parent.c * x + parent.d * y + parent.y,
                    )
                } else {
                    WorldBone(a, bb, c, d, x, y)
                }
            )
        }
        return world
    }

    private fun collectVisibleSlotRects(
        sp: LegacySpineData,
        animName: String,
        elapsedSec: Float,
        minAlpha: Float = 0.04f,
    ): List<SpineSlotRect> {
        val an = sp.anims[animName] ?: return emptyList()
        val worldBones = computeSpinePose(sp, animName, elapsedSec)
        val out = ArrayList<SpineSlotRect>(sp.slots.size)
        for (s in sp.slots) {
            val sl = an.slots[s.name]
            var attName = s.attachment
            if (sl != null && sl.attachment.isNotEmpty()) {
                var current: SpineKeyframe? = null
                for (kf in sl.attachment) {
                    if (kf.time <= elapsedSec) current = kf else break
                }
                if (current != null) attName = current.name
            }
            val att = attName?.let { sp.sk[s.name]?.get(it) } ?: continue
            val regionKey = att.path ?: att.name ?: attName
            val rg = sp.rg[regionKey] ?: continue

            val slotCol = when {
                sl != null && sl.color.isNotEmpty() -> sampleColorTimeline(sl.color, elapsedSec)
                sl != null && sl.twoColorLight.isNotEmpty() -> sampleColorTimeline(sl.twoColorLight, elapsedSec)
                else -> parseHexRgba(s.color)
            }
            val attCol = parseHexRgba(att.color)
            val alpha = slotCol[3] * attCol[3]
            if (alpha < minAlpha) continue

            val boneIdx = sp.bi[s.bone] ?: continue
            val wb = worldBones.getOrNull(boneIdx) ?: continue
            val ar = (att.rotation * PI / 180.0).toFloat()
            val sX = att.scaleX
            val sY = att.scaleY
            val owSafe = max(1f, (if (rg.ow > 0) rg.ow else rg.w).toFloat())
            val ohSafe = max(1f, (if (rg.oh > 0) rg.oh else rg.h).toFloat())
            val kx = (att.width ?: owSafe) / owSafe
            val ky = (att.height ?: ohSafe) / ohSafe
            val dx = (-rg.ow / 2f + rg.ox) * kx
            val dy = -((-rg.oh / 2f + rg.oy) * ky + rg.h * ky)
            val dw = rg.w * kx
            val dh = rg.h * ky
            val cosAr = cos(ar)
            val sinAr = sin(ar)

            var sMinX = Float.POSITIVE_INFINITY
            var sMaxX = Float.NEGATIVE_INFINITY
            var sMinY = Float.POSITIVE_INFINITY
            var sMaxY = Float.NEGATIVE_INFINITY
            for (cIdx in 0 until 4) {
                val lx = if ((cIdx and 1) == 0) dx else dx + dw
                val ly = if ((cIdx and 2) == 0) dy else dy + dh
                val ax = cosAr * sX * lx - sinAr * sY * (-ly) + att.x
                val ay = sinAr * sX * lx + cosAr * sY * (-ly) + att.y
                val wx = wb.a * ax + wb.b * ay + wb.x
                val wy = -(wb.c * ax + wb.d * ay + wb.y)
                if (wx < sMinX) sMinX = wx
                if (wx > sMaxX) sMaxX = wx
                if (wy < sMinY) sMinY = wy
                if (wy > sMaxY) sMaxY = wy
            }
            val w = sMaxX - sMinX
            val h = sMaxY - sMinY
            if (w <= 1f || h <= 1f) continue
            out.add(SpineSlotRect(sMinX, sMaxX, sMinY, sMaxY, w * h))
        }
        return out
    }

    fun estimateForwardImpactReachSpineUnits(
        sp: LegacySpineData,
        animName: String,
        sampleTimesSec: List<Float>,
    ): Float? {
        if (!sp.anims.containsKey(animName) || sampleTimesSec.isEmpty()) return null
        var maxCenterX = Float.NEGATIVE_INFINITY
        for (tSec in sampleTimesSec) {
            val rects = collectVisibleSlotRects(sp, animName, tSec, minAlpha = 0.05f)
            if (rects.isEmpty()) continue
            val forward = rects.filter { r ->
                r.width < 1450f && r.height < 900f && r.centerX > 35f
            }
            if (forward.isEmpty()) continue
            val groundOrMid = forward.filter { it.maxCanvasY > -360f }
            val chosen = groundOrMid.ifEmpty { forward }
            var weightedSum = 0f
            var weightTotal = 0f
            for (r in chosen) {
                val w = min(r.area, 120_000f)
                weightedSum += r.centerX * w
                weightTotal += w
            }
            if (weightTotal > 0f) {
                val cx = weightedSum / weightTotal
                if (cx > maxCenterX) maxCenterX = cx
            }
        }
        return if (maxCenterX > 0f) maxCenterX else null
    }

    fun computeScreenEffectBounds(sp: LegacySpineData, animName: String): SpineBounds? {
        if (!sp.anims.containsKey(animName)) return null
        val cacheKey = "${System.identityHashCode(sp)}:$animName"
        screenBoundsCache[cacheKey]?.let { return it.bounds }

        val dur = max(0.1f, sp.dur[animName] ?: 0.7f)
        val allRects = mutableListOf<SpineSlotRect>()
        val sampleCount = 12
        for (i in 0..sampleCount) {
            val tSec = (i.toFloat() / sampleCount) * dur
            allRects.addAll(collectVisibleSlotRects(sp, animName, tSec, minAlpha = 0.05f))
        }
        if (allRects.isEmpty()) {
            screenBoundsCache[cacheKey] = CachedBoundsEntry(null)
            return null
        }

        // Compute area-weighted center and filter out minor far-flying streak outliers (e.g. offscreen speed lines)
        var totalW = 0f
        var sumCx = 0f
        var sumCy = 0f
        for (r in allRects) {
            val w = min(r.area, 250_000f)
            totalW += w
            sumCx += r.centerX * w
            sumCy += r.centerCanvasY * w
        }
        val meanCx = sumCx / max(1f, totalW)
        val meanCy = sumCy / max(1f, totalW)

        var varX = 0f
        for (r in allRects) {
            val w = min(r.area, 250_000f)
            val dx = r.centerX - meanCx
            varX += dx * dx * w
        }
        val stdX = sqrt(varX / max(1f, totalW))
        val keepRadiusX = max(550f, stdX * 1.65f)
        val coreRects = allRects.filter { abs(it.centerX - meanCx) <= keepRadiusX }
        val coreArea = coreRects.sumOf { min(it.area, 250_000f).toDouble() }.toFloat()
        val chosen = if (coreRects.isNotEmpty() && coreArea >= totalW * 0.75f) coreRects else allRects

        var minX = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY
        for (r in chosen) {
            if (r.minX < minX) minX = r.minX
            if (r.maxX > maxX) maxX = r.maxX
            if (r.minCanvasY < minY) minY = r.minCanvasY
            if (r.maxCanvasY > maxY) maxY = r.maxCanvasY
        }
        val result = if (minX.isFinite() && maxX > minX && minY.isFinite() && maxY > minY) {
            SpineBounds(minX, maxX, minY, maxY)
        } else {
            SpineBounds(meanCx - 320f, meanCx + 320f, meanCy - 180f, meanCy + 180f)
        }
        screenBoundsCache[cacheKey] = CachedBoundsEntry(result)
        return result
    }

    internal fun computeScreenEffectDrawTransform(
        eff: ActiveEffectInstance,
        widthPx: Int,
        heightPx: Int,
    ): Triple<Float, Float, Float> {
        val defaultScale = (heightPx / 640f).coerceAtLeast(0.5f)
        val cx = widthPx / 2f
        val cy = heightPx / 2f
        if (eff.kind == "legacy-spine" && eff.spineData != null && eff.spineAnimName != null) {
            val bounds = computeScreenEffectBounds(eff.spineData, eff.spineAnimName)
            if (bounds != null && bounds.width > 40f && bounds.height > 40f) {
                val fitScale = min(
                    widthPx / (bounds.width * 0.96f),
                    heightPx / (bounds.height * 0.96f),
                ).coerceAtLeast(0.35f)
                val drawX = cx - bounds.centerX * fitScale
                val drawY = cy - bounds.centerCanvasY * fitScale
                return Triple(drawX, drawY, fitScale)
            }
        }
        return Triple(cx, cy, defaultScale)
    }

    private fun drawTintedRegion(
        canvas: Canvas,
        page: LoadedBitmapPage,
        rg: SpineRegionDef,
        dx: Float,
        dy: Float,
        dw: Float,
        dh: Float,
        r: Float,
        g: Float,
        b: Float,
        alpha: Float,
        blend: String?,
    ) {
        val k = page.sampleScaleX
        val srcW = if (rg.rotate) rg.h else rg.w
        val srcH = if (rg.rotate) rg.w else rg.h
        if (srcW <= 0 || srcH <= 0) return

        val sx = (rg.x * k).roundToInt().coerceIn(0, page.bitmap.width - 1)
        val sy = (rg.y * k).roundToInt().coerceIn(0, page.bitmap.height - 1)
        val sw = (srcW * k).roundToInt().coerceAtLeast(1)
        val sh = (srcH * k).roundToInt().coerceAtLeast(1)
        srcRectTmp.set(
            sx,
            sy,
            (sx + sw).coerceAtMost(page.bitmap.width),
            (sy + sh).coerceAtMost(page.bitmap.height),
        )

        spinePaint.alpha = (alpha.coerceIn(0f, 1f) * 255).roundToInt()
        spinePaint.colorFilter = if (r < 0.96f || g < 0.96f || b < 0.96f) {
            val mulColor = Color.rgb(
                (r.coerceIn(0f, 1f) * 255).roundToInt(),
                (g.coerceIn(0f, 1f) * 255).roundToInt(),
                (b.coerceIn(0f, 1f) * 255).roundToInt(),
            )
            LightingColorFilter(mulColor, 0)
        } else {
            null
        }
        // PorterDuff.Mode.MULTIPLY apaga o fundo nas áreas transparentes do recorte (vira um
        // retângulo preto). O multiply correto só existe como BlendMode, a partir do Android 10;
        // antes disso o recorte é desenhado normalmente.
        val multiply = blend == "multiply" && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
        spinePaint.xfermode = when (blend) {
            "additive" -> addMode
            "screen" -> screenMode
            else -> null
        }
        if (multiply) spinePaint.blendMode = BlendMode.MULTIPLY

        if (rg.rotate) {
            canvas.save()
            canvas.translate(dx, dy + dh)
            canvas.rotate(-90f)
            dstRectTmp.set(0f, 0f, dh, dw)
            canvas.drawBitmap(page.bitmap, srcRectTmp, dstRectTmp, spinePaint)
            canvas.restore()
        } else {
            dstRectTmp.set(dx, dy, dx + dw, dy + dh)
            canvas.drawBitmap(page.bitmap, srcRectTmp, dstRectTmp, spinePaint)
        }

        spinePaint.colorFilter = null
        if (multiply) spinePaint.blendMode = null
        spinePaint.xfermode = null
        spinePaint.alpha = 255
    }

    private fun drawLegacySpineEffect(
        canvas: Canvas,
        eff: ActiveEffectInstance,
        x: Float,
        y: Float,
        elapsedSec: Float,
    ) {
        val sp = eff.spineData ?: return
        val animName = eff.spineAnimName ?: return
        if (sp.pages.isEmpty()) return
        val an = sp.anims[animName] ?: return
        val worldBones = computeSpinePose(sp, animName, elapsedSec)
        val scale = eff.charWorldScale

        for (s in sp.slots) {
            val sl = an.slots[s.name]
            var attName = s.attachment
            if (sl != null && sl.attachment.isNotEmpty()) {
                var current: SpineKeyframe? = null
                for (kf in sl.attachment) {
                    if (kf.time <= elapsedSec) current = kf else break
                }
                if (current != null) attName = current.name
            }
            val att = attName?.let { sp.sk[s.name]?.get(it) } ?: continue
            val regionKey = att.path ?: att.name ?: attName
            val rg = sp.rg[regionKey] ?: continue
            val page = sp.pages.getOrNull(rg.p) ?: continue
            if (page.bitmap.isRecycled || page.bitmap.width == 0) continue

            val slotCol = when {
                sl != null && sl.color.isNotEmpty() -> sampleColorTimeline(sl.color, elapsedSec)
                sl != null && sl.twoColorLight.isNotEmpty() -> sampleColorTimeline(sl.twoColorLight, elapsedSec)
                else -> parseHexRgba(s.color)
            }
            val attCol = parseHexRgba(att.color)
            val r = slotCol[0] * attCol[0]
            val g = slotCol[1] * attCol[1]
            val b = slotCol[2] * attCol[2]
            val alpha = slotCol[3] * attCol[3]
            if (alpha < 0.01f) continue

            val boneIdx = sp.bi[s.bone] ?: continue
            val wb = worldBones.getOrNull(boneIdx) ?: continue
            val ar = (att.rotation * PI / 180.0).toFloat()
            val sX = att.scaleX
            val sY = att.scaleY
            val owSafe = max(1f, (if (rg.ow > 0) rg.ow else rg.w).toFloat())
            val ohSafe = max(1f, (if (rg.oh > 0) rg.oh else rg.h).toFloat())
            val kx = (att.width ?: owSafe) / owSafe
            val ky = (att.height ?: ohSafe) / ohSafe

            canvas.save()
            canvas.translate(x, y)
            canvas.scale(scale * eff.dir, -scale)

            matrixTmp.setValues(
                floatArrayOf(
                    wb.a, wb.b, wb.x,
                    wb.c, wb.d, wb.y,
                    0f, 0f, 1f,
                )
            )
            canvas.concat(matrixTmp)

            val cosAr = cos(ar)
            val sinAr = sin(ar)
            matrixTmp.setValues(
                floatArrayOf(
                    cosAr * sX, -sinAr * sY, att.x,
                    sinAr * sX, cosAr * sY, att.y,
                    0f, 0f, 1f,
                )
            )
            canvas.concat(matrixTmp)
            canvas.scale(1f, -1f)

            val dx = (-rg.ow / 2f + rg.ox) * kx
            val dy = -((-rg.oh / 2f + rg.oy) * ky + rg.h * ky)
            drawTintedRegion(
                canvas = canvas,
                page = page,
                rg = rg,
                dx = dx,
                dy = dy,
                dw = rg.w * kx,
                dh = rg.h * ky,
                r = r,
                g = g,
                b = b,
                alpha = alpha,
                blend = s.blend,
            )
            canvas.restore()
        }
    }

    fun drawActiveEffectsLayer(
        canvas: Canvas,
        effects: List<ActiveEffectInstance>,
        layer: String,
        nowMs: Long,
        getFighterPos: (Int) -> Triple<Float, Float, Int>?,
    ) {
        for (eff in effects) {
            if (eff.layer != layer || eff.anchorMode == "screen") continue
            val elapsedMs = nowMs - eff.startMs
            if (elapsedMs < 0L || elapsedMs > eff.durationMs) continue
            var x = eff.worldX
            var y = eff.worldY
            var dir = eff.dir
            if ((eff.anchorMode == "attacker" || eff.anchorMode == "target") && eff.fighterIndex != null) {
                val pos = getFighterPos(eff.fighterIndex)
                if (pos != null) {
                    x = pos.first
                    y = pos.second
                    if (eff.anchorMode == "attacker") dir = pos.third
                }
            }
            if (eff.kind == "spritesheet" && eff.sheetAnim != null) {
                SpriteAnimator.drawCompiledAnimationFrame(
                    canvas = canvas,
                    anim = eff.sheetAnim,
                    elapsedMs = elapsedMs,
                    loop = false,
                    worldX = x,
                    worldY = y,
                    dir = dir,
                    nativeFacing = eff.nativeFacing,
                    charWorldScale = eff.charWorldScale,
                )
            } else if (eff.kind == "legacy-spine") {
                drawLegacySpineEffect(canvas, eff, x, y, elapsedMs / 1000f)
            }
        }
    }

    fun drawScreenEffectsLayer(
        canvas: Canvas,
        effects: List<ActiveEffectInstance>,
        nowMs: Long,
        widthPx: Int,
        heightPx: Int,
    ) {
        for (eff in effects) {
            if (eff.anchorMode != "screen") continue
            val elapsedMs = nowMs - eff.startMs
            if (elapsedMs < 0L || elapsedMs > eff.durationMs) continue
            val (drawX, drawY, screenScale) = computeScreenEffectDrawTransform(eff, widthPx, heightPx)
            val screenEff = eff.copy(dir = 1, charWorldScale = screenScale)
            if (screenEff.kind == "spritesheet" && screenEff.sheetAnim != null) {
                SpriteAnimator.drawCompiledAnimationFrame(
                    canvas = canvas,
                    anim = screenEff.sheetAnim,
                    elapsedMs = elapsedMs,
                    loop = false,
                    worldX = drawX,
                    worldY = drawY,
                    dir = 1,
                    nativeFacing = "right",
                    charWorldScale = screenScale,
                )
            } else if (screenEff.kind == "legacy-spine") {
                drawLegacySpineEffect(canvas, screenEff, drawX, drawY, elapsedMs / 1000f)
            }
        }
    }
}
