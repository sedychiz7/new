package com.soundcircle.net

import org.json.JSONObject

/**
 * What the host is sharing right now. Sent on every change and periodically
 * (as a sync beacon) while media is playing.
 */
data class MediaState(
    val kind: Kind = Kind.NONE,
    /** Path on the host's HTTP server, e.g. `/media/3`. Empty for live audio. */
    val path: String = "",
    val title: String = "",
    val mimeType: String = "",
    val playing: Boolean = false,
    val positionMs: Long = 0,
    /** Host clock time at which [positionMs] was sampled. */
    val hostTimeMs: Long = 0,
    /** Monotonic counter so listeners can tell a new item from a sync beacon. */
    val itemId: Int = 0,
) {
    enum class Kind { NONE, LIVE_AUDIO, AUDIO_FILE, VIDEO, PHOTO }

    fun toJson(): String = JSONObject()
        .put("kind", kind.name)
        .put("path", path)
        .put("title", title)
        .put("mime", mimeType)
        .put("playing", playing)
        .put("position", positionMs)
        .put("hostTime", hostTimeMs)
        .put("item", itemId)
        .toString()

    companion object {
        fun fromJson(text: String): MediaState {
            val o = JSONObject(text)
            return MediaState(
                kind = runCatching { Kind.valueOf(o.getString("kind")) }.getOrDefault(Kind.NONE),
                path = o.optString("path"),
                title = o.optString("title"),
                mimeType = o.optString("mime"),
                playing = o.optBoolean("playing"),
                positionMs = o.optLong("position"),
                hostTimeMs = o.optLong("hostTime"),
                itemId = o.optInt("item"),
            )
        }
    }
}
