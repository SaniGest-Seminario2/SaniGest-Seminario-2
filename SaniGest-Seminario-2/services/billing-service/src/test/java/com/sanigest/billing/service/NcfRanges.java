package com.sanigest.billing.service;

import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Loads the range of the traditional series in the tests' companies: without it nothing is issued. No number is voided,
 * not even by another class that ran before on the same database.
 */
final class NcfRanges {

    private NcfRanges() {}

    static void load(JdbcTemplate jdbc) {
        jdbc.update("DELETE FROM ncf_voids");
        jdbc.update("""
            INSERT INTO ncf_sequences (company_id, series, last_value, range_end)
            SELECT company, series, 0, 99999999
            FROM generate_series(1, 100) company, unnest(ARRAY['B01', 'B02', 'B04', 'B14', 'B15']) series""");
    }
}
