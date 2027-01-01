package com.sanigest.gateway.dtos.purchase;

import java.util.List;

/** A record's notes, from first to last, and what was received that can still be returned to the supplier. */
public record SupplierNotesBody(String purchaseId, long purchaseVersion, List<SupplierNoteBody> notes,
        List<ReceptionBody.Line> returnable) {}
