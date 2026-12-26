package com.sanigest.purchasing.enums;

/** Nota que un proveedor emite sobre una factura suya, con los comprobantes de la DGII que le corresponden. */
public enum SupplierNoteKind {

    /** Baja lo que se debe o devuelve dinero: B04 o E34. */
    CREDIT("B04", "E34"),
    /** Sube el importe de la factura: B03 o E33. */
    DEBIT("B03", "E33");

    private final String paper;
    private final String electronic;

    SupplierNoteKind(String paper, String electronic) {
        this.paper = paper;
        this.electronic = electronic;
    }

    public boolean matches(String ncf) {
        return ncf.startsWith(paper) || ncf.startsWith(electronic);
    }

    public String series() {
        return paper + " o " + electronic;
    }
}
