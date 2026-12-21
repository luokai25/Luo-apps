package com.luo.apps

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.database.sqlite.SQLiteDatabase
import android.os.Bundle
import android.widget.RemoteViews
import androidx.core.content.ContextCompat
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import java.util.concurrent.Executors

private const val WIDGET_PREFS = "luo_widget_state"
private val widgetIoExecutor = Executors.newSingleThreadExecutor { task ->
    Thread(task, "LuoWidgetUpdates").apply { isDaemon = true }
}

private fun widgetPending(context: Context, action: String, requestCode: Int): PendingIntent {
    val intent = Intent(context, LuoWidgetActionReceiver::class.java).setAction(action)
    return PendingIntent.getBroadcast(
        context, requestCode, intent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )
}

private fun openApp(context: Context, activity: Class<*>, requestCode: Int): PendingIntent {
    val intent = Intent(context, LuoWidgetOpenReceiver::class.java)
        .putExtra(LuoWidgetOpenReceiver.EXTRA_TARGET, activity.simpleName)
    return PendingIntent.getBroadcast(
        context, requestCode, intent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )
}

private fun launchWidgetTarget(context: Context, targetName: String) {
    val target = resolveLuoWidgetTarget(targetName) ?: return
    val launch = if (shouldRouteLuoWidgetThroughAppLock(AppLockPrefs.isEnabled(context))) {
        Intent(context, AppLockActivity::class.java)
            .putExtra(AppLockActivity.EXTRA_TARGET, target.simpleName)
    } else {
        Intent(context, target)
    }
    launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
    context.startActivity(launch)
}

class LuoMusicWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        ids.forEach { update(context, manager, it) }
    }

    companion object {
        fun refresh(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            manager.getAppWidgetIds(ComponentName(context, LuoMusicWidgetProvider::class.java))
                .forEach { update(context, manager, it) }
        }

        private fun update(context: Context, manager: AppWidgetManager, id: Int) {
            val prefs = context.getSharedPreferences("luo_music", Context.MODE_PRIVATE)
            val locked = AppLockPrefs.isEnabled(context)
            val title = if (locked) "Luo Music locked" else
                prefs.getString("last_track_title", null)?.takeIf { it.isNotBlank() } ?: "Choose something to play"
            val artist = if (locked) "Unlock Luo Apps to view track details" else
                prefs.getString("last_track_artist", null)?.takeIf { it.isNotBlank() } ?: "Luo Music"
            val playing = shouldShowLuoWidgetPlaybackState(locked) && prefs.getBoolean("widget_is_playing", false)
            val views = RemoteViews(context.packageName, R.layout.widget_luo_music).apply {
                setTextViewText(R.id.widget_music_title, title)
                setTextViewText(R.id.widget_music_artist, artist)
                setTextViewText(R.id.widget_music_play, if (playing) "Ⅱ" else "▶")
                setOnClickPendingIntent(R.id.widget_music_previous, widgetPending(context, LuoWidgetActionReceiver.ACTION_PREVIOUS, 7101))
                setOnClickPendingIntent(R.id.widget_music_play, widgetPending(context, LuoWidgetActionReceiver.ACTION_TOGGLE, 7102))
                setOnClickPendingIntent(R.id.widget_music_next, widgetPending(context, LuoWidgetActionReceiver.ACTION_NEXT, 7103))
                setOnClickPendingIntent(R.id.widget_music_open, openApp(context, MusicActivity::class.java, 7104))
            }
            manager.updateAppWidget(id, views)
        }
    }
}

class LuoPlannerWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val pending = goAsync()
        widgetIoExecutor.execute {
            try {
                ids.forEach { updateNow(context, manager, it) }
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        fun refresh(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, LuoPlannerWidgetProvider::class.java))
            widgetIoExecutor.execute { ids.forEach { updateNow(context, manager, it) } }
        }

        private fun updateNow(context: Context, manager: AppWidgetManager, id: Int) {
            val locked = shouldHideLuoWidgetPreview(AppLockPrefs.isEnabled(context))
            var title = if (locked) "Unlock Luo Apps" else "Nothing scheduled yet"
            var subtitle = if (locked) "Task preview hidden while App Lock is on" else "Your upcoming tasks will appear here"
            var count = 0
            if (!locked) {
                val database = context.getDatabasePath("luo_planner.db")
                if (database.isFile) runCatching {
                    SQLiteDatabase.openDatabase(database.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
                        db.rawQuery("SELECT COUNT(*) FROM tasks WHERE done=0", null).use { cursor ->
                            if (cursor.moveToFirst()) count = cursor.getInt(0)
                        }
                        db.rawQuery("SELECT title, due FROM tasks WHERE done=0 ORDER BY due ASC, priority DESC LIMIT 1", null).use { cursor ->
                            if (cursor.moveToFirst()) {
                                title = cursor.getString(0).ifBlank { "Untitled task" }
                                subtitle = java.text.SimpleDateFormat("EEE · h:mm a", java.util.Locale.getDefault())
                                    .format(java.util.Date(cursor.getLong(1)))
                            }
                        }
                    }
                }
            }
            val views = RemoteViews(context.packageName, R.layout.widget_luo_planner).apply {
                setTextViewText(R.id.widget_planner_count, if (locked) "Private" else "$count open")
                setTextViewText(R.id.widget_planner_title, title)
                setTextViewText(R.id.widget_planner_subtitle, subtitle)
                setOnClickPendingIntent(R.id.widget_planner_open, openApp(context, PlannerActivity::class.java, 7201))
            }
            if (AppLockPrefs.isEnabled(context)) {
                views.setTextViewText(R.id.widget_planner_count, "Private")
                views.setTextViewText(R.id.widget_planner_title, "Unlock Luo Apps")
                views.setTextViewText(R.id.widget_planner_subtitle, "Task preview hidden while App Lock is on")
            }
            manager.updateAppWidget(id, views)
        }
    }
}

class LuoNotesWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val pending = goAsync()
        widgetIoExecutor.execute {
            try {
                ids.forEach { updateNow(context, manager, it) }
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        fun refresh(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, LuoNotesWidgetProvider::class.java))
            widgetIoExecutor.execute { ids.forEach { updateNow(context, manager, it) } }
        }

        private fun updateNow(context: Context, manager: AppWidgetManager, id: Int) {
            val locked = shouldHideLuoWidgetPreview(AppLockPrefs.isEnabled(context))
            var title = if (locked) "Private note hidden" else "Your notes, at a glance"
            var body = if (locked) "Unlock Luo Apps to view note content." else "Tap to write something down."
            if (!locked) {
                val database = context.getDatabasePath("luo_notes.db")
                if (database.isFile) runCatching {
                    SQLiteDatabase.openDatabase(database.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
                        db.rawQuery(
                            "SELECT title, body FROM notes WHERE deleted=0 AND archived=0 ORDER BY pinned DESC, updated_at DESC LIMIT 1",
                            null
                        ).use { cursor ->
                            if (cursor.moveToFirst()) {
                                title = cursor.getString(0).ifBlank { "Untitled note" }
                                body = cursor.getString(1).replace(Regex("\\s+"), " ").take(110)
                                    .ifBlank { "Tap to continue writing." }
                            }
                        }
                    }
                }
            }
            val views = RemoteViews(context.packageName, R.layout.widget_luo_notes).apply {
                setTextViewText(R.id.widget_notes_title, title)
                setTextViewText(R.id.widget_notes_body, body)
                setOnClickPendingIntent(R.id.widget_notes_open, openApp(context, NotesActivity::class.java, 7301))
            }
            if (AppLockPrefs.isEnabled(context)) {
                views.setTextViewText(R.id.widget_notes_title, "Private note hidden")
                views.setTextViewText(R.id.widget_notes_body, "Unlock Luo Apps to view note content.")
            }
            manager.updateAppWidget(id, views)
        }
    }
}

class LuoQuickActionsWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        ids.forEach { update(context, manager, it) }
    }

    companion object {
        fun refresh(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            manager.getAppWidgetIds(ComponentName(context, LuoQuickActionsWidgetProvider::class.java))
                .forEach { update(context, manager, it) }
        }

        private fun update(context: Context, manager: AppWidgetManager, id: Int) {
            val views = RemoteViews(context.packageName, R.layout.widget_luo_quick_actions).apply {
                setOnClickPendingIntent(R.id.widget_quick_camera, openApp(context, CameraActivity::class.java, 7401))
                setOnClickPendingIntent(R.id.widget_quick_recorder, openApp(context, RecorderActivity::class.java, 7402))
            }
            manager.updateAppWidget(id, views)
        }
    }
}

class LuoWidgetOpenReceiver : android.content.BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val targetName = intent.getStringExtra(EXTRA_TARGET) ?: return
        launchWidgetTarget(context, targetName)
    }

    companion object {
        const val EXTRA_TARGET = "com.luo.apps.widget.TARGET"
    }
}

fun refreshLuoWidgets(context: Context) {
    LuoMusicWidgetProvider.refresh(context)
    LuoPlannerWidgetProvider.refresh(context)
    LuoNotesWidgetProvider.refresh(context)
    LuoQuickActionsWidgetProvider.refresh(context)
}

class LuoWidgetActionReceiver : android.content.BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (shouldRouteLuoWidgetThroughAppLock(AppLockPrefs.isEnabled(context))) {
            launchWidgetTarget(context, MusicActivity::class.java.simpleName)
            return
        }
        val pending = goAsync()
        val token = SessionToken(context, ComponentName(context, LuoMusicService::class.java))
        val future = MediaController.Builder(context, token).buildAsync()
        future.addListener({
            try {
                if (shouldRouteLuoWidgetThroughAppLock(AppLockPrefs.isEnabled(context))) {
                    launchWidgetTarget(context, MusicActivity::class.java.simpleName)
                    return@addListener
                }
                val controller = future.get()
                when (action) {
                    ACTION_TOGGLE -> if (controller.currentMediaItem == null) launchWidgetTarget(context, MusicActivity::class.java.simpleName) else if (controller.isPlaying) controller.pause() else controller.play()
                    ACTION_NEXT -> controller.seekToNextMediaItem()
                    ACTION_PREVIOUS -> controller.seekToPreviousMediaItem()
                }
                val metadata = controller.currentMediaItem?.mediaMetadata
                context.getSharedPreferences("luo_music", Context.MODE_PRIVATE).edit()
                    .putBoolean("widget_is_playing", controller.isPlaying)
                    .putString("last_track_title", metadata?.title?.toString().orEmpty())
                    .putString("last_track_artist", metadata?.artist?.toString().orEmpty())
                    .apply()
                LuoMusicWidgetProvider.refresh(context)
                MediaController.releaseFuture(future)
            } catch (_: Exception) {
                runCatching { MediaController.releaseFuture(future) }
            } finally {
                pending.finish()
            }
        }, ContextCompat.getMainExecutor(context))
    }

    companion object {
        const val ACTION_TOGGLE = "com.luo.apps.widget.MUSIC_TOGGLE"
        const val ACTION_NEXT = "com.luo.apps.widget.MUSIC_NEXT"
        const val ACTION_PREVIOUS = "com.luo.apps.widget.MUSIC_PREVIOUS"
    }
}
