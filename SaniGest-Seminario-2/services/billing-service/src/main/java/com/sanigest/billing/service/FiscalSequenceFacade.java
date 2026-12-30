package com.sanigest.billing.service;

import com.sanigest.billing.client.CompanyPermissionClient;
import com.sanigest.billing.client.CurrentUserResolver;
import com.sanigest.billing.client.InvoiceSenderClient;
import com.sanigest.billing.config.BusinessCalendar;
import com.sanigest.billing.config.ElectronicInvoicing;
import com.sanigest.billing.dtos.FiscalSequences;
import com.sanigest.billing.entity.VoidedRange;
import com.sanigest.billing.enums.BillingPermission;
import com.sanigest.billing.enums.SimulatedResult;
import com.sanigest.billing.enums.VoidType;
import com.sanigest.billing.repository.ElectronicSimulation;
import com.sanigest.billing.repository.NcfSequence;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;
import com.sanigest.validation.ValidationErrors;

import java.time.LocalDate;
import java.util.UUID;

import org.springframework.stereotype.Service;

/** Receipt ranges authorized by the DGII and, in development, the simulated DGII's response. */
@Service
public class FiscalSequenceFacade {

    private final CompanyPermissionClient permissions;
    private final NcfSequence sequences;
    private final ElectronicSimulation simulation;
    private final ElectronicInvoicing electronic;
    private final BusinessCalendar calendar;
    private final CurrentUserResolver currentUser;
    private final InvoiceSenderClient senders;
    private final VoidedRangeService voids;

    public FiscalSequenceFacade(CompanyPermissionClient permissions, NcfSequence sequences,
            ElectronicSimulation simulation, ElectronicInvoicing electronic, BusinessCalendar calendar,
            CurrentUserResolver currentUser, InvoiceSenderClient senders, VoidedRangeService voids) {
        this.permissions = permissions;
        this.sequences = sequences;
        this.simulation = simulation;
        this.electronic = electronic;
        this.calendar = calendar;
        this.currentUser = currentUser;
        this.senders = senders;
        this.voids = voids;
    }

    public FiscalSequences get(long companyId, String authorization) {
        permissions.requirePermission(companyId, BillingPermission.COMPANY_SETTINGS_READ.name(), authorization);
        return view(companyId);
    }

    /** @param expiresOn {@code null} if the range does not expire */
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

    /**
     * Voids unused numbers. It cannot be undone; those of an electronic series are reported to the DGII in the
     * background.
     *
     * @param type code of {@link VoidType}, only in a traditional series: the company reports them in the 608
     */
    public FiscalSequences voidRange(long companyId, String series, long from, long to, String reason,
            String type, String authorization) {
        var actor = currentUser.resolve(authorization);
        permissions.requirePermission(companyId, BillingPermission.COMPANY_SETTINGS_UPDATE.name(), authorization);
        var errors = new ValidationErrors();
        String text = reason.strip();
        if (!NcfSequence.SERIES.contains(series)) {
            errors.reject("series", "Valor no permitido. Valores: " + String.join(", ", NcfSequence.SERIES));
        }
        if (from < 1) errors.reject("from", "Debe ser mayor que 0");
        if (to < from) errors.reject("to", "Debe ser mayor o igual que el primer número");
        if (text.isEmpty()) errors.reject("reason", "Es obligatorio");
        if (text.length() > VoidedRange.MAX_REASON) {
            errors.reject("reason", "Debe tener como máximo " + VoidedRange.MAX_REASON + " caracteres");
        }
        boolean electronicSeries = series.startsWith("E");
        var voidType = VoidType.of(type).orElse(null);
        if (electronicSeries && !type.isEmpty()) {
            errors.reject("dgiiType", "Solo se indica en una serie tradicional");
        } else if (!electronicSeries && voidType == null) {
            errors.reject("dgiiType", type.isEmpty() ? "Es obligatorio" : "Valor no permitido. Valores: " + VoidType.codes());
        }
        if (electronicSeries && !electronic.available()) {
            errors.reject("series", "La facturación electrónica no está disponible");
        }
        if (errors.hasErrors()) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, errors.details());
        }
        String issuer = electronicSeries ? senders.get(companyId, authorization).taxId() : null;
        voids.create(companyId, series, from, to, text, voidType, issuer, actor.userId(),
            actor.displayName() == null ? ReceivableFacade.UNKNOWN_AUTHOR : actor.displayName());
        return view(companyId);
    }

    /** Reports a rejected voiding to the DGII again. */
    public FiscalSequences resendVoid(long companyId, UUID id, String authorization) {
        permissions.requirePermission(companyId, BillingPermission.COMPANY_SETTINGS_UPDATE.name(), authorization);
        voids.resend(companyId, id);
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
            electronic.simulated() ? simulation.get(companyId) : null, voids.list(companyId));
    }
}
