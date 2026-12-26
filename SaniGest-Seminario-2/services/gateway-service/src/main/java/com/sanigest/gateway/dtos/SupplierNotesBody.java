package com.sanigest.gateway.dtos;

import java.util.List;

/** Notas de un registro, de la primera a la última, y lo recibido que aún se puede devolver al proveedor. */
public record SupplierNotesBody(String purchaseId, long purchaseVersion, List<SupplierNoteBody> notes,
        List<ReceptionBody.Line> returnable) {}
