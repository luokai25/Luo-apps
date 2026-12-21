package com.luo.apps

import org.junit.Assert.assertThrows
import org.junit.Test

class LuoMailDraftPolicyTest {
    private fun draft(attachments: List<LuoMailAttachment> = emptyList()) = LuoMailDraft("draft-1", "kai@example.com", "Subject", "Body", 1L, attachments)
    private fun attachment(id: String = "12345678-1234-1234-1234-123456789abc", size: Long = 1L) = LuoMailAttachment(id, "file.bin", "application/octet-stream", size)

    @Test fun acceptsValidDraftAndAttachmentMetadata() { LuoMailDraftPolicy.validate(listOf(draft(listOf(attachment())))) }

    @Test fun rejectsOversizedFieldsAndNegativeTimestamps() {
        assertThrows(IllegalArgumentException::class.java) { LuoMailDraftPolicy.validate(listOf(draft().copy(body = "x".repeat(1_000_001)))) }
        assertThrows(IllegalArgumentException::class.java) { LuoMailDraftPolicy.validate(listOf(draft().copy(updatedAt = -1L))) }
    }

    @Test fun rejectsDuplicateAttachmentIdsAndTooManyAttachments() {
        assertThrows(IllegalArgumentException::class.java) { LuoMailDraftPolicy.validate(listOf(draft(listOf(attachment(), attachment())))) }
        val tooMany = (0 until 11).map { attachment("12345678-1234-1234-1234-" + it.toString().padStart(12, '0')) }
        assertThrows(IllegalArgumentException::class.java) { LuoMailDraftPolicy.validate(listOf(draft(tooMany))) }
    }

    @Test fun rejectsPerAttachmentAndAggregateSizeViolations() {
        assertThrows(IllegalArgumentException::class.java) { LuoMailDraftPolicy.validate(listOf(draft(listOf(attachment(size = LuoMailAttachmentStore.MAX_ATTACHMENT_BYTES + 1))))) }
        val large = listOf(attachment("12345678-1234-1234-1234-000000000001", 10L * 1024 * 1024), attachment("12345678-1234-1234-1234-000000000002", 10L * 1024 * 1024), attachment("12345678-1234-1234-1234-000000000003", 6L * 1024 * 1024))
        assertThrows(IllegalArgumentException::class.java) { LuoMailDraftPolicy.validate(listOf(draft(large))) }
    }

    @Test fun rejectsUnsafeMimeMetadataAndMalformedIdentifiers() {
        assertThrows(IllegalArgumentException::class.java) { LuoMailDraftPolicy.validate(listOf(draft(listOf(attachment(id = "../escape"))))) }
        assertThrows(IllegalArgumentException::class.java) { LuoMailDraftPolicy.validate(listOf(draft(listOf(attachment().copy(mimeType = "image/jpeg\nInjected: yes"))))) }
    }
}
