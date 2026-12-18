package dev.railpal

import dev.railpal.domain.DelayMerger
import dev.railpal.domain.Journey
import dev.railpal.domain.Leg
import dev.railpal.domain.LiveEntry
import dev.railpal.domain.StopTime
import dev.railpal.domain.TrainLive
import dev.railpal.domain.TrainStationStatus
import dev.railpal.domain.Trip
import dev.railpal.domain.delayText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class DelayMergerTest {
    private val trip = Trip(
        "123", "自強", 0,
        listOf(
            StopTime("A", 600, 600),
            StopTime("B", 620, 622),
            StopTime("C", 650, 651),
            StopTime("D", 700, 700),
        ),
    )
    private val t0 = Instant.parse("2026-12-18T02:00:00Z")

    private fun e(station: String, status: TrainStationStatus, delay: Int, at: Instant?, no: String = "123") =
        LiveEntry(no, station, "站$station", status, delay, at)

    @Test fun picksNewestUpdate() {
        val m = DelayMerger.latestByTrain(
            listOf(
                e("B", TrainStationStatus.DEPARTED, 3, t0),
                e("C", TrainStationStatus.AT_STATION, 7, t0.plusSeconds(60)),
            ),
        )
        assertEquals(7, m["123"]!!.delayMinutes)
        assertEquals("C", m["123"]!!.stationId)
    }

    @Test fun tieBrokenByFurthestStationOnTrip() {
        val m = DelayMerger.latestByTrain(
            listOf(
                e("C", TrainStationStatus.APPROACHING, 5, t0),
                e("B", TrainStationStatus.DEPARTED, 4, t0),
            ),
            trips = mapOf("123" to trip),
        )
        assertEquals("C", m["123"]!!.stationId)
    }

    @Test fun trimsTrainNoAndClampsNegativeDelay() {
        val m = DelayMerger.latestByTrain(listOf(e("B", TrainStationStatus.AT_STATION, -2, null, no = " 123 ")))
        assertEquals(0, m["123"]!!.delayMinutes)
        assertEquals("準點", m["123"]!!.delayText)
    }

    @Test fun separatesTrains() {
        val m = DelayMerger.latestByTrain(
            listOf(e("B", TrainStationStatus.AT_STATION, 1, t0), e("X", TrainStationStatus.AT_STATION, 9, t0, no = "456")),
        )
        assertEquals(setOf("123", "456"), m.keys)
    }

    @Test fun estimateShiftsUpcomingStopsOnly() {
        val live = TrainLive("123", 8, "B", "站B", TrainStationStatus.DEPARTED, t0)
        val est = DelayMerger.estimate(trip, live)
        assertTrue(est[0].passed)
        assertTrue(est[1].passed) // 已離開 B
        assertTrue(est[1].isCurrent)
        assertFalse(est[2].passed)
        assertEquals(600, est[0].estimatedDeparture) // 已過的站不位移
        assertEquals(658, est[2].estimatedArrival)
        assertEquals(708, est[3].estimatedArrival)
    }

    @Test fun estimateAtStationIsNotPassed() {
        val live = TrainLive("123", 2, "C", "站C", TrainStationStatus.AT_STATION, t0)
        val est = DelayMerger.estimate(trip, live)
        assertFalse(est[2].passed)
        assertTrue(est[2].isCurrent)
        assertEquals(653, est[2].estimatedDeparture)
    }

    @Test fun estimateWithoutLiveUsesClock() {
        val est = DelayMerger.estimate(trip, null, nowMinutes = 630)
        assertEquals(listOf(true, true, false, false), est.map { it.passed })
        assertEquals(trip.stops.map { it.arrival }, est.map { it.estimatedArrival })
    }

    @Test fun liveStationNotOnTripKeepsDelayButNoPosition() {
        val live = TrainLive("123", 4, "ZZ", "他站", TrainStationStatus.AT_STATION, t0)
        val est = DelayMerger.estimate(trip, live)
        assertTrue(est.none { it.isCurrent })
        assertEquals(704, est[3].estimatedArrival)
    }

    @Test fun transferSlackDetectsMissedConnection() {
        val second = Trip("2701", "區間", 0, listOf(StopTime("D", 708, 708), StopTime("E", 730, 730)))
        val j = Journey(listOf(Leg(trip, 0, 3), Leg(second, 0, 1)))
        val ok = DelayMerger.transferSlack(j, emptyMap()) { 5 }
        assertEquals(listOf(3), ok)
        val late = DelayMerger.transferSlack(j, mapOf("123" to TrainLive("123", 6, "C", "", TrainStationStatus.DEPARTED, null))) { 5 }
        assertEquals(listOf(-3), late)
    }

    @Test fun forJourneyOnlyIncludesKnownTrains() {
        val j = Journey(listOf(Leg(trip, 0, 2)))
        assertTrue(DelayMerger.forJourney(j, emptyMap()).isEmpty())
        val m = DelayMerger.forJourney(j, mapOf("123" to TrainLive("123", 1, "A", "", TrainStationStatus.DEPARTED, null)))
        assertEquals(1, m["123"]!!.delayMinutes)
    }

    @Test fun parsesStatusAndTime() {
        assertEquals(TrainStationStatus.APPROACHING, DelayMerger.statusOf(0))
        assertEquals(TrainStationStatus.AT_STATION, DelayMerger.statusOf(1))
        assertEquals(TrainStationStatus.DEPARTED, DelayMerger.statusOf(2))
        assertEquals(Instant.parse("2026-12-18T02:03:00Z"), DelayMerger.parseInstant("2026-12-18T10:03:00+08:00"))
        assertNull(DelayMerger.parseInstant("bad"))
        assertEquals("晚 12 分", delayText(12))
    }
}
