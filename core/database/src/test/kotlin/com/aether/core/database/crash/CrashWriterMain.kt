package com.aether.core.database.crash

import java.io.File
import java.util.Random

/**
 * Child process for [SigkillRecoveryFuzzTest]: writes sends and acknowledgements with the production transaction shape
 * until it is killed. A line is printed only after its transaction committed (`C <id>` send, `S <id>` acknowledged), so
 * everything the parent read is a write the database promised to keep.
 *
 * Arguments: `<database file> <seed>`.
 */
object CrashWriterMain {
    @JvmStatic
    fun main(args: Array<String>) {
        val file = File(args[0])
        val random = Random(args[1].toLong())
        val out = System.out.bufferedWriter()
        var sequence = 0L
        val prefix = "%016x".format(random.nextLong())
        CrashWorkload.open(file).use { c ->
            // The pid lets the parent SIGKILL this process (the Android unit-test API level has no Process.pid()).
            out.write("READY ${File("/proc/self").canonicalFile.name}\n")
            out.flush()
            while (true) {
                val roll = random.nextInt(BURST_ROLL)
                val now = System.currentTimeMillis()
                if (roll < ACK_ROLL) {
                    val acknowledged = CrashWorkload.acknowledgeOldest(c, now)
                    c.commit()
                    if (acknowledged != null) out.write("S $acknowledged\n")
                } else {
                    // A send burst: one transaction with 1..64 message+outbox pairs keeps transactions open long enough
                    // for the kill to land inside them.
                    val ids = List(if (roll < SINGLE_ROLL) 1 else 1 + random.nextInt(MAX_BURST)) {
                        "$prefix-${sequence++}"
                    }
                    ids.forEach { CrashWorkload.insertSend(c, it, now, MIN_PAYLOAD + random.nextInt(MAX_PAYLOAD)) }
                    c.commit()
                    ids.forEach { out.write("C $it\n") }
                }
                out.flush()
            }
        }
    }

    private const val ACK_ROLL = 30
    private const val SINGLE_ROLL = 85
    private const val BURST_ROLL = 100
    private const val MAX_BURST = 64
    private const val MIN_PAYLOAD = 64
    private const val MAX_PAYLOAD = 6_000
}
