package com.sanigest.gateway.dtos.common;

/** Outstanding balance by days overdue, of all the rows (not only the page). */
public record AgingTotalsBody(
    String outstanding,
    String overdue,
    String current,
    String d1_30,
    String d31_60,
    String d61_90,
    String d90Plus
) {}
