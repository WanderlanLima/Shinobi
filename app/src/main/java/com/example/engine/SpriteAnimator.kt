package com.example.engine

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.Rect
import android.graphics.RectF
import com.example.model.*
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

object SpriteAnimator {

    fun normalizeEventsMs(raw: JSONObject?): AnimationEventsTimelineMs {
        if (raw == null) return AnimationEventsTimelineMs()

        fun parseHits(arr: JSONArray?): List<AnimationHitEvent> {
            if (arr == null) return emptyList()
            return (0 until arr.length()).mapNotNull { i ->
                val h = arr.optJSONObject(i) ?: return@mapNotNull null
                val timeMs = if (h.has("timeMs")) h.optInt("timeMs", 0) else (h.optDouble("startTimeSec", 0.0) * 1000.0).roundToInt()
                AnimationHitEvent(
                    timeMs = max(0, timeMs),
                    spineId = h.optString("spineId", ""),
                    effectAnim = h.optString("effectAnim", h.optString("animName", "")),
                    layer = if (h.optString("layer") == "behind") "behind" else "front",
                )
            }.sortedBy { it.timeMs }
        }

        fun parseParticles(arr: JSONArray?): List<AnimationParticleEvent> {
            if (arr == null) return emptyList()
            return (0 until arr.length()).mapNotNull { i ->
                val p = arr.optJSONObject(i) ?: return@mapNotNull null
                val timeMs = if (p.has("timeMs")) p.optInt("timeMs", 0) else (p.optDouble("startTimeSec", 0.0) * 1000.0).roundToInt()
                // o Studio grava "space" (self | target | screen | world) em vez de "anchorMode".
                // Só o efeito de tela é mapeado: os demais seguem como antes, para não mudar o timing dos golpes.
                val rawAnchor = p.optString("anchorMode", "").lowercase().ifBlank {
                    if (p.optString("space").equals("screen", ignoreCase = true)) "screen" else "attacker"
                }
                val anchorMode = when (rawAnchor) {
                    "target", "screen", "world" -> rawAnchor
                    else -> "attacker"
                }
                AnimationParticleEvent(
                    timeMs = max(0, timeMs),
                    spineId = p.optString("spineId", ""),
                    effectAnim = p.optString("effectAnim", p.optString("animName", "")),
                    layer = if (p.optString("layer") == "behind") "behind" else "front",
                    anchorMode = anchorMode,
                )
            }.sortedBy { it.timeMs }
        }

        fun parseSounds(arr: JSONArray?): List<AnimationSoundEvent> {
            if (arr == null) return emptyList()
            return (0 until arr.length()).mapNotNull { i ->
                val s = arr.optJSONObject(i) ?: return@mapNotNull null
                val timeMs = if (s.has("timeMs")) s.optInt("timeMs", 0) else (s.optDouble("timeSec", 0.0) * 1000.0).roundToInt()
                AnimationSoundEvent(
                    timeMs = max(0, timeMs),
                    soundName = s.optString("soundName", s.optString("name", "")),
                )
            }.sortedBy { it.timeMs }
        }

        fun parseVideos(arr: JSONArray?): List<AnimationVideoEvent> {
            if (arr == null) return emptyList()
            return (0 until arr.length()).mapNotNull { i ->
                val v = arr.optJSONObject(i) ?: return@mapNotNull null
                val timeMs = if (v.has("timeMs")) v.optInt("timeMs", 0) else (v.optDouble("startTimeSec", 0.0) * 1000.0).roundToInt()
                AnimationVideoEvent(
                    timeMs = max(0, timeMs),
                    key = v.optString("key", v.optString("name", "")),
                )
            }.sortedBy { it.timeMs }
        }

        // cut-ins ({SHOWFEATURE}) vêm em screenCues: viram efeitos centralizados na tela
        fun parseCutIns(arr: JSONArray?): List<AnimationParticleEvent> {
            if (arr == null) return emptyList()
            return (0 until arr.length()).mapNotNull { i ->
                val c = arr.optJSONObject(i) ?: return@mapNotNull null
                if (!c.optString("type").equals("showfeature", ignoreCase = true)) return@mapNotNull null
                val main = c.optString("mainFile").trim()
                if (main.isEmpty()) return@mapNotNull null
                AnimationParticleEvent(
                    timeMs = max(0, c.optInt("timeMs", 0)),
                    spineId = main,
                    effectAnim = "",
                    layer = "front",
                    anchorMode = "screen",
                )
            }
        }

        return AnimationEventsTimelineMs(
            hits = parseHits(raw.optJSONArray("hits")),
            particles = (parseParticles(raw.optJSONArray("particles")) +
                parseCutIns(raw.optJSONArray("screenCues"))).sortedBy { it.timeMs },
            sounds = parseSounds(raw.optJSONArray("sounds")),
            videos = parseVideos(raw.optJSONArray("videos")),
        )
    }

