package com.sanigest.gateway.dtos;

/** The TXT of a sales tax report. */
public record TaxReportFileBody(String fileName, String content, int records) {

    /** No fiscal documents. */
    @Override
    public String toString() {
        return "TaxReportFileBody[records=" + records + "]";
    }
}
