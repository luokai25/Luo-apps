package com.luo.apps

import android.content.Context
import android.content.Intent
import android.net.Uri

object VaultIntents {
    const val EXTRA_URIS = "luo_vault_import_uris"
    const val EXTRA_TEXT_TITLE = "luo_vault_text_title"
    const val EXTRA_TEXT_BODY = "luo_vault_text_body"

    fun openUris(context: Context, uris: List<Uri>) {
        if (uris.isEmpty()) return
        val payload = Intent(context, VaultActivity::class.java)
            .putStringArrayListExtra(EXTRA_URIS, ArrayList(uris.map(Uri::toString)))
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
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
            context.startActivity(lock)
        } else {
            context.startActivity(payload)
        }
    }
}
