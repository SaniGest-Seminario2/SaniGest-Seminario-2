package com.sanigest.gateway.dtos;

import java.util.List;

/**
 * A month's 608 ({@code /companies/{companyId}/reports/608}). {@code records} are the file's lines: one per number with
 * {@code dgiiType}.
 */
public record Report608Body(String month, String taxId, List<Range> ranges, long records) {

    /** @param dgiiType {@code null} in those from before it was requested: they do not go in the file */
    public record Range(String id, String series, long from, long to, String voidedOn, String dgiiType, String reason) {}
}
