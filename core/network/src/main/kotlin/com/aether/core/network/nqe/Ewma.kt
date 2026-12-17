package com.aether.core.network.nqe

/**
 * Exponentially weighted moving average: `value = alpha * sample + (1 - alpha) * value`.
 * The first sample initialises the average so a cold estimator converges immediately.
 */
class Ewma(private val alpha: Double) {
    init {
        require(alpha > 0.0 && alpha <= 1.0) { "alpha must be in (0, 1]" }
    }

    var value: Double? = null
        private set

    var samples: Int = 0
        private set

    fun add(sample: Double): Double {
        require(!sample.isNaN() && sample >= 0.0) { "samples are non-negative numbers" }
        val next = value?.let { alpha * sample + (1 - alpha) * it } ?: sample
        value = next
        samples++
        return next
    }

    fun reset() {
        value = null
        samples = 0
    }
}

/**
 * Loss counter over the last [capacity] outcomes (probe answered / frame acknowledged = success, timeout or
 * retransmission = loss). A ring buffer keeps the ratio responsive after the link recovers.
 */
class LossWindow(private val capacity: Int = DEFAULT_CAPACITY) {
    private val outcomes = BooleanArray(capacity)
    private var size = 0
    private var next = 0
    private var losses = 0

    init {
        require(capacity > 0)
    }

    fun record(lost: Boolean) {
        if (size == capacity) {
            if (outcomes[next]) losses--
        } else {
            size++
        }
        outcomes[next] = lost
        if (lost) losses++
        next = (next + 1) % capacity
    }

    /** Loss ratio, or null until [MIN_SAMPLES] outcomes have been seen (a single timeout is not 100 % loss). */
    fun ratio(): Double? = if (size < MIN_SAMPLES) null else losses.toDouble() / size

    val count: Int get() = size

    fun reset() {
        size = 0
        next = 0
        losses = 0
    }

    companion object {
        const val DEFAULT_CAPACITY = 40
        const val MIN_SAMPLES = 8
    }
}
