package com.aswgroup.rfidinventory.ui

import android.media.AudioManager
import android.media.ToneGenerator

/** Geiger-counter style feedback while locating: closer = higher pitch tone, more often. */
object Beeper {
    private val tone by lazy { runCatching { ToneGenerator(AudioManager.STREAM_MUSIC, 80) }.getOrNull() }
    private var last = 0L

    fun proximity(p: Int) {
        val now = System.currentTimeMillis()
        val interval = (700 - p * 6).coerceAtLeast(80)   // 0 -> every 700 ms, 100 -> every 100 ms
        if (now - last < interval) return
        last = now
        val t = when {
            p >= 75 -> ToneGenerator.TONE_PROP_BEEP2
            p >= 40 -> ToneGenerator.TONE_PROP_BEEP
            else -> ToneGenerator.TONE_PROP_ACK
        }
        tone?.startTone(t, 60)
    }
}
