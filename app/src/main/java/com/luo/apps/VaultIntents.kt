package com.luo.apps

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri

object VaultIntents {
    fun findActivity(context: Context): Activity? {
        var current: Context? = context
        while (current != null) {
            if (current is Activity) return current
            current = (current as? ContextWrapper)?.baseContext
        }
        return null
    }

    const val EXTRA_URIS = "luo_vault_import_uris"
    const val EXTRA_TEXT_TITLE = "luo_vault_text_title"
    const val EXTRA_TEXT_BODY = "luo_vault_text_body"
    const val EXTRA_PRIVATE_FILE_PATH = "luo_vault_private_file_path"

    fun openUris(context: Context, uris: List<Uri>) {
        if (uris.isEmpty()) return
        val payload = Intent(context, VaultActivity::class.java)
            .putStringArrayListExtra(EXTRA_URIS, ArrayList(uris.map(Uri::toString)))
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        openProtected(context, payload)
    }

    fun openPrivateFile(context: Context, file: java.io.File) {
        val payload = Intent(context, VaultActivity::class.java)
            .putExtra(EXTRA_PRIVATE_FILE_PATH, file.absolutePath)
        openProtected(context, payload)
    }

    fun openText(context: Context, title: String, body: String) {
        val payload = Intent(context, VaultActivity::class.java)
            .putExtra(EXTRA_TEXT_TITLE, title.ifBlank { "Private note" })
            .putExtra(EXTRA_TEXT_BODY, body)
        openProtected(context, payload)
    }

    private fun openProtected(context: Context, payload: Intent) {
        if (AppLockPrefs.isEnabled(context) || AppLockPrefs.hasPin(context)) {
            val lock = Intent(context, AppLockActivity::class.java)
                .putExtra(AppLockActivity.EXTRA_TARGET, VaultActivity::class.java.simpleName)
                .putExtras(payload)
                .addFlags(payload.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION)
            context.startActivity(lock)
        } else {
            context.startActivity(payload)
        }
    }
}
