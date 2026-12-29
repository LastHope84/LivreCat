package com.example.myebookapp

/**
 * Touch lock deliberately swallows every touch so a page-turner or a stray
 * hand cannot turn pages or open the controls. On a device where the reader
 * also hides the system bars, though, that leaves no way back except Back/Esc,
 * which some single-button setups do not have. Two quick taps in the middle
 * of the page are the deliberate escape hatch: they unlock touch and bring the
 * reader controls back.
 */
object TouchLockEscape {
    const val DOUBLE_TAP_WINDOW_MS = 450L

    /** The central half of the page in both directions, away from edge taps. */
    fun isCenter(x: Float, y: Float, width: Int, height: Int): Boolean {
        if (width <= 0 || height <= 0) return false
        val marginX = width * 0.25f
        val marginY = height * 0.25f
        return x >= marginX && x <= width.toFloat() - marginX &&
            y >= marginY && y <= height.toFloat() - marginY
    }

    const val LOCKED_HINT =
        "Touch is locked. Use physical keys to turn pages; double-tap the center to unlock, or press Back/Esc to leave."

    const val UNLOCKED_MESSAGE =
        "Touch unlocked. Tap Back or press Esc to leave the reader."
}
