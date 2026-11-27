package com.example.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.view.MotionEvent
import android.view.View
import com.example.engine.ShinobiBattleEngine
import kotlin.math.hypot

@SuppressLint("ViewConstructor")
class BattleCanvasView(
    context: Context,
    private val engine: ShinobiBattleEngine,
) : View(context) {

    private var gestureMode: String? = null // "aim" | "pan" | "zoom"
    private var prevX = 0f
    private var prevY = 0f
    private var pinchBaseDist = 1f
    private var pinchBaseZoom = 1f
    private val density = resources.displayMetrics.density.coerceAtLeast(1f)

    private val frameRunnable = object : Runnable {
        override fun run() {
            if (!isAttachedToWindow) return
            invalidate()
            postOnAnimation(this)
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        postOnAnimation(frameRunnable)
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(frameRunnable)
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width <= 0 || height <= 0) return
        engine.stepAndRender(canvas, width, height, density)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val sx = event.x / density
                val sy = event.y / density
                prevX = sx
                prevY = sy
                gestureMode = if (engine.isAimHitOnActive(sx, sy)) {
                    engine.updateAimFromScreenDp(sx, sy)
                    "aim"
                } else {
                    "pan"
                }
                parent?.requestDisallowInterceptTouchEvent(true)
                return true
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                if (event.pointerCount >= 2) {
                    pinchBaseDist = getPinchDist(event)
                    pinchBaseZoom = engine.camZ
                    gestureMode = "zoom"
                    engine.cancelAim()
                    engine.camFree = true
                }
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (gestureMode == "zoom" && event.pointerCount >= 2) {
                    val d = getPinchDist(event)
                    engine.setZoom(pinchBaseZoom * (d / pinchBaseDist))
                } else if (gestureMode == "pan" && event.pointerCount == 1) {
                    val sx = event.x / density
                    val sy = event.y / density
                    engine.panCameraDp(sx - prevX, sy - prevY)
                    prevX = sx
                    prevY = sy
                } else if (gestureMode == "aim" && event.pointerCount == 1) {
                    engine.updateAimFromScreenDp(event.x / density, event.y / density)
                }
                return true
            }
            MotionEvent.ACTION_POINTER_UP -> {
                if (event.pointerCount - 1 < 2 && gestureMode == "zoom") {
                    val remainingIdx = if (event.actionIndex == 0) 1 else 0
                    if (remainingIdx < event.pointerCount) {
                        prevX = event.getX(remainingIdx) / density
                        prevY = event.getY(remainingIdx) / density
                        gestureMode = "pan"
                    } else {
                        gestureMode = null
                    }
                }
                return true
            }
            MotionEvent.ACTION_UP -> {
                if (gestureMode == "aim") {
                    engine.releaseAim(fireIfReady = true)
                }
                gestureMode = null
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                if (gestureMode == "aim") {
                    engine.releaseAim(fireIfReady = false)
                }
                gestureMode = null
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun getPinchDist(event: MotionEvent): Float {
        if (event.pointerCount < 2) return 1f
        val dx = (event.getX(0) - event.getX(1)) / density
        val dy = (event.getY(0) - event.getY(1)) / density
        return hypot(dx, dy).coerceAtLeast(1f)
    }
}
