package com.example.myebookapp

import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import kotlin.math.hypot

/**
 * Touch lock deliberately swallows every touch so a page-turner or a stray
 * hand cannot turn pages or open the controls. On a device where the reader
 * also hides the system bars, though, that leaves no way back except Back/Esc,
 * which some single-button setups do not have. Two quick taps in the middle
 * of the page are the deliberate escape hatch: they unlock touch and bring the
 * reader controls back. Holding the center for three seconds turns the lock
 * back on, so keys-only reading does not need a trip through the menus.
 */
object TouchLockEscape {
    const val DOUBLE_TAP_WINDOW_MS = 450L
    const val ENABLE_HOLD_MS = 3000L

    /** The central half of the page in both directions, away from edge taps. */
    fun isCenter(x: Float, y: Float, width: Int, height: Int): Boolean {
        if (width <= 0 || height <= 0) return false
        val marginX = width * 0.25f
        val marginY = height * 0.25f
        return x >= marginX && x <= width.toFloat() - marginX &&
            y >= marginY && y <= height.toFloat() - marginY
    }

    const val LOCKED_HINT =
        "Touch is locked. Use physical keys to turn pages; double-tap the center to unlock, hold the center for 3 seconds for a confirmation, or press Back/Esc to leave."

    const val UNLOCKED_MESSAGE =
        "Touch unlocked. Tap Back or press Esc to leave; hold the center for 3 seconds to lock touch again."

    const val PROMPT_ENABLE_TITLE = "Turn on touch lock?"
    const val PROMPT_ENABLE_TEXT =
        "The reader will ignore taps, swipes and pinch zoom. Physical keys still turn pages."
    const val PROMPT_DISABLE_TITLE = "Turn off touch lock?"
    const val PROMPT_DISABLE_TEXT = "Touch and the reader controls will work again."
}

enum class TouchLockPrompt { Enable, Disable }

/**
 * Watches the activity's raw touches without consuming them, so a still finger
 * held in the middle of the page for three seconds can turn touch lock on
 * without getting in the way of Readium, the pager, taps or swipes. Moving the
 * finger, adding a second finger, lifting it or cancelling disarms the timer.
 */
class TouchLockHoldDetector(
    private val holdMs: Long = TouchLockEscape.ENABLE_HOLD_MS,
    private val canStart: () -> Boolean,
    private val onHold: () -> Unit
) {
    private val handler = Handler(Looper.getMainLooper())
    private var armed = false
    private var pointerId = -1
    private var downX = 0f
    private var downY = 0f
    private var touchSlop = 0f
    private val fire = Runnable {
        if (!armed) return@Runnable
        armed = false
        pointerId = -1
        onHold()
    }

    fun onTouchEvent(event: MotionEvent, width: Int, height: Int, slop: Float) {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                reset()
                if (canStart() && TouchLockEscape.isCenter(event.x, event.y, width, height)) {
                    armed = true
                    pointerId = event.getPointerId(0)
                    downX = event.x
                    downY = event.y
                    touchSlop = slop
                    handler.postDelayed(fire, holdMs)
                }
            }
            MotionEvent.ACTION_MOVE -> if (armed) {
                val index = event.findPointerIndex(pointerId)
                if (index < 0 || event.pointerCount > 1 ||
                    hypot(event.getX(index) - downX, event.getY(index) - downY) > touchSlop
                ) {
                    reset()
                }
            }
            MotionEvent.ACTION_POINTER_DOWN -> if (armed) reset()
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> reset()
        }
    }

    fun clear() = reset()

    private fun reset() {
        armed = false
        pointerId = -1
        handler.removeCallbacks(fire)
    }
}
