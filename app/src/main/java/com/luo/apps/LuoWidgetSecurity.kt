package com.luo.apps

import android.app.Activity

internal fun resolveLuoWidgetTarget(targetName: String): Class<out Activity>? = when (targetName) {
    "CameraActivity" -> CameraActivity::class.java
    "RecorderActivity" -> RecorderActivity::class.java
    "MusicActivity" -> MusicActivity::class.java
    "NotesActivity" -> NotesActivity::class.java
    "PlannerActivity" -> PlannerActivity::class.java
    else -> null
}

internal fun shouldHideLuoWidgetPreview(appLockEnabled: Boolean): Boolean = appLockEnabled

internal fun shouldRouteLuoWidgetThroughAppLock(appLockEnabled: Boolean): Boolean = appLockEnabled

internal fun shouldShowLuoWidgetPlaybackState(appLockEnabled: Boolean): Boolean = !appLockEnabled
