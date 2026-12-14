package com.luo.apps

/** Stable size ordering; unknown/zero sizes remain valid and sort as zero. */
internal fun <T> gallerySortBySize(items: List<T>, sizeOf: (T) -> Long, descending: Boolean): List<T> =
    if (descending) items.sortedByDescending { sizeOf(it).coerceAtLeast(0L) }
    else items.sortedBy { sizeOf(it).coerceAtLeast(0L) }
