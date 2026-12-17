package com.aether.core.sync.metering

import com.aether.core.common.dispatchers.SingleAetherDispatchers
import com.aether.core.common.time.FakeClock
import com.aether.core.database.model.BandwidthCategory
import com.aether.core.database.model.NetworkClass
import com.aether.core.network.http.TrafficCategory
import com.aether.core.network.metering.BandwidthMeter
import com.aether.core.network.metering.MeteredLink
import com.aether.core.sync.testing.inMemoryDatabase
import java.time.ZoneOffset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class BandwidthRecorderTest {
    private val clock = FakeClock(startMillis = 86_400_000L * 20_000 + 3_600_000L)
    private val db = inMemoryDatabase(clock)
    private var link = MeteredLink.CELLULAR
    private val meter = BandwidthMeter { link }
    private val recorder = BandwidthRecorder(
        meter,
        db.bandwidthDao(),
        clock,
        SingleAetherDispatchers(Dispatchers.Unconfined),
        zone = { ZoneOffset.UTC },
    )

    @After
    fun tearDown() = db.close()

    @Test
    fun flushesCountersIntoDailyRowsPerCategoryAndNetwork(): Unit = runBlocking {
        meter.socketListener().onFrame(outbound = true, rawBytes = 1_000, wireBytes = 400)
        meter.socketListener().onFrame(outbound = false, rawBytes = 2_000, wireBytes = 700)
        meter.recordWire(TrafficCategory.BACKUP, sent = 5_000, received = 0)
        recorder.flush()
        meter.socketListener().onFrame(outbound = true, rawBytes = 500, wireBytes = 100)
        link = MeteredLink.WIFI
        meter.recordRaw(TrafficCategory.MEDIA, sent = 0, received = 9_000)
        recorder.flush()

        val rows = db.bandwidthDao().observeRange(20_000, 20_000).first()
        val messages = rows.single { it.category == BandwidthCategory.MESSAGES }
        assertEquals(NetworkClass.CELLULAR, messages.networkClass)
        assertEquals(500L, messages.bytesSentWire)
        assertEquals(700L, messages.bytesReceivedWire)
        assertEquals(1_500L, messages.bytesSentRaw)
        assertEquals(2_000L, messages.bytesReceivedRaw)
        assertEquals(NetworkClass.WIFI, rows.single { it.category == BandwidthCategory.MEDIA }.networkClass)

        val totals = db.bandwidthDao().observeTotalsByCategory(0).first().associateBy { it.category }
        assertEquals(1_200L, totals.getValue(BandwidthCategory.MESSAGES).bytesWire)
        assertEquals(3_500L, totals.getValue(BandwidthCategory.MESSAGES).bytesRaw)
        assertEquals(5_000L, totals.getValue(BandwidthCategory.BACKUP).bytesWire)
    }

    @Test
    fun newDayStartsANewRowAndOldRowsArePruned(): Unit = runBlocking {
        meter.recordWire(TrafficCategory.MESSAGES, 10, 10)
        recorder.flush()
        clock.advanceBy(86_400_000L * (BandwidthRecorder.DEFAULT_RETENTION_DAYS + 1))
        meter.recordWire(TrafficCategory.MESSAGES, 1, 1)
        recorder.flush()
        val rows = db.bandwidthDao().observeRange(0, Long.MAX_VALUE).first()
        assertEquals(listOf(20_000L + BandwidthRecorder.DEFAULT_RETENTION_DAYS + 1), rows.map { it.dayEpoch })
        assertEquals(1L, rows.single().bytesSentWire)
    }
}
