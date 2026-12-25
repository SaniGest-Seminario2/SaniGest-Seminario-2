package com.sanigest.billing.service;

import com.sanigest.billing.client.CompanyPermissionClient;
import com.sanigest.billing.config.BusinessCalendar;
import com.sanigest.billing.config.ElectronicInvoicing;
import com.sanigest.billing.dtos.FiscalSequences;
import com.sanigest.billing.enums.BillingPermission;
import com.sanigest.billing.enums.SimulatedResult;
import com.sanigest.billing.repository.ElectronicSimulation;
import com.sanigest.billing.repository.NcfSequence;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;
import com.sanigest.validation.ValidationErrors;

import java.time.LocalDate;

import org.springframework.stereotype.Service;

/** Rangos de comprobantes autorizados por la DGII y, en desarrollo, la respuesta de la DGII simulada. */
@Service
public class FiscalSequenceFacade {

    private final CompanyPermissionClient permissions;
    private final NcfSequence sequences;
    private final ElectronicSimulation simulation;
    private final ElectronicInvoicing electronic;
    private final BusinessCalendar calendar;

    public FiscalSequenceFacade(CompanyPermissionClient permissions, NcfSequence sequences,
            ElectronicSimulation simulation, ElectronicInvoicing electronic, BusinessCalendar calendar) {
        this.permissions = permissions;
        this.sequences = sequences;
        this.simulation = simulation;
        this.electronic = electronic;
        this.calendar = calendar;
    }

    public FiscalSequences get(long companyId, String authorization) {
        permissions.requirePermission(companyId, BillingPermission.COMPANY_SETTINGS_READ.name(), authorization);
        return view(companyId);
    }

    /** @param expiresOn {@code null} si el rango no vence */
    public FiscalSequences set(long companyId, String series, long from, long to, LocalDate expiresOn,
            String authorization) {
        permissions.requirePermission(companyId, BillingPermission.COMPANY_SETTINGS_UPDATE.name(), authorization);
        var errors = new ValidationErrors();
        if (!NcfSequence.SERIES.contains(series)) {
            errors.reject("series", "Valor no permitido. Valores: " + String.join(", ", NcfSequence.SERIES));
        } else {
            long max = NcfSequence.maxNumber(series);
            if (from < 1 || from > max) errors.reject("from", "Debe estar entre 1 y " + max);
            if (to < from || to > max) errors.reject("to", "Debe estar entre el primer número y " + max);
        }
        if (expiresOn != null && expiresOn.isBefore(calendar.today())) {
            errors.reject("expiresOn", "El rango ya está vencido");
        }
        if (errors.hasErrors()) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, errors.details());
        }
        sequences.setRange(companyId, series, from, to, expiresOn);
        return view(companyId);
    }

    public FiscalSequences simulate(long companyId, SimulatedResult result, String authorization) {
        permissions.requirePermission(companyId, BillingPermission.COMPANY_SETTINGS_UPDATE.name(), authorization);
        if (!electronic.simulated()) {
            throw new ServiceException(ErrorCode.NOT_FOUND, "La simulación no está disponible");
        }
        simulation.set(companyId, result);
        return view(companyId);
    }

    private FiscalSequences view(long companyId) {
        return new FiscalSequences(sequences.list(companyId), electronic.available(),
            electronic.simulated() ? simulation.get(companyId) : null);
    }
}