    private fun normalizeEmitterPoints(arr: JSONArray?): List<FrameEmitterPoint> {
        if (arr == null) return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            val pt = arr.optJSONObject(i) ?: return@mapNotNull null
            if (!pt.has("x") || !pt.has("y")) return@mapNotNull null
            FrameEmitterPoint(
                frame = if (pt.has("frame")) pt.optInt("frame", i) else i,
                timeMs = pt.optInt("timeMs", 0),
                x = pt.optDouble("x", 0.0).toFloat(),
                y = pt.optDouble("y", 0.0).toFloat(),
                bone = pt.optString("bone").takeIf { it.isNotBlank() },
                source = pt.optString("source").takeIf { it.isNotBlank() },
            )
        }.sortedBy { it.frame }
    }

    private fun parseRectObj(obj: JSONObject?, defW: Int, defH: Int): IntRectData {
        if (obj == null) return IntRectData(0, 0, defW, defH)
        return IntRectData(
            x = obj.optInt("x", 0),
            y = obj.optInt("y", 0),
            w = obj.optInt("w", defW),
            h = obj.optInt("h", defH),
        )
    }

    private fun resolvePagePath(baseDir: String, filename: String): String {
        val clean = filename.trimStart('/')
        if (baseDir.isBlank()) return clean
        val dirClean = baseDir.trimEnd('/')
        if (clean.startsWith(dirClean)) return clean
        return "$dirClean/$clean"
    }

    private fun naturalCompare(a: String, b: String): Int {
        var ia = 0
        var ib = 0
        while (ia < a.length && ib < b.length) {
            val ca = a[ia]
            val cb = b[ib]
            if (ca.isDigit() && cb.isDigit()) {
                var na = 0L
                var nb = 0L
                while (ia < a.length && a[ia].isDigit()) {
                    na = na * 10 + (a[ia] - '0')
                    ia++
                }
                while (ib < b.length && b[ib].isDigit()) {
                    nb = nb * 10 + (b[ib] - '0')
                    ib++
                }
                if (na != nb) return na.compareTo(nb)
            } else {
                if (ca != cb) return ca.compareTo(cb)
                ia++
                ib++
            }
        }
        return a.length.compareTo(b.length)
    }

    fun parseSpritesheetJson(
        json: JSONObject,
        slug: String,
        baseDir: String,
        fallbackImageFiles: List<String>? = null,
        defaultWorldToPixelScale: Float = 1f,
    ): CompiledAnimation {
        val meta = json.optJSONObject("meta")
        val grid = meta?.optJSONObject("grid")
        var cellWidth = meta?.optInt("cellWidth", 0)?.takeIf { it > 0 } ?: (grid?.optInt("cellWidth", 0) ?: 0)
        var cellHeight = meta?.optInt("cellHeight", 0)?.takeIf { it > 0 } ?: (grid?.optInt("cellHeight", 0) ?: 0)
        val fps = max(1, meta?.optInt("fps", 24) ?: 24)
        val defaultFrameDurMs = meta?.optInt("frameDurationMs", 0)?.takeIf { it > 0 } ?: (1000f / fps).roundToInt()

        val frames = mutableListOf<SpriteFrameRect>()
        val pageFiles = mutableListOf<String>()

        val texturesArr = json.optJSONArray("textures")
        val animsObj = json.optJSONObject("animations")

        fun resolveAnimOrder(): List<String>? {
            if (animsObj == null) return null
            val direct = animsObj.optJSONArray(slug)
            val chosen = direct ?: run {
                val firstKey = animsObj.keys().asSequence().firstOrNull()
                firstKey?.let { animsObj.optJSONArray(it) }
            }
            if (chosen == null) return null
            return (0 until chosen.length()).map { chosen.optString(it) }
        }

        if (texturesArr != null && texturesArr.length() > 0) {
            val frameByName = LinkedHashMap<String, SpriteFrameRect>()
            for (pageIndex in 0 until texturesArr.length()) {
                val tex = texturesArr.optJSONObject(pageIndex) ?: continue
                val imgFile = tex.optString("image").ifBlank {
                    fallbackImageFiles?.getOrNull(pageIndex) ?: "${slug}_$pageIndex.png"
                }
                pageFiles.add(resolvePagePath(baseDir, imgFile))
                val texFrames = tex.optJSONArray("frames") ?: continue
                for (fi in 0 until texFrames.length()) {
                    val f = texFrames.optJSONObject(fi) ?: continue
                    val fr = parseRectObj(f.optJSONObject("frame"), cellWidth.takeIf { it > 0 } ?: 160, cellHeight.takeIf { it > 0 } ?: 160)
                    val ssObj = f.optJSONObject("sourceSize")
                    val ss = IntSizeData(ssObj?.optInt("w", fr.w) ?: fr.w, ssObj?.optInt("h", fr.h) ?: fr.h)
                    val sss = parseRectObj(f.optJSONObject("spriteSourceSize"), fr.w, fr.h)
                    if (cellWidth == 0) cellWidth = if (ss.w > 0) ss.w else fr.w
                    if (cellHeight == 0) cellHeight = if (ss.h > 0) ss.h else fr.h
                    val pivotObj = f.optJSONObject("pivot")
                    val fname = f.optString("filename").ifBlank { "${slug}_${frameByName.size}" }
                    frameByName[fname] = SpriteFrameRect(
                        filename = fname,
                        pageIndex = pageIndex,
                        x = fr.x,
                        y = fr.y,
                        w = if (fr.w > 0) fr.w else cellWidth,
                        h = if (fr.h > 0) fr.h else cellHeight,
                        rotated = f.optBoolean("rotated", false),
                        trimmed = f.optBoolean("trimmed", false),
                        spriteSourceSize = sss,
                        sourceSize = ss,
                        pivotX = pivotObj?.takeIf { it.has("x") }?.optDouble("x")?.toFloat(),
                        pivotY = pivotObj?.takeIf { it.has("y") }?.optDouble("y")?.toFloat(),
                        durationMs = f.optInt("duration", 0).takeIf { it > 0 } ?: defaultFrameDurMs,
                    )
                }
            }
            val animOrder = resolveAnimOrder()
            if (!animOrder.isNullOrEmpty()) {
                for (key in animOrder) {
                    frameByName[key]?.let { frames.add(it) }
                }
            }
            if (frames.isEmpty()) {
                frames.addAll(frameByName.values.sortedWith { a, b -> naturalCompare(a.filename, b.filename) })
            }
        } else {
            val framesObj = json.optJSONObject("frames")
            if (framesObj != null) {
                val imgFile = meta?.optString("image").orEmpty().ifBlank {
                    fallbackImageFiles?.firstOrNull() ?: "$slug.png"
                }
                pageFiles.add(resolvePagePath(baseDir, imgFile))
                val animOrder = resolveAnimOrder()
                val keys = if (!animOrder.isNullOrEmpty()) {
                    animOrder.filter { framesObj.has(it) }
                } else {
                    framesObj.keys().asSequence().toList().sortedWith(::naturalCompare)
                }
                for (key in keys) {
                    val f = framesObj.optJSONObject(key) ?: continue
                    val fr = parseRectObj(f.optJSONObject("frame"), cellWidth.takeIf { it > 0 } ?: 160, cellHeight.takeIf { it > 0 } ?: 160)
                    val ssObj = f.optJSONObject("sourceSize")
                    val ss = IntSizeData(ssObj?.optInt("w", fr.w) ?: fr.w, ssObj?.optInt("h", fr.h) ?: fr.h)
                    val sss = parseRectObj(f.optJSONObject("spriteSourceSize"), fr.w, fr.h)
                    if (cellWidth == 0) cellWidth = if (ss.w > 0) ss.w else fr.w
                    if (cellHeight == 0) cellHeight = if (ss.h > 0) ss.h else fr.h
                    val pivotObj = f.optJSONObject("pivot")
                    frames.add(
                        SpriteFrameRect(
                            filename = key,
                            pageIndex = 0,
                            x = fr.x,
                            y = fr.y,
                            w = if (fr.w > 0) fr.w else cellWidth,
                            h = if (fr.h > 0) fr.h else cellHeight,
                            rotated = f.optBoolean("rotated", false),
                            trimmed = f.optBoolean("trimmed", false),
                            spriteSourceSize = sss,
                            sourceSize = ss,
                            pivotX = pivotObj?.takeIf { it.has("x") }?.optDouble("x")?.toFloat(),
                            pivotY = pivotObj?.takeIf { it.has("y") }?.optDouble("y")?.toFloat(),
                            durationMs = f.optInt("duration", 0).takeIf { it > 0 } ?: defaultFrameDurMs,
                        )
                    )
                }
            }
        }

        cellWidth = max(1, if (cellWidth > 0) cellWidth else 160)
        cellHeight = max(1, if (cellHeight > 0) cellHeight else 160)
        val frameCount = max(1, if (frames.isNotEmpty()) frames.size else (meta?.optInt("frameCount", 1) ?: 1))
        val rawDurationMs = meta?.optInt("durationMs", 0) ?: 0
        val durationMs = if (rawDurationMs > 0) rawDurationMs else max(40, ((frameCount.toFloat() / fps) * 1000f).roundToInt())

        val rawAnchor = meta?.optJSONObject("anchor")
        val firstFrame = frames.firstOrNull()
        val hasExplicitAnchor = rawAnchor != null && (rawAnchor.has("pivotPxX") || rawAnchor.has("x"))
        val anchorX = when {
            rawAnchor != null && rawAnchor.has("x") -> rawAnchor.optDouble("x", 0.5).toFloat()
            rawAnchor != null && rawAnchor.has("pivotPxX") -> rawAnchor.optDouble("pivotPxX").toFloat() / cellWidth
            firstFrame?.pivotX != null -> firstFrame.pivotX
            else -> 0.5f
        }
        val anchorY = when {
            rawAnchor != null && rawAnchor.has("y") -> rawAnchor.optDouble("y", 0.92).toFloat()
            rawAnchor != null && rawAnchor.has("pivotPxY") -> rawAnchor.optDouble("pivotPxY").toFloat() / cellHeight
            firstFrame?.pivotY != null -> firstFrame.pivotY
            else -> 0.92f
        }
        val pivotPxX = if (rawAnchor != null && rawAnchor.has("pivotPxX")) rawAnchor.optDouble("pivotPxX").toFloat() else anchorX * cellWidth
        val pivotPxY = if (rawAnchor != null && rawAnchor.has("pivotPxY")) rawAnchor.optDouble("pivotPxY").toFloat() else anchorY * cellHeight
        val worldToPixelScale = rawAnchor?.optDouble("worldToPixelScale", defaultWorldToPixelScale.toDouble())
            ?.toFloat()?.takeIf { it > 0f } ?: defaultWorldToPixelScale

        val metaSizeW = if (pageFiles.size <= 1) meta?.optJSONObject("size")?.optInt("w", 0)?.takeIf { it > 0 } else null
        val impactMsList = meta?.optJSONArray("impactMs")?.let { arr ->
            if (arr.length() > 0) (0 until arr.length()).map { arr.optInt(it) } else null
        }
        val cameraHeadroomPx = rawAnchor?.optDouble("cameraHeadroomPx", Double.NaN)
            ?.takeIf { !it.isNaN() && it > 0.0 }?.toFloat()

        return CompiledAnimation(
            slug = slug,
            originalName = meta?.optString("animation")?.ifBlank { slug } ?: slug,
            fps = fps,
            frameCount = frameCount,
            durationMs = durationMs,
            impactMs = impactMsList,
            cellWidth = cellWidth,
            cellHeight = cellHeight,
            sheetWidth = metaSizeW,
            anchor = AnchorMetrics(
                anchorX = anchorX,
                anchorY = anchorY,
                anchorYBottom = if (rawAnchor != null && rawAnchor.has("yBottomLeft")) rawAnchor.optDouble("yBottomLeft").toFloat() else 1f - anchorY,
                pivotPxX = pivotPxX,
                pivotPxY = pivotPxY,
                worldToPixelScale = worldToPixelScale,
                cameraHeadroomPx = cameraHeadroomPx,
            ),
            hasExplicitAnchor = hasExplicitAnchor,
            frames = frames,
            pageFiles = pageFiles.ifEmpty { fallbackImageFiles.orEmpty() },
            eventsMs = normalizeEventsMs(meta?.optJSONObject("eventsMs")),
            emitterPoints = normalizeEmitterPoints(meta?.optJSONArray("emitterPoints")),
        )
    }

    fun buildGridCompiledAnimation(
        slug: String,
        originalName: String = slug,
        imageFile: String,
        fw: Int,
        fh: Int,
        n: Int,
        cols: Int,
        fps: Int = 24,
        durationMs: Int? = null,
        eventsMs: AnimationEventsTimelineMs = AnimationEventsTimelineMs(),
        worldToPixelScale: Float = 1f,
    ): CompiledAnimation {
        val safeFps = max(1, fps)
        val frameCount = max(1, n)
        val totalDur = durationMs ?: max(80, ((frameCount.toFloat() / safeFps) * 1000f).roundToInt())
        val frameDur = (totalDur.toFloat() / frameCount).roundToInt()
        val safeCols = max(1, cols)
        val frames = (0 until frameCount).map { i ->
            val col = i % safeCols
            val row = i / safeCols
            SpriteFrameRect(
                filename = "${slug}_${i.toString().padStart(3, '0')}.png",
                pageIndex = 0,
                x = col * fw,
                y = row * fh,
                w = fw,
                h = fh,
                rotated = false,
                trimmed = false,
                spriteSourceSize = IntRectData(0, 0, fw, fh),
                sourceSize = IntSizeData(fw, fh),
                durationMs = frameDur,
            )
        }
        return CompiledAnimation(
            slug = slug,
            originalName = originalName,
            fps = safeFps,
            frameCount = frameCount,
            durationMs = totalDur,
            cellWidth = fw,
            cellHeight = fh,
            anchor = AnchorMetrics(
                anchorX = 0.5f,
                anchorY = 0.96f,
                anchorYBottom = 0.04f,
                pivotPxX = fw * 0.5f,
                pivotPxY = fh * 0.96f,
                worldToPixelScale = worldToPixelScale,
            ),
            hasExplicitAnchor = false,
            frames = frames,
            pageFiles = listOf(imageFile),
            eventsMs = eventsMs,
            emitterPoints = emptyList(),
            legacyCols = safeCols,
        )
    }

    fun getSheetScale(anim: CompiledAnimation, page: LoadedBitmapPage): Float {
        val sw = anim.sheetWidth
        return if (sw != null && sw > 0 && page.bitmap.width > 0) {
            page.bitmap.width.toFloat() / sw.toFloat()
        } else {
            page.sampleScaleX
        }
    }

    data class VisibleBounds(val visibleHeight: Float, val visibleWidth: Float)

    private data class FrameOpaqueScan(
        val footCenterX: Float,
        val maxY: Float,
        val visH: Float,
        val visW: Float,
    )

    fun calibrateLegacyPivotFromImage(anim: CompiledAnimation): VisibleBounds {
        val fallback = VisibleBounds(anim.cellHeight * 0.88f, anim.cellWidth * 0.6f)
        val pages = anim.pages
        val f0 = anim.frames.firstOrNull() ?: return fallback
        val page0 = pages.getOrNull(f0.pageIndex) ?: return fallback
        if (page0.bitmap.isRecycled || page0.bitmap.width == 0) return fallback

        return try {
            fun scanFrame(frame: SpriteFrameRect): FrameOpaqueScan? {
                val page = pages.getOrNull(frame.pageIndex) ?: return null
                if (page.bitmap.isRecycled || page.bitmap.width == 0) return null
                val w = min(512, max(1, frame.w))
                val h = min(512, max(1, frame.h))
                val scaleX = w.toFloat() / max(1, frame.w)
                val scaleY = h.toFloat() / max(1, frame.h)
                val probe = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                val c = Canvas(probe)
                val k = getSheetScale(anim, page)
                val src = Rect(
                    (frame.x * k).roundToInt(),
                    (frame.y * k).roundToInt(),
                    ((frame.x + frame.w) * k).roundToInt(),
                    ((frame.y + frame.h) * k).roundToInt(),
                )
                val dst = Rect(0, 0, w, h)
                c.drawBitmap(page.bitmap, src, dst, null)
                val pixels = IntArray(w * h)
                probe.getPixels(pixels, 0, w, 0, 0, w, h)
                probe.recycle()

                var minX = w
                var maxX = 0
                var minY = h
                var maxY = 0
                for (y in 0 until h) {
                    val rowOff = y * w
                    for (x in 0 until w) {
                        val alpha = (pixels[rowOff + x] ushr 24) and 0xFF
                        if (alpha > 28) {
                            if (x < minX) minX = x
                            if (x > maxX) maxX = x
                            if (y < minY) minY = y
                            if (y > maxY) maxY = y
                        }
                    }
                }
                if (maxY <= minY || maxX <= minX) return null
                val footTop = max(minY, floor(maxY - (maxY - minY) * 0.14).toInt())
                var footSumX = 0f
                var footCount = 0
                for (y in footTop..maxY) {
                    val rowOff = y * w
                    for (x in minX..maxX) {
                        val alpha = (pixels[rowOff + x] ushr 24) and 0xFF
                        if (alpha > 28) {
                            footSumX += x
                            footCount++
                        }
                    }
                }
                val footCenterX = if (footCount > 0) footSumX / footCount else (minX + maxX) / 2f
                // quadros recortados: volta para as coordenadas da célula inteira
                val offsetX = if (frame.rotated) 0 else frame.spriteSourceSize.x
                val offsetY = if (frame.rotated) 0 else frame.spriteSourceSize.y
                return FrameOpaqueScan(
                    footCenterX = footCenterX / scaleX + offsetX,
                    maxY = (maxY + 1) / scaleY + offsetY,
                    visH = (maxY - minY + 1) / scaleY,
                    visW = (maxX - minX + 1) / scaleX,
                )
            }

            val m0 = scanFrame(f0) ?: return fallback
            var pivotPxY = m0.maxY
            if (Regex("^(fall|die|dead|down)", RegexOption.IGNORE_CASE).containsMatchIn(anim.slug) && anim.frames.size > 1) {
                val sampleIndices = listOf((anim.frames.size * 0.55f).toInt(), anim.frames.size - 1)
                for (idx in sampleIndices) {
                    val fr = anim.frames.getOrNull(idx) ?: continue
                    if (idx == 0) continue
                    val mExtra = scanFrame(fr)
                    if (mExtra != null && mExtra.maxY > pivotPxY) pivotPxY = mExtra.maxY
                }
            }
            if (!anim.hasExplicitAnchor) {
                val pivotPxX = m0.footCenterX
                anim.anchor = AnchorMetrics(
                    anchorX = pivotPxX / anim.cellWidth,
                    anchorY = pivotPxY / anim.cellHeight,
                    anchorYBottom = 1f - pivotPxY / anim.cellHeight,
                    pivotPxX = pivotPxX,
                    pivotPxY = pivotPxY,
                    worldToPixelScale = anim.anchor.worldToPixelScale,
                    computedFromOpaque = true,
                    cameraHeadroomPx = anim.anchor.cameraHeadroomPx,
                )
            }
            VisibleBounds(m0.visH, m0.visW)
        } catch (_: Exception) {
            fallback
        }
    }

    fun getAnimationFrameIndex(anim: CompiledAnimation, elapsedMs: Long, loop: Boolean): Int {
        val count = max(1, if (anim.frames.isNotEmpty()) anim.frames.size else anim.frameCount)
        if (count <= 1) return 0
        val dur = max(1, anim.durationMs).toLong()
        val t = max(0L, elapsedMs)
        val progress = if (loop) (t % dur).toFloat() / dur.toFloat() else min(0.99999f, t.toFloat() / dur.toFloat())
        return min(count - 1, floor(progress * count).toInt())
    }

    private val drawPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val srcRectTmp = Rect()
    private val dstRectTmp = RectF()

    fun drawCompiledAnimationFrame(
        canvas: Canvas,
        anim: CompiledAnimation,
        elapsedMs: Long,
        loop: Boolean,
        worldX: Float,
        worldY: Float,
        dir: Int,
        nativeFacing: String,
        charWorldScale: Float,
        alpha: Float = 1f,
        silhouetteColor: Int? = null,
    ) {
        val frameIdx = getAnimationFrameIndex(anim, elapsedMs, loop)
        val frame = anim.frames.getOrNull(frameIdx) ?: return
        val page = anim.pages.getOrNull(frame.pageIndex) ?: return
        if (page.bitmap.isRecycled || page.bitmap.width == 0) return

        val animScale = charWorldScale / max(0.05f, anim.anchor.worldToPixelScale)
        val facingSign = if (nativeFacing == "left") -1f else 1f
        val scaleX = dir * facingSign * animScale
        val scaleY = animScale
        val pivotX = anim.anchor.pivotPxX
        val pivotY = anim.anchor.pivotPxY
        val sss = frame.spriteSourceSize
        val destX = sss.x - pivotX
        val destY = sss.y - pivotY
        val k = getSheetScale(anim, page)
        val srcX = frame.x * k
        val srcY = frame.y * k

        canvas.save()
        canvas.translate(worldX, worldY)
        canvas.scale(scaleX, scaleY)

        drawPaint.alpha = (alpha.coerceIn(0f, 1f) * 255).roundToInt()
        drawPaint.colorFilter = if (silhouetteColor != null) {
            PorterDuffColorFilter(silhouetteColor, PorterDuff.Mode.SRC_IN)
        } else {
            null
        }

        if (frame.rotated) {
            canvas.translate(destX, destY + sss.h)
            canvas.rotate(-90f)
            srcRectTmp.set(
                srcX.roundToInt(),
                srcY.roundToInt(),
                ((frame.x + frame.h) * k).roundToInt(),
                ((frame.y + frame.w) * k).roundToInt(),
            )
            dstRectTmp.set(0f, 0f, sss.h.toFloat(), sss.w.toFloat())
        } else {
            srcRectTmp.set(
                srcX.roundToInt(),
                srcY.roundToInt(),
                ((frame.x + frame.w) * k).roundToInt(),
                ((frame.y + frame.h) * k).roundToInt(),
            )
            dstRectTmp.set(destX, destY, destX + sss.w, destY + sss.h)
        }

        // Clamp source rect safely inside bitmap bounds
        srcRectTmp.left = srcRectTmp.left.coerceIn(0, page.bitmap.width - 1)
        srcRectTmp.top = srcRectTmp.top.coerceIn(0, page.bitmap.height - 1)
        srcRectTmp.right = srcRectTmp.right.coerceIn(srcRectTmp.left + 1, page.bitmap.width)
        srcRectTmp.bottom = srcRectTmp.bottom.coerceIn(srcRectTmp.top + 1, page.bitmap.height)

        canvas.drawBitmap(page.bitmap, srcRectTmp, dstRectTmp, drawPaint)
        drawPaint.colorFilter = null
        drawPaint.alpha = 255
        canvas.restore()
    }

    fun sampleEmitterWorldPosition(
        anim: CompiledAnimation?,
        elapsedMs: Long,
        worldX: Float,
        worldY: Float,
        dir: Int,
        nativeFacing: String,
        charWorldScale: Float,
        bodyHeight: Float,
    ): Pair<Float, Float> {
        if (anim == null || anim.emitterPoints.isEmpty()) {
            return (worldX + dir * 20f) to (worldY - bodyHeight * 0.62f)
        }
        val pts = anim.emitterPoints
        val frameIdx = getAnimationFrameIndex(anim, elapsedMs, false)
        var pt = pts.firstOrNull { it.frame == frameIdx }
        if (pt == null) {
            var best = pts[0]
            var bestDiff = abs(pts[0].timeMs - elapsedMs)
            for (i in 1 until pts.size) {
                val diff = abs(pts[i].timeMs - elapsedMs)
                if (diff < bestDiff) {
                    best = pts[i]
                    bestDiff = diff
                }
            }
            pt = best
        }
        val animScale = charWorldScale / max(0.05f, anim.anchor.worldToPixelScale)
        val facingSign = if (nativeFacing == "left") -1f else 1f
        return (worldX + dir * facingSign * pt.x * animScale) to (worldY + pt.y * animScale)
    }
}
