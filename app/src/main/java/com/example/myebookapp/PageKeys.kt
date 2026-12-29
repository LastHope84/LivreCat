package com.example.myebookapp

import android.view.KeyEvent

/**
 * Physical keys that turn pages in every reader: volume buttons, a keyboard,
 * a D-pad / game controller, and the common Bluetooth page turners that emit
 * keyboard arrows, Page Up/Down or keyboard Enter/Space.
 *
 * Volume Down is forward and Volume Up is backward, matching the EPUB reader's
 * long-standing volume-key behaviour.
 */
internal object PageKeys {
    fun isForward(keyCode: Int): Boolean = when (keyCode) {
        KeyEvent.KEYCODE_VOLUME_DOWN,
        KeyEvent.KEYCODE_PAGE_DOWN,
        KeyEvent.KEYCODE_DPAD_RIGHT,
        KeyEvent.KEYCODE_DPAD_DOWN,
        KeyEvent.KEYCODE_SPACE,
        KeyEvent.KEYCODE_ENTER,
        KeyEvent.KEYCODE_NUMPAD_ENTER,
        KeyEvent.KEYCODE_BUTTON_R1,
        KeyEvent.KEYCODE_BUTTON_R2,
        KeyEvent.KEYCODE_BUTTON_A,
        KeyEvent.KEYCODE_BUTTON_1,
        // Camera-shutter remotes are often carried as page turners too.
        KeyEvent.KEYCODE_CAMERA,
        KeyEvent.KEYCODE_FOCUS -> true
        else -> false
    }

    fun isBackward(keyCode: Int): Boolean = when (keyCode) {
        KeyEvent.KEYCODE_VOLUME_UP,
        KeyEvent.KEYCODE_PAGE_UP,
        KeyEvent.KEYCODE_DPAD_LEFT,
        KeyEvent.KEYCODE_DPAD_UP,
        // Android's KEYCODE_DEL is the Backspace key.
        KeyEvent.KEYCODE_DEL,
        KeyEvent.KEYCODE_FORWARD_DEL,
        KeyEvent.KEYCODE_BUTTON_L1,
        KeyEvent.KEYCODE_BUTTON_L2,
        KeyEvent.KEYCODE_BUTTON_B,
        KeyEvent.KEYCODE_BUTTON_2 -> true
        else -> false
    }

    fun isPageTurn(keyCode: Int): Boolean = isForward(keyCode) || isBackward(keyCode)

    fun isVolumeKey(keyCode: Int): Boolean =
        keyCode == KeyEvent.KEYCODE_VOLUME_DOWN || keyCode == KeyEvent.KEYCODE_VOLUME_UP
}
