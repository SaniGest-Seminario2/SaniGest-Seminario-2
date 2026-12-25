package com.sanigest.billing.dtos;

import java.util.UUID;

/** Archivo de soporte de un movimiento manual, ya validado por {@code SupportPolicy}. */
public record AttachSupportCommand(long companyId, UUID movementId, String fileName, String contentType, byte[] content) {

    /** Sin el nombre del archivo ni su contenido. */
    @Override
    public String toString() {
        return "AttachSupportCommand[companyId=" + companyId + ", movementId=" + movementId + "]";
    }
}
