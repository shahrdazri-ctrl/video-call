package com.aether.core.crypto.applock

import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner

/** Feeds process-wide foreground/background transitions into the [AppLockEngine]. */
class AppLockLifecycleObserver(private val engine: AppLockEngine) : DefaultLifecycleObserver {
    override fun onStart(owner: LifecycleOwner) = engine.onForegrounded()

    override fun onStop(owner: LifecycleOwner) = engine.onBackgrounded()

    /** Registers on [ProcessLifecycleOwner]; call once from `Application.onCreate` (main thread). */
    fun install() = ProcessLifecycleOwner.get().lifecycle.addObserver(this)
}
