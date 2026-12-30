package com.sanigest.company.enums;

/** Monthly DGII forms and returns that SaniGest prepares. They are persisted by {@link #code()}. */
public enum TaxForm {
    F606("606"),
    F607("607"),
    F608("608"),
    IT1("IT1");

    private final String code;

    TaxForm(String code) {
        this.code = code;
    }

    public String code() {
        return code;
    }

    /** @throws IllegalArgumentException if it is none of them */
    public static TaxForm ofCode(String code) {
        for (var form : values()) {
            if (form.code.equals(code)) return form;
        }
        throw new IllegalArgumentException("Formato desconocido");
    }
}
