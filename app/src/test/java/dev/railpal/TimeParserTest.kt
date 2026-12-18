package dev.railpal

import dev.railpal.domain.RawStop
import dev.railpal.domain.TimeParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TimeParserTest {
    @Test fun parsesHourMinute() {
        assertEquals(365, TimeParser.parseHm("06:05"))
        assertEquals(365, TimeParser.parseHm("6:05"))
        assertEquals(0, TimeParser.parseHm("00:00"))
        assertEquals(1439, TimeParser.parseHm("23:59"))
    }

    @Test fun parsesSecondsAndWhitespace() {
        assertEquals(725, TimeParser.parseHm(" 12:05:30 "))
    }

    @Test fun acceptsAfterMidnightNotation() {
        assertEquals(1450, TimeParser.parseHm("24:10"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsGarbage() {
        TimeParser.parseHm("6點05")
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsBadMinute() {
        TimeParser.parseHm("06:75")
    }

    @Test fun orNullReturnsNullForBlankOrInvalid() {
        assertNull(TimeParser.parseHmOrNull(null))
        assertNull(TimeParser.parseHmOrNull(""))
        assertNull(TimeParser.parseHmOrNull("xx"))
    }

    @Test fun normalizesSimpleTrip() {
        val stops = TimeParser.normalizeStops(
            listOf(
                RawStop("1000", "08:00", "08:00"),
                RawStop("1020", "08:08", "08:09"),
                RawStop("1080", "08:30", "08:30"),
            ),
        )
        assertEquals(listOf(480, 488, 510), stops.map { it.arrival })
        assertEquals(listOf(480, 489, 510), stops.map { it.departure })
    }

    @Test fun crossesMidnightMonotonically() {
        val stops = TimeParser.normalizeStops(
            listOf(
                RawStop("A", "23:40", "23:42"),
                RawStop("B", "23:58", "00:01"), // 停靠時跨日
                RawStop("C", "00:20", "00:21"),
                RawStop("D", "01:05", null),
            ),
        )
        assertEquals(listOf(1420, 1438, 1460, 1505), stops.map { it.arrival })
        assertEquals(listOf(1422, 1441, 1461, 1505), stops.map { it.departure })
    }

    @Test fun fillsMissingTimesAndSkipsEmptyStops() {
        val stops = TimeParser.normalizeStops(
            listOf(
                RawStop("A", null, "07:00"),
                RawStop("X", null, null),
                RawStop("B", "07:30", ""),
            ),
        )
        assertEquals(2, stops.size)
        assertEquals(420, stops[0].arrival)
        assertEquals(450, stops[1].departure)
    }

    @Test fun formatsClockAndDuration() {
        assertEquals("01:05", TimeParser.format(1505))
        assertEquals("09:03", TimeParser.format(543))
        assertEquals("45分", TimeParser.duration(45))
        assertEquals("2小時05分", TimeParser.duration(125))
    }
}
