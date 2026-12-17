package com.aether.core.common.result

import kotlinx.coroutines.CancellationException

/**
 * Typed result with an explicit error channel. Unlike [kotlin.Result] the error type is part of the
 * signature, so callers must handle the domain-specific failure set exhaustively.
 */
sealed interface AppResult<out T, out E : AppError> {
    data class Ok<out T>(val value: T) : AppResult<T, Nothing>
    data class Err<out E : AppError>(val error: E) : AppResult<Nothing, E>

    val isOk: Boolean get() = this is Ok
    val isErr: Boolean get() = this is Err

    fun getOrNull(): T? = (this as? Ok)?.value
    fun errorOrNull(): E? = (this as? Err)?.error
}

/** Root of the Aether error hierarchy. Messages must never contain PII (they may be logged). */
sealed interface AppError {
    val reason: String

    sealed interface Network : AppError {
        data object Offline : Network { override val reason = "offline" }
        data class Timeout(val millis: Long) : Network { override val reason = "timeout after ${millis}ms" }
        data class Http(val code: Int) : Network { override val reason = "http $code" }
        data class Transport(override val reason: String) : Network
        data object CircuitOpen : Network { override val reason = "circuit breaker open" }
    }

    sealed interface Crypto : AppError {
        data object InvalidSignature : Crypto { override val reason = "invalid signature" }
        data object DecryptionFailed : Crypto { override val reason = "decryption failed" }
        data object UntrustedIdentity : Crypto { override val reason = "untrusted identity" }
        data object NoSession : Crypto { override val reason = "no session" }
        data class DuplicateMessage(val counter: Int) : Crypto { override val reason = "duplicate message #$counter" }
        data class KeyStore(override val reason: String) : Crypto
    }

    sealed interface Storage : AppError {
        data object DiskFull : Storage { override val reason = "disk full" }
        data object Corrupted : Storage { override val reason = "corrupted" }
        data class NotFound(val what: String) : Storage { override val reason = "$what not found" }
        data class Io(override val reason: String) : Storage
    }

    sealed interface Validation : AppError {
        data class Invalid(val field: String, override val reason: String) : Validation
        data class TooLarge(val limit: Long) : Validation { override val reason = "exceeds $limit" }
        data object PermissionDenied : Validation { override val reason = "permission denied" }
    }

    data class Unexpected(override val reason: String) : AppError
}

inline fun <T, E : AppError, R> AppResult<T, E>.map(transform: (T) -> R): AppResult<R, E> = when (this) {
    is AppResult.Ok -> AppResult.Ok(transform(value))
    is AppResult.Err -> this
}

inline fun <T, E : AppError, R> AppResult<T, E>.flatMap(transform: (T) -> AppResult<R, E>): AppResult<R, E> = when (this) {
    is AppResult.Ok -> transform(value)
    is AppResult.Err -> this
}

inline fun <T, E : AppError, F : AppError> AppResult<T, E>.mapError(transform: (E) -> F): AppResult<T, F> = when (this) {
    is AppResult.Ok -> this
    is AppResult.Err -> AppResult.Err(transform(error))
}

inline fun <T, E : AppError> AppResult<T, E>.onOk(block: (T) -> Unit): AppResult<T, E> = also { if (it is AppResult.Ok) block(it.value) }

inline fun <T, E : AppError> AppResult<T, E>.onErr(block: (E) -> Unit): AppResult<T, E> = also { if (it is AppResult.Err) block(it.error) }

inline fun <T, E : AppError> AppResult<T, E>.getOrElse(fallback: (E) -> T): T = when (this) {
    is AppResult.Ok -> value
    is AppResult.Err -> fallback(error)
}

fun <T> ok(value: T): AppResult<T, Nothing> = AppResult.Ok(value)
fun <E : AppError> err(error: E): AppResult<Nothing, E> = AppResult.Err(error)

/**
 * Runs [block], converting thrown exceptions to [AppError] via [mapThrowable] while always re-throwing
 * [CancellationException] so structured concurrency is never broken.
 */
@Suppress("TooGenericExceptionCaught")
inline fun <T, E : AppError> runCatchingApp(mapThrowable: (Throwable) -> E, block: () -> T): AppResult<T, E> = try {
    AppResult.Ok(block())
} catch (e: CancellationException) {
    throw e
} catch (e: Throwable) {
    AppResult.Err(mapThrowable(e))
}
