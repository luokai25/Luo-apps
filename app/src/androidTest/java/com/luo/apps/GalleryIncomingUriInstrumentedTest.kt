package com.luo.apps

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class GalleryIncomingUriInstrumentedTest {
    @Test
    fun sendAcceptsOnlyUriParcelable() {
        val uri = Uri.parse("content://example/image/1")
        assertEquals(uri, extractGalleryIncomingUri(Intent.ACTION_SEND, null, uri))
        assertNull(extractGalleryIncomingUri(Intent.ACTION_SEND, null, Bundle()))
    }

    @Test
    fun viewUsesDataAndIgnoresStreamExtra() {
        val uri = Uri.parse("content://example/image/2")
        assertEquals(uri, extractGalleryIncomingUri(Intent.ACTION_VIEW, uri, null))
        assertNull(extractGalleryIncomingUri(Intent.ACTION_VIEW, null, uri))
    }

    @Test
    fun unrelatedActionsDoNotOpenExternalMedia() {
        assertNull(extractGalleryIncomingUri(Intent.ACTION_SEND_MULTIPLE, null, null))
        assertNull(extractGalleryIncomingUri(Intent.ACTION_MAIN, null, null))
    }
}
