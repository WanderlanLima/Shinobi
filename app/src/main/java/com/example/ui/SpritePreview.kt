package com.example.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.max
import com.example.model.NinjaRosterEntry
import com.example.model.ResourceRef
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

@Composable
fun rememberResourceBitmap(
    ref: ResourceRef?,
    viewModel: ShinobiViewModel,
    maxDim: Int = 768,
): ImageBitmap? {
    val cached = remember(ref, maxDim) { viewModel.getCachedUiBitmap(ref, maxDim) }
    val state by produceState<ImageBitmap?>(initialValue = cached, key1 = ref, key2 = maxDim) {
        value = if (ref == null) null else viewModel.loadUiBitmap(ref, maxDim)
    }
    return state
}

@Composable
fun rememberResourceBitmapPage(
    ref: ResourceRef?,
    viewModel: ShinobiViewModel,
    maxDim: Int = 2048,
): ShinobiViewModel.UiBitmapPage? {
    val cached = remember(ref, maxDim) { viewModel.getCachedUiBitmapPage(ref, maxDim) }
    val state by produceState<ShinobiViewModel.UiBitmapPage?>(initialValue = cached, key1 = ref, key2 = maxDim) {
        value = if (ref == null) null else viewModel.loadUiBitmapPage(ref, maxDim)
    }
    return state
}

@Composable
fun SpritePreview(
    ninja: NinjaRosterEntry,
    viewModel: ShinobiViewModel,
    heightDp: Dp = 130.dp,
    modifier: Modifier = Modifier,
) {
    val meta = ninja.previewIdleMeta
    val sheetPage = rememberResourceBitmapPage(ninja.previewIdleSheetRef, viewModel, maxDim = 2048)

    val fw = max(1, meta?.fw ?: 160)
    val fh = max(1, meta?.fh ?: 160)
    val aspect = fw.toFloat() / fh.toFloat()
    val drawH = max(48.dp, heightDp)
    val drawW = max(48.dp, drawH * aspect)

    var elapsedMs by remember(ninja.id) { mutableLongStateOf(0L) }

    LaunchedEffect(ninja.id, sheetPage != null) {
        if (sheetPage == null) return@LaunchedEffect
        val start = withFrameMillis { it }
        while (true) {
            withFrameMillis { now ->
                elapsedMs = now - start
            }
        }
    }

    val paint = remember {
        android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG or android.graphics.Paint.FILTER_BITMAP_FLAG)
    }
    val srcRect = remember { android.graphics.Rect() }
    val dstRect = remember { android.graphics.RectF() }

    Canvas(
        modifier = modifier.size(width = drawW, height = drawH)
    ) {
        val page = sheetPage ?: return@Canvas
        val bmp = page.image.asAndroidBitmap()
        if (bmp.isRecycled || bmp.width <= 0 || bmp.height <= 0 || meta == null) return@Canvas

        val canvasW = size.width
        val canvasH = size.height
        val frames = meta.frames
        val frameCount = max(1, if (frames.isNotEmpty()) frames.size else meta.n)
        val durMs = max(200, if (meta.durationMs > 0) meta.durationMs else ((frameCount.toFloat() / max(1, meta.fps)) * 1000f).roundToInt()).toLong()
        val sheetScale = if ((meta.sheetWidth ?: 0) > 0) {
            bmp.width.toFloat() / meta.sheetWidth!!.toFloat()
        } else {
            page.sampleScaleX
        }

        val elapsed = elapsedMs % durMs
        val idx = min(frameCount - 1, floor((elapsed.toFloat() / durMs.toFloat()) * frameCount).toInt())

        drawIntoCanvas { canvas ->
            val nc = canvas.nativeCanvas
            val f = frames.getOrNull(idx)
            if (f != null && f.pageIndex == 0) {
                val sss = f.spriteSourceSize
                val scaleX = canvasW / max(1, f.sourceSize.w)
                val scaleY = canvasH / max(1, f.sourceSize.h)
                val dx = sss.x * scaleX
                val dy = sss.y * scaleY
                val dw = sss.w * scaleX
                val dh = sss.h * scaleY

                if (f.rotated) {
                    nc.save()
                    nc.translate(dx, dy + dh)
                    nc.rotate(-90f)
                    srcRect.set(
                        (f.x * sheetScale).roundToInt().coerceIn(0, bmp.width - 1),
                        (f.y * sheetScale).roundToInt().coerceIn(0, bmp.height - 1),
                        ((f.x + f.h) * sheetScale).roundToInt().coerceIn(1, bmp.width),
                        ((f.y + f.w) * sheetScale).roundToInt().coerceIn(1, bmp.height),
                    )
                    dstRect.set(0f, 0f, dh, dw)
                    nc.drawBitmap(bmp, srcRect, dstRect, paint)
                    nc.restore()
                } else {
                    srcRect.set(
                        (f.x * sheetScale).roundToInt().coerceIn(0, bmp.width - 1),
                        (f.y * sheetScale).roundToInt().coerceIn(0, bmp.height - 1),
                        ((f.x + f.w) * sheetScale).roundToInt().coerceIn(1, bmp.width),
                        ((f.y + f.h) * sheetScale).roundToInt().coerceIn(1, bmp.height),
                    )
                    dstRect.set(dx, dy, dx + dw, dy + dh)
                    nc.drawBitmap(bmp, srcRect, dstRect, paint)
                }
            } else {
                val cols = max(1, if (meta.cols > 0) meta.cols else (bmp.width / (fw * sheetScale)).toInt().coerceAtLeast(1))
                val sx = (idx % cols) * fw
                val sy = (idx / cols) * fh
                srcRect.set(
                    (sx * sheetScale).roundToInt().coerceIn(0, bmp.width - 1),
                    (sy * sheetScale).roundToInt().coerceIn(0, bmp.height - 1),
                    ((sx + fw) * sheetScale).roundToInt().coerceIn(1, bmp.width),
                    ((sy + fh) * sheetScale).roundToInt().coerceIn(1, bmp.height),
                )
                dstRect.set(0f, 0f, canvasW, canvasH)
                nc.drawBitmap(bmp, srcRect, dstRect, paint)
            }
        }
    }
}
