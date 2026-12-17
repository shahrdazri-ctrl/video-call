package com.aether.core.webrtc.util

import com.aether.core.common.time.Clock

/** Monotonic milliseconds of the injected clock (never jumps with wall-clock changes). */
fun Clock.monotonicMillis(): Long = monotonicNanos() / 1_000_000L
