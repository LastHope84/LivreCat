package com.example.myebookapp

import android.content.Context
import android.media.AudioManager
import android.os.Handler
import android.os.Looper

/**
 * On BOOX firmware, a volume key used to turn a page can still change the
 * system volume when the key is released. The reader consumes the matching
 * key-up too, and this guard puts the media volume back if the firmware
 * changes it anyway. It only watches keys the reader actually captured for
 * page turning, so normal volume control and TTS volume keys are untouched.
 */
class VolumeKeyGuard(context: Context) {
    private val audio = context.applicationContext
        .getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private val handler = Handler(Looper.getMainLooper())
    private var consumedKey: Int? = null
    private var savedVolume: Int? = null

    fun onConsumedDown(keyCode: Int) {
        if (!PageKeys.isVolumeKey(keyCode)) return
        if (consumedKey == null) {
            consumedKey = keyCode
            savedVolume = runCatching { audio?.getStreamVolume(AudioManager.STREAM_MUSIC) }.getOrNull()
        }
    }

    fun consumeUp(keyCode: Int): Boolean {
        if (keyCode != consumedKey) return false
        consumedKey = null
        val before = savedVolume
        savedVolume = null
        if (before != null) {
            handler.postDelayed({
                val manager = audio ?: return@postDelayed
                val now = runCatching { manager.getStreamVolume(AudioManager.STREAM_MUSIC) }.getOrNull()
                if (now != null && now != before) {
                    runCatching { manager.setStreamVolume(AudioManager.STREAM_MUSIC, before, 0) }
                }
            }, 150L)
        }
        return true
    }

    fun onDownPassedThrough(keyCode: Int) {
        if (PageKeys.isVolumeKey(keyCode)) {
            consumedKey = null
            savedVolume = null
        }
    }

    fun clear() {
        consumedKey = null
        savedVolume = null
    }
}
