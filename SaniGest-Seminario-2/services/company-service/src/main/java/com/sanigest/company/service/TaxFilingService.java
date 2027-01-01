package com.sanigest.company.service;

import com.sanigest.company.dtos.view.TaxFilings;
import com.sanigest.company.enums.action.AuditAction;
import com.sanigest.company.enums.permission.CompanyPermission;
import com.sanigest.company.enums.type.TaxForm;
import com.sanigest.company.exceptions.TaxFilingErrors;
import com.sanigest.company.repository.CompanyRepository;
import com.sanigest.company.repository.TaxFilingRepository;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;

import java.time.Clock;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Which of each month's returns were already filed with the DGII (docs/tax-filings.md). It is a note made by the company
 * or its
 * accountant: SaniGest neither sends anything nor checks it with the DGII, and it does not block changes (the month close
 * does that).
 */
@Service
public class TaxFilingService {

    static final int EVENTS = 24;
    private static final ZoneId ZONE = ZoneId.of("America/Santo_Domingo");

    private final TaxFilingRepository filings;
    private final CompanyRepository companies;
    private final CompanyAuthorizationService authorization;
    private final AuditService audit;
    private final Clock clock;

    public TaxFilingService(TaxFilingRepository filings, CompanyRepository companies,
            CompanyAuthorizationService authorization, AuditService audit, Clock clock) {
        this.filings = filings;
        this.companies = companies;
        this.authorization = authorization;
        this.audit = audit;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public TaxFilings get(Long companyId, UUID actorId, YearMonth month) {
        authorization.requirePermission(companyId, actorId, CompanyPermission.REPORTS_READ);
        authorization.requirePermission(companyId, actorId, CompanyPermission.DGII_MODULES);
        return getFilings(companyId, month);
    }

    @Transactional
    public TaxFilings mark(Long companyId, UUID actorId, YearMonth month, TaxForm form, LocalDate filedOn) {
        boolean filed = lock(companyId, actorId, month, form);
        var today = LocalDate.ofInstant(clock.instant(), ZONE);
        if (!month.isBefore(YearMonth.from(today))) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, TaxFilingErrors.NOT_FINISHED);
        }
        if (!filedOn.isAfter(month.atEndOfMonth()) || filedOn.isAfter(today)) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, TaxFilingErrors.BAD_DATE);
        }
        if (filed) throw new ServiceException(ErrorCode.ALREADY_EXISTS, TaxFilingErrors.ALREADY_FILED);
        return record(companyId, actorId, month, form, filedOn);
    }

    @Transactional
    public TaxFilings undo(Long companyId, UUID actorId, YearMonth month, TaxForm form) {
        if (!lock(companyId, actorId, month, form)) throw new ServiceException(ErrorCode.ALREADY_EXISTS, TaxFilingErrors.NOT_FILED);
        return record(companyId, actorId, month, form, null);
    }

    /** Authorizes and locks the company: two people do not mark the same thing at once. {@code true} if it is already filed. */
    private boolean lock(Long companyId, UUID actorId, YearMonth month, TaxForm form) {
        authorization.requirePermissionLocked(companyId, actorId, CompanyPermission.REPORTS_EXPORT);
        authorization.requirePermissionLocked(companyId, actorId, CompanyPermission.DGII_MODULES);
        companies.findByIdForUpdate(companyId);
        return filings.findCurrent(companyId, month).stream().anyMatch(event -> event.form() == form);
    }

    private TaxFilings record(Long companyId, UUID actorId, YearMonth month, TaxForm form, LocalDate filedOn) {
        filings.add(companyId, month,
            new TaxFilings.Event(form, filedOn, actorId, null, clock.instant().truncatedTo(ChronoUnit.MICROS)));
        audit.record(filedOn != null ? AuditAction.TAX_FILED : AuditAction.TAX_FILING_UNDONE, actorId, companyId, null,
            "MONTH", month, "form=" + form.code() + (filedOn != null ? ",filedOn=" + filedOn : ""));
        return getFilings(companyId, month);
    }

    private TaxFilings getFilings(Long companyId, YearMonth month) {
        return new TaxFilings(companyId, month, filings.findCurrent(companyId, month),
            filings.findLatest(companyId, month, EVENTS));
    }
}
