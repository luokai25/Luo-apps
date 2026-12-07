package com.luo.apps

/**
 * Strict HTTP range-resume validation. A partial file is reusable only when it was
 * created for the same representation and the server confirms the exact byte offset.
 */
internal data class BrowserDownloadValidator(
    val etag: String? = null,
    val lastModified: String? = null
) {
    fun ifRangeValue(): String? = etag?.takeIf { it.isNotBlank() && !it.startsWith("W/", true) }
        ?: lastModified?.takeIf { it.isNotBlank() }
}

internal sealed interface BrowserResumeDecision {
    data class Continue(val offset: Long, val totalBytes: Long, val responseBytes: Long) : BrowserResumeDecision
    data class Restart(val reason: String) : BrowserResumeDecision
    data class Reject(val reason: String) : BrowserResumeDecision
}

internal object BrowserDownloadResumePolicy {
    private val CONTENT_RANGE_PATTERN = Regex("^bytes\\s+(\\d+)-(\\d+)/(\\d+)$", RegexOption.IGNORE_CASE)

    fun validator(etag: String?, lastModified: String?): BrowserDownloadValidator? {
        val strongEtag = etag?.trim()?.takeIf {
            it.isNotEmpty() && it.length <= 512 && !it.startsWith("W/", true) && !it.contains('\r') && !it.contains('\n')
        }
        val modified = lastModified?.trim()?.takeIf {
            it.isNotEmpty() && it.length <= 128 && !it.contains('\r') && !it.contains('\n')
        }
        return BrowserDownloadValidator(strongEtag, modified).takeIf { it.ifRangeValue() != null }
    }

    fun evaluate(
        requestedOffset: Long,
        statusCode: Int,
        contentRangeHeader: String?,
        contentLength: Long?,
        savedValidator: BrowserDownloadValidator,
        responseEtag: String?,
        responseLastModified: String?
    ): BrowserResumeDecision {
        if (requestedOffset <= 0L) return BrowserResumeDecision.Reject("A resume offset must be positive.")
        val ifRange = savedValidator.ifRangeValue()
            ?: return BrowserResumeDecision.Restart("The partial file has no safe representation validator.")
        if (statusCode == 200) return BrowserResumeDecision.Restart("The server ignored the range request; restart from zero.")
        if (statusCode == 416) return BrowserResumeDecision.Restart("The saved byte range is no longer available.")
        if (statusCode != 206) return BrowserResumeDecision.Reject("The server did not return partial content.")
        val match = contentRangeHeader?.let(CONTENT_RANGE_PATTERN::matchEntire)
            ?: return BrowserResumeDecision.Restart("The server returned an invalid Content-Range.")
        val start = match.groupValues[1].toLongOrNull()
            ?: return BrowserResumeDecision.Restart("The server returned an invalid range start.")
        val end = match.groupValues[2].toLongOrNull()
            ?: return BrowserResumeDecision.Restart("The server returned an invalid range end.")
        val total = match.groupValues[3].toLongOrNull()
            ?: return BrowserResumeDecision.Restart("The server returned an invalid representation size.")
        if (start != requestedOffset || end < start || total <= end) {
            return BrowserResumeDecision.Restart("The returned byte range does not match the saved partial file.")
        }
        val expectedBytes = end - start + 1L
        if (contentLength != null && contentLength != expectedBytes) {
            return BrowserResumeDecision.Restart("The response length does not match Content-Range.")
        }
        val validatorChanged = if (!savedValidator.etag.isNullOrBlank()) {
            !responseEtag.isNullOrBlank() && responseEtag.trim() != savedValidator.etag.trim()
        } else {
            !responseLastModified.isNullOrBlank() &&
                responseLastModified.trim() != savedValidator.lastModified?.trim()
        }
        if (validatorChanged) {
            return BrowserResumeDecision.Restart("The remote file changed since the partial download.")
        }
        // If the server omits the validator on a 206, the original If-Range condition
        // still gates the response. Callers must persist the original validator.
        return BrowserResumeDecision.Continue(requestedOffset, total, expectedBytes)
    }

    fun canKeepPartial(bytes: Long, validator: BrowserDownloadValidator?): Boolean =
        bytes > 0L && validator?.ifRangeValue() != null
}
