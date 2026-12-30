package com.sanigest.purchasing.dtos;

import com.sanigest.purchasing.enums.SupplierSort;
import com.sanigest.purchasing.enums.SupplierStatus;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

/**
 * Query of the list. Empty {@code text} ⇒ without a search; {@code status} {@code null} ⇒ all. The text may be a
 * phone number or a document: {@code toString()} does not include it.
 */
public record SupplierQuery(
    @Positive(message = "Debe ser un identificador positivo")
    long companyId,

    @Min(value = 0, message = "Debe ser mayor o igual que 0")
    int page,

    @Min(value = 1, message = "Debe estar entre 1 y " + SupplierQuery.MAX_SIZE)
    @Max(value = MAX_SIZE, message = "Debe estar entre 1 y " + SupplierQuery.MAX_SIZE)
    int size,

    @NotNull
    @Size(max = MAX_TEXT, message = "No debe superar " + SupplierQuery.MAX_TEXT + " caracteres")
    String text,

    SupplierStatus status,

    @NotNull
    SupplierSort sort
) {
    public static final int DEFAULT_SIZE = 20;
    public static final int MAX_SIZE = 100;
    public static final int MAX_TEXT = 100;

    @Override
    public String toString() {
        return "SupplierQuery[companyId=" + companyId + ", page=" + page + ", size=" + size + ", status=" + status
            + ", sort=" + sort + "]";
    }
}
