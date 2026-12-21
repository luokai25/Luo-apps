package com.luo.apps

import androidx.media3.common.Player

/** Returns a status only when ExoPlayer reports a stable playback state. */
internal fun galleryAudioPreviewStatus(playbackState: Int, isPlaying: Boolean): String? =
    when (playbackState) {
        Player.STATE_BUFFERING -> "Loading music preview…"
        Player.STATE_READY -> if (isPlaying) "Music preview playing" else "Music preview ready"
        Player.STATE_ENDED -> "Music preview finished"
        else -> null
}
