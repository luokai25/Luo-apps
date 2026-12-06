package com.luo.apps

import java.util.Calendar

/**
 * Advances a recurring task using local calendar arithmetic.
 * Monthly tasks created on the last day of a month stay month-end (Jan 31 ->
 * Feb 28/29 -> Mar 31) instead of overflowing into the following month.
 */
internal fun nextPlannerOccurrence(dueMillis: Long, repeatRule: Int): Long {
    val calendar = Calendar.getInstance().apply { timeInMillis = dueMillis }
    when (repeatRule) {
        1 -> calendar.add(Calendar.DAY_OF_YEAR, 1)
        2 -> calendar.add(Calendar.WEEK_OF_YEAR, 1)
        3 -> {
            val originalDay = calendar.get(Calendar.DAY_OF_MONTH)
            val wasMonthEnd = originalDay == calendar.getActualMaximum(Calendar.DAY_OF_MONTH)
            calendar.set(Calendar.DAY_OF_MONTH, 1)
            calendar.add(Calendar.MONTH, 1)
            val targetDay = if (wasMonthEnd) calendar.getActualMaximum(Calendar.DAY_OF_MONTH)
                else originalDay.coerceAtMost(calendar.getActualMaximum(Calendar.DAY_OF_MONTH))
            calendar.set(Calendar.DAY_OF_MONTH, targetDay)
        }
    }
    return calendar.timeInMillis
}
