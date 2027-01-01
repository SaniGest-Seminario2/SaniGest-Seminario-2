package com.sanigest.billing.utils.facade;

import com.sanigest.authorization.client.CompanyPermissionClient;
import com.sanigest.authorization.client.CurrentUserResolver;
import com.sanigest.billing.client.InvoiceSenderClient;
import com.sanigest.billing.client.provider.ElectronicInvoicing;
import com.sanigest.billing.dtos.view.FiscalSequences;
import com.sanigest.billing.entity.VoidedRange;
import com.sanigest.billing.enums.permission.BillingPermission;
import com.sanigest.billing.enums.status.SimulatedResult;
import com.sanigest.billing.enums.type.VoidType;
import com.sanigest.billing.repository.ElectronicSimulationRepository;
import com.sanigest.billing.repository.sequence.NcfSequence;
import com.sanigest.billing.service.VoidedRangeService;
import com.sanigest.billing.utils.time.BusinessCalendar;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.validation.ValidationErrors;

import java.time.LocalDate;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Service;

/** Receipt ranges authorized by the DGII and, in development, the simulated DGII's response. */
@Service
public class FiscalSequenceFacade {

    private final CompanyPermissionClient permissions;
    private final NcfSequence sequences;
    private final ElectronicSimulationRepository simulation;
    private final ElectronicInvoicing electronic;
    private final BusinessCalendar calendar;
    private final CurrentUserResolver currentUser;
    private final InvoiceSenderClient senders;
    private final VoidedRangeService voids;

    public FiscalSequenceFacade(CompanyPermissionClient permissions, NcfSequence sequences,
            ElectronicSimulationRepository simulation, ElectronicInvoicing electronic, BusinessCalendar calendar,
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
        require(companyId, BillingPermission.COMPANY_SETTINGS_READ, authorization);
        return buildSequences(companyId);
    }

    /** @param expiresOn {@code null} if the range does not expire */
    public FiscalSequences set(long companyId, String series, long from, long to, LocalDate expiresOn,
            String authorization) {
        require(companyId, BillingPermission.COMPANY_SETTINGS_UPDATE, authorization);
        var errors = new ValidationErrors();
        if (!NcfSequence.SERIES.contains(series)) {
            errors.reject("series", "valueNotAllowedList(values=" + String.join(", ", NcfSequence.SERIES) + ")");
        } else {
            long max = NcfSequence.maxNumber(series);
            if (from < 1 || from > max) errors.reject("from", "between(min=1|max=" + max + ")");
            if (to < from || to > max) errors.reject("to", "rangeEndBetween(max=" + max + ")");
        }
        if (expiresOn != null && expiresOn.isBefore(calendar.today())) {
            errors.reject("expiresOn", "rangeExpired");
        }
        if (errors.hasErrors()) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, errors.details());
        }
        sequences.setRange(companyId, series, from, to, expiresOn);
        return buildSequences(companyId);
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
        require(companyId, BillingPermission.COMPANY_SETTINGS_UPDATE, authorization);
        var errors = new ValidationErrors();
        String text = reason.strip();
        if (!NcfSequence.SERIES.contains(series)) {
            errors.reject("series", "valueNotAllowedList(values=" + String.join(", ", NcfSequence.SERIES) + ")");
        }
        if (from < 1) errors.reject("from", "greaterThan(min=0)");
        if (to < from) errors.reject("to", "rangeEndBeforeStart");
        if (text.isEmpty()) errors.reject("reason", "required");
        if (text.length() > VoidedRange.MAX_REASON) {
            errors.reject("reason", "maxCharacters(max=" + VoidedRange.MAX_REASON + ")");
        }
        boolean electronicSeries = series.startsWith("E");
        var voidType = VoidType.of(type).orElse(null);
        if (electronicSeries && !type.isEmpty()) {
            errors.reject("dgiiType", "onlyTraditionalSeries");
        } else if (!electronicSeries && voidType == null) {
            errors.reject("dgiiType", type.isEmpty() ? "required" : "valueNotAllowedList(values=" + VoidType.codes() + ")");
        }
        if (electronicSeries && !electronic.available()) {
            errors.reject("series", "electronicUnavailable");
        }
        if (errors.hasErrors()) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, errors.details());
        }
        String issuer = electronicSeries ? senders.get(companyId, authorization).taxId() : null;
        voids.create(companyId, series, from, to, text, voidType, issuer, actor.userId(),
            actor.displayName());
        return buildSequences(companyId);
    }

    /** Reports a rejected voiding to the DGII again. */
    public FiscalSequences resendVoid(long companyId, UUID id, String authorization) {
        require(companyId, BillingPermission.COMPANY_SETTINGS_UPDATE, authorization);
        voids.resend(companyId, id);
        return buildSequences(companyId);
    }

    public FiscalSequences simulate(long companyId, SimulatedResult result, String authorization) {
        require(companyId, BillingPermission.COMPANY_SETTINGS_UPDATE, authorization);
        if (!electronic.simulated()) {
            throw new ServiceException(ErrorCode.NOT_FOUND, "The simulation is not available");
        }
        simulation.set(companyId, result);
        return buildSequences(companyId);
    }

    private void require(long companyId, BillingPermission permission, String authorization) {
        var required = Set.of(BillingPermission.DGII_MODULES.name(), permission.name());
        var granted = permissions.grantedPermissions(companyId, required, authorization);
        required.forEach(name -> CompanyPermissionClient.require(granted, name));
    }

    private FiscalSequences buildSequences(long companyId) {
        return new FiscalSequences(sequences.list(companyId), electronic.available(),
            electronic.simulated() ? simulation.get(companyId) : null, voids.list(companyId));
    }
}
