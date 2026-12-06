package com.luo.apps

import java.util.Calendar

/**
 * Advances a recurring task using local calendar arithmetic.
 * Monthly tasks clamp to the last valid day in shorter months (Jan 31 ->
 * Feb 28/29 -> Mar 28) instead of overflowing into the following month.
 */
internal fun nextPlannerOccurrence(dueMillis: Long, repeatRule: Int): Long {
    val calendar = Calendar.getInstance().apply { timeInMillis = dueMillis }
    when (repeatRule) {
        1 -> calendar.add(Calendar.DAY_OF_YEAR, 1)
        2 -> calendar.add(Calendar.WEEK_OF_YEAR, 1)
        3 -> {
            val originalDay = calendar.get(Calendar.DAY_OF_MONTH)
            calendar.set(Calendar.DAY_OF_MONTH, 1)
            calendar.add(Calendar.MONTH, 1)
            calendar.set(Calendar.DAY_OF_MONTH, originalDay.coerceAtMost(calendar.getActualMaximum(Calendar.DAY_OF_MONTH)))
        }
    }
    return calendar.timeInMillis
}
