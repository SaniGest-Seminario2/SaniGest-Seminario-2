package com.sanigest.billing.repository;

import com.sanigest.billing.enums.status.SimulatedResult;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Simulated DGII response that each company chose ({@code electronic_simulations}). If none is chosen, it accepts. */
@Repository
public class ElectronicSimulationRepository {

    private final JdbcTemplate jdbc;

    public ElectronicSimulationRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public SimulatedResult get(long companyId) {
        return jdbc.queryForList("SELECT result FROM electronic_simulations WHERE company_id = ?", String.class, companyId)
            .stream().findFirst().map(SimulatedResult::valueOf).orElse(SimulatedResult.ACCEPTED);
    }

    public void set(long companyId, SimulatedResult result) {
        jdbc.update("""
            INSERT INTO electronic_simulations (company_id, result) VALUES (?, ?)
            ON CONFLICT (company_id) DO UPDATE SET result = EXCLUDED.result""", companyId, result.name());
    }
}
