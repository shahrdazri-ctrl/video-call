package com.aether.core.database

import kotlin.random.Random

/** Deterministic Zipf-skewed synthetic chat corpus (mirror of the JVM stress corpus). */
class MessageCorpus(seed: Int = 42) {
    private val random = Random(seed)
    private val syllables = listOf(
        "ka", "lo", "mi", "ne", "ru", "ta", "vo", "shi", "an", "el", "or", "ush", "qua", "zen", "pri", "sto", "bel",
        "dra", "fin", "gor", "hal", "jun", "pex", "wil",
    )

    val vocabulary: List<String> = buildSet {
        while (size < VOCABULARY_SIZE) {
            add((0 until random.nextInt(2, 5)).joinToString("") { syllables[random.nextInt(syllables.size)] })
        }
    }.toList()

    fun nextBody(): String = (0 until random.nextInt(6, 19)).joinToString(" ") { vocabulary[zipfIndex()] }

    fun queries(count: Int): List<String> = List(count) {
        val words = (0 until random.nextInt(1, 3)).map { vocabulary[zipfIndex()] }
        words.joinToString(" ") { word -> word.take(random.nextInt(3, 6).coerceAtMost(word.length)) }
    }

    private fun zipfIndex(): Int {
        val u = random.nextDouble()
        return ((VOCABULARY_SIZE * u * u * u).toInt()).coerceIn(0, VOCABULARY_SIZE - 1)
    }

    companion object {
        const val VOCABULARY_SIZE = 2_000
    }
}

data class LatencyStats(val p50: Double, val p95: Double, val max: Double) {
    override fun toString(): String = "p50=%.2fms p95=%.2fms max=%.2fms".format(p50, p95, max)

    companion object {
        fun of(nanos: List<Long>): LatencyStats {
            val sorted = nanos.sorted().map { it / 1_000_000.0 }
            fun pct(p: Double) = sorted[((sorted.size - 1) * p).toInt()]
            return LatencyStats(pct(0.50), pct(0.95), sorted.last())
        }
    }
}
