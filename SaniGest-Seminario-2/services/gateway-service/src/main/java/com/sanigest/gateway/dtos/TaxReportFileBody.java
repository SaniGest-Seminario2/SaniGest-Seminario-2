package com.sanigest.gateway.dtos;

/** El TXT de un reporte fiscal de ventas. */
public record TaxReportFileBody(String fileName, String content, int records) {

    /** Sin documentos fiscales. */
    @Override
    public String toString() {
        return "TaxReportFileBody[records=" + records + "]";
    }
}
