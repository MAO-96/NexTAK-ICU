package io.github.mao96.streamcore.service

/**
 * Decides when the ongoing notification is worth re-posting. Status changes every second while
 * live (the bitrate, each relay's health), and re-posting each time wakes the system UI for
 * nothing. A change people need to see (state, relay count, recording, buttons) goes out at once;
 * a change only in the numbers goes out at most every [NUMBERS_EVERY_MS].
 */
class NotificationThrottle {
    private var lastKey: String? = null
    private var lastText: String? = null
    private var lastAtMs = 0L

    /** [key] is the content without its changing numbers; [text] is the full content. */
    @Synchronized
    fun shouldPost(key: String, text: String, nowMs: Long): Boolean {
        val post = key != lastKey || (text != lastText && nowMs - lastAtMs >= NUMBERS_EVERY_MS)
        if (post) { lastKey = key; lastText = text; lastAtMs = nowMs }
        return post
    }

    /** The notification was removed or replaced from elsewhere: post the next one whatever it says. */
    @Synchronized
    fun reset() { lastKey = null; lastText = null }

    companion object {
        const val NUMBERS_EVERY_MS = 10_000L
    }
}
