package com.aether.core.crypto.applock

import com.aether.core.common.time.Clock
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class AutoLockTimeout(val millis: Long) {
    IMMEDIATE(0),
    ONE_MINUTE(TimeUnit.MINUTES.toMillis(1)),
    FIVE_MINUTES(TimeUnit.MINUTES.toMillis(5)),
    THIRTY_MINUTES(TimeUnit.MINUTES.toMillis(30)),
}

data class AppLockConfig(
    val enabled: Boolean = false,
    val timeout: AutoLockTimeout = AutoLockTimeout.ONE_MINUTE,
    val hideInRecents: Boolean = true,
)

sealed interface AppLockState {
    data object Disabled : AppLockState

    data object Locked : AppLockState

    data object Unlocked : AppLockState
}

/**
 * Phase 053 — auto-lock state machine. Driven by process lifecycle callbacks
 * ([onBackgrounded]/[onForegrounded], see [AppLockLifecycleObserver]) and the injected [Clock]'s
 * *monotonic* time, so changing the wall clock cannot extend an unlock window.
 *
 * - Cold start with lock enabled → [AppLockState.Locked].
 * - Backgrounded with [AutoLockTimeout.IMMEDIATE] → locks at once (before the Recents snapshot).
 * - Foregrounded after ≥ timeout in background → locks.
 */
class AppLockEngine(private val clock: Clock, initial: AppLockConfig = AppLockConfig()) {
    private val _config = MutableStateFlow(initial)
    val config: StateFlow<AppLockConfig> = _config.asStateFlow()

    private val _state = MutableStateFlow(if (initial.enabled) AppLockState.Locked else AppLockState.Disabled)
    val state: StateFlow<AppLockState> = _state.asStateFlow()

    private var backgroundedAtNanos: Long? = null

    val isLocked: Boolean get() = _state.value == AppLockState.Locked

    @Synchronized
    fun configure(config: AppLockConfig) {
        val wasEnabled = _config.value.enabled
        _config.value = config
        _state.value = when {
            !config.enabled -> AppLockState.Disabled
            // Enabling from settings happens while the user is present: keep the session unlocked.
            !wasEnabled -> AppLockState.Unlocked
            else -> _state.value
        }
    }

    @Synchronized
    fun onBackgrounded() {
        if (!_config.value.enabled) return
        backgroundedAtNanos = clock.monotonicNanos()
        if (_config.value.timeout == AutoLockTimeout.IMMEDIATE) _state.value = AppLockState.Locked
    }

    @Synchronized
    fun onForegrounded() {
        val since = backgroundedAtNanos
        backgroundedAtNanos = null
        if (!_config.value.enabled || since == null) return
        val elapsedMillis = TimeUnit.NANOSECONDS.toMillis(clock.monotonicNanos() - since)
        if (elapsedMillis >= _config.value.timeout.millis) _state.value = AppLockState.Locked
    }

    /** Called after a successful BiometricPrompt / PIN check. */
    @Synchronized
    fun onAuthenticated() {
        if (_config.value.enabled) _state.value = AppLockState.Unlocked
    }

    @Synchronized
    fun lockNow() {
        if (_config.value.enabled) _state.value = AppLockState.Locked
    }
}
