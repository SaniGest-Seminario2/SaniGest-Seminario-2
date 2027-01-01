package com.sanigest.billing.dtos.command;

import java.util.UUID;

/** Supporting file of a manual movement, already validated by {@code SupportPolicy}. */
public record AttachSupportCommand(long companyId, UUID movementId, String fileName, String contentType, byte[] content) {

    /** Without the file's name or content. */
    @Override
    public String toString() {
        return "AttachSupportCommand[companyId=" + companyId + ", movementId=" + movementId + "]";
    }
}
