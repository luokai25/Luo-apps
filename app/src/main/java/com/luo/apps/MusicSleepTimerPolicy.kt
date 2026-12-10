package com.luo.apps

internal object MusicSleepTimerPolicy {
    val supportedMinutes = listOf(15, 30, 45, 60)
    fun durationMillis(minutes: Int): Long? = minutes.takeIf { it in supportedMinutes }?.times(60_000L)
}
