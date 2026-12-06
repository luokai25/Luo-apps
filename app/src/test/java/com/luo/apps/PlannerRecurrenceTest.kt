package com.luo.apps

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class PlannerRecurrenceTest {
    private fun inUtc(block: () -> Unit) {
        val previous = TimeZone.getDefault()
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
        try { block() } finally { TimeZone.setDefault(previous) }
    }

    private fun date(year: Int, month: Int, day: Int): Long =
        Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
            set(year, month, day, 9, 30, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

    private fun dayOf(result: Long): Triple<Int, Int, Int> {
        val c = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply { timeInMillis = result }
        return Triple(c.get(Calendar.YEAR), c.get(Calendar.MONTH), c.get(Calendar.DAY_OF_MONTH))
    }

    @Test
    fun monthlyEndOfMonthStaysAtEndAcrossShortMonth() = inUtc {
        assertEquals(Triple(2025, Calendar.FEBRUARY, 28), dayOf(nextPlannerOccurrence(date(2025, Calendar.JANUARY, 31), 3)))
        assertEquals(Triple(2025, Calendar.MARCH, 28), dayOf(nextPlannerOccurrence(date(2025, Calendar.FEBRUARY, 28), 3)))
    }

    @Test
    fun monthlyRecurrenceClampsNonMonthEndDates() = inUtc {
        assertEquals(Triple(2025, Calendar.FEBRUARY, 28), dayOf(nextPlannerOccurrence(date(2025, Calendar.JANUARY, 30), 3)))
        assertEquals(Triple(2025, Calendar.MARCH, 28), dayOf(nextPlannerOccurrence(date(2025, Calendar.FEBRUARY, 28), 3)))
    }

    @Test
    fun leapYearFebruaryEndAdvancesToMarchEnd() = inUtc {
        assertEquals(Triple(2024, Calendar.MARCH, 29), dayOf(nextPlannerOccurrence(date(2024, Calendar.FEBRUARY, 29), 3)))
    }

    @Test
    fun dailyAndWeeklyRulesUseCalendarArithmetic() = inUtc {
        assertEquals(Triple(2025, Calendar.MARCH, 1), dayOf(nextPlannerOccurrence(date(2025, Calendar.FEBRUARY, 28), 1)))
        assertEquals(Triple(2025, Calendar.MARCH, 7), dayOf(nextPlannerOccurrence(date(2025, Calendar.FEBRUARY, 28), 2)))
    }
}
