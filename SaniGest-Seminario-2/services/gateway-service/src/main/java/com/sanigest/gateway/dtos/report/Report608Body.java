package com.sanigest.gateway.dtos.report;

import com.sanigest.gateway.openapi.AllowedValues;

import java.util.List;

import org.jspecify.annotations.Nullable;

/**
 * A month's 608 ({@code /companies/{companyId}/reports/608}). {@code records} are the file's lines: one per number with
 * {@code dgiiType}.
 */
public record Report608Body(String month, @Nullable String taxId, List<Range> ranges, long records) {

    /** @param dgiiType {@code null} in those from before it was requested: they do not go in the file */
    public record Range(
        String id,
        @AllowedValues({"B01", "B02", "B04", "B14", "B15", "E31", "E32", "E34", "E44", "E45"}) String series,
        long from,
        long to,
        String voidedOn,
        @AllowedValues({"01", "02", "03", "08", "09", "10"}) @Nullable String dgiiType,
        String reason
    ) {}
}
