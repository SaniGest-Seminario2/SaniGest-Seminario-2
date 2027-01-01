package com.sanigest.catalog.inventory.utils.time;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;

/** The date of an instant for the company, which is not that of the server. */
public final class BusinessDay {

    /** SaniGest is only for Dominican companies for now: the same zone as the documents. */
    private static final ZoneId ZONE = ZoneId.of("America/Santo_Domingo");

    private BusinessDay() {}

    public static LocalDate of(Instant instant) {
        return LocalDate.ofInstant(instant, ZONE);
    }
}
