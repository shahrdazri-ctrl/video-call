package com.aether.core.media.circle

/**
 * Inline circle playback grammar: circles autoplay muted on loop; the first tap restarts from 0 with sound (no loop),
 * further taps pause/resume, and reaching the end with sound falls back to the muted loop.
 */
enum class CirclePlaybackMode(val muted: Boolean, val looping: Boolean, val playing: Boolean) {
    MUTED_LOOP(muted = true, looping = true, playing = true),
    SOUND(muted = false, looping = false, playing = true),
    PAUSED(muted = false, looping = false, playing = false),
    ;

    /** Next mode on tap; [restart] tells the player to seek to 0 first. */
    fun onTap(): Pair<CirclePlaybackMode, Boolean> = when (this) {
        MUTED_LOOP -> SOUND to true
        SOUND -> PAUSED to false
        PAUSED -> SOUND to false
    }

    fun onEnded(): CirclePlaybackMode = MUTED_LOOP
}
