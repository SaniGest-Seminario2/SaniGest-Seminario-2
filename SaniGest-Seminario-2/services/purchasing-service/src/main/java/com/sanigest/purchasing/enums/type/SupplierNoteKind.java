package com.sanigest.purchasing.enums.type;

/** Note a supplier issues on one of their invoices, with the DGII receipts that correspond to it. */
public enum SupplierNoteKind {

    /** It lowers what is owed or returns money: B04 or E34. */
    CREDIT("B04", "E34"),
    /** It raises the invoice's amount: B03 or E33. */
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
