package com.example.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.view.MotionEvent
import android.view.View
import com.example.engine.ShinobiBattleEngine
import com.example.engine.SlingshotAim
import kotlin.math.hypot

@SuppressLint("ViewConstructor")
class BattleCanvasView(
    context: Context,
    private val engine: ShinobiBattleEngine,
) : View(context) {

    private var gestureMode: String? = null // "sling" (aguardando puxão) | "aim" | "pan" | "zoom"
    private var activePointerId = MotionEvent.INVALID_POINTER_ID
    private var anchorX = 0f
    private var anchorY = 0f
    private var aimToken = 0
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
                activePointerId = event.getPointerId(0)
                prevX = sx
                prevY = sy
                anchorX = sx
                anchorY = sy
                // A metade oposta ao alvo puxa o estilingue; a outra (ou fora da vez) move a câmera.
                gestureMode = if (engine.canAim() && engine.isInSlingZone(sx)) {
                    aimToken = engine.aimTurnToken()
                    "sling"
                } else {
                    "pan"
                }
                parent?.requestDisallowInterceptTouchEvent(true)
                return true
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                // Com o estilingue já puxado, um segundo toque no campo não cancela a mira.
                if (gestureMode != "aim" && event.pointerCount >= 2) {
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
                    return true
                }
                val index = event.findPointerIndex(activePointerId)
                if (index < 0) return true
                val sx = event.getX(index) / density
                val sy = event.getY(index) / density
                if (gestureMode == "pan" && event.pointerCount == 1) {
                    engine.panCameraDp(sx - prevX, sy - prevY)
                    prevX = sx
                    prevY = sy
                    return true
                }
                if (gestureMode == "sling" && hypot(sx - anchorX, sy - anchorY) > SlingshotAim.TOUCH_SLOP_DP) {
                    gestureMode = "aim"
                }
                if (gestureMode == "aim") {
                    if (engine.aimTurnToken() != aimToken) {
                        gestureMode = null // o turno acabou durante o puxão
                    } else {
                        engine.updateSlingshotDp(anchorX, anchorY, sx, sy)
                    }
                }
                return true
            }
            MotionEvent.ACTION_POINTER_UP -> {
                val liftedId = event.getPointerId(event.actionIndex)
                if (gestureMode == "aim" && liftedId == activePointerId) {
                    finishAim(fire = true)
                } else if (gestureMode == "zoom" && event.pointerCount - 1 < 2) {
                    val remainingIdx = if (event.actionIndex == 0) 1 else 0
                    activePointerId = event.getPointerId(remainingIdx)
                    prevX = event.getX(remainingIdx) / density
                    prevY = event.getY(remainingIdx) / density
                    gestureMode = "pan"
                }
                return true
            }
            MotionEvent.ACTION_UP -> {
                if (gestureMode == "aim") finishAim(fire = true)
                gestureMode = null
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                if (gestureMode == "aim") finishAim(fire = false)
                gestureMode = null
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun finishAim(fire: Boolean) {
        engine.releaseAim(fireIfReady = fire && engine.aimTurnToken() == aimToken)
        gestureMode = null
    }

    private fun getPinchDist(event: MotionEvent): Float {
        if (event.pointerCount < 2) return 1f
        val dx = (event.getX(0) - event.getX(1)) / density
        val dy = (event.getY(0) - event.getY(1)) / density
        return hypot(dx, dy).coerceAtLeast(1f)
    }
}
