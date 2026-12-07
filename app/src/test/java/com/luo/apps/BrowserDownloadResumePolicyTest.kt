package com.luo.apps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowserDownloadResumePolicyTest {
    private val etag = BrowserDownloadValidator(etag = "\"release-7\"")

    @Test fun acceptsOnlyExactValidatedPartialRange() {
        assertEquals(
            BrowserResumeDecision.Continue(100, 1000, 900),
            BrowserDownloadResumePolicy.evaluate(100, 206, "bytes 100-999/1000", 900, etag, "\"release-7\"", null)
        )
    }

    @Test fun rejectsWrongOffsetAndMalformedOrImpossibleRanges() {
        assertTrue(BrowserDownloadResumePolicy.evaluate(100, 206, "bytes 99-999/1000", 901, etag, "\"release-7\"", null) is BrowserResumeDecision.Restart)
        assertTrue(BrowserDownloadResumePolicy.evaluate(100, 206, "bytes 100-999/*", null, etag, "\"release-7\"", null) is BrowserResumeDecision.Restart)
        assertTrue(BrowserDownloadResumePolicy.evaluate(100, 206, "bytes 100-100/100", 1, etag, "\"release-7\"", null) is BrowserResumeDecision.Restart)
    }

    @Test fun restartsWhenServerIgnoresRangeOrRepresentationChanges() {
        assertTrue(BrowserDownloadResumePolicy.evaluate(100, 200, null, 1000, etag, "\"release-7\"", null) is BrowserResumeDecision.Restart)
        assertTrue(BrowserDownloadResumePolicy.evaluate(100, 206, "bytes 100-999/1000", 900, etag, "\"release-8\"", null) is BrowserResumeDecision.Restart)
        assertTrue(BrowserDownloadResumePolicy.evaluate(100, 416, null, null, etag, null, null) is BrowserResumeDecision.Restart)
    }

    @Test fun doesNotResumeWithoutAUsableValidator() {
        assertEquals(null, BrowserDownloadResumePolicy.validator("W/\"weak\"", null))
        assertEquals(null, BrowserDownloadResumePolicy.validator(null, ""))
        assertTrue(BrowserDownloadResumePolicy.evaluate(100, 206, "bytes 100-999/1000", 900, BrowserDownloadValidator(), null, null) is BrowserResumeDecision.Restart)
    }

    @Test fun weakEtagsCannotBeUsedAsIfRangeValidators() {
        val validator = BrowserDownloadResumePolicy.validator("W/\"weak\"", "Wed, 21 Oct 2015 07:28:00 GMT")
        assertEquals("Wed, 21 Oct 2015 07:28:00 GMT", validator?.ifRangeValue())
        assertTrue(BrowserDownloadResumePolicy.canKeepPartial(500, validator))
        assertFalse(BrowserDownloadResumePolicy.canKeepPartial(0, validator))
    }
}
