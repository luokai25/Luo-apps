package com.luo.apps

/**
 * Validates a complete draft snapshot before serialization so save cannot
 * persist data that the loader would reject on the next launch.
 */
internal object LuoMailDraftPolicy {
    fun validate(drafts: List<LuoMailDraft>) {
        drafts.forEach { draft ->
            require(draft.id.isNotBlank() && draft.id.length <= 128) { "Invalid draft identifier" }
            require(draft.recipient.length <= 4096) { "Draft recipient is too long" }
            require(draft.subject.length <= 16_384) { "Draft subject is too long" }
            require(draft.body.length <= 1_000_000) { "Draft body is too long" }
            require(draft.updatedAt >= 0L) { "Invalid draft timestamp" }
            val attachments = draft.attachments
            require(attachments.size <= LuoMailAttachmentStore.MAX_ATTACHMENTS_PER_DRAFT) { "Draft has too many attachments" }
            require(attachments.map { it.id }.toSet().size == attachments.size) { "Draft contains duplicate attachments" }
            var totalBytes = 0L
            attachments.forEach { attachment ->
                require(attachment.id.matches(Regex("[0-9a-fA-F-]{36}"))) { "Invalid attachment identifier" }
                require(attachment.fileName.isNotBlank() && attachment.fileName.length <= 255) { "Invalid attachment filename" }
                require(attachment.mimeType.isNotBlank() && attachment.mimeType.length <= 255 && attachment.mimeType.none { it.isISOControl() }) { "Invalid attachment MIME type" }
                require(attachment.sizeBytes in 1L..LuoMailAttachmentStore.MAX_ATTACHMENT_BYTES) { "Invalid attachment size" }
                if (totalBytes > LuoMailAttachmentStore.MAX_TOTAL_BYTES_PER_DRAFT - attachment.sizeBytes) {
                    throw IllegalArgumentException("Draft attachment limits were exceeded")
                }
                totalBytes += attachment.sizeBytes
            }
        }
    }
}
