package com.sanigest.company.service;

import com.sanigest.company.dtos.TaxFilings;
import com.sanigest.company.enums.AuditAction;
import com.sanigest.company.enums.CompanyPermission;
import com.sanigest.company.enums.TaxForm;
import com.sanigest.company.repository.CompanyRepository;
import com.sanigest.company.repository.TaxFilingRepository;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;

import java.time.Clock;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Qué declaraciones de cada mes ya se presentaron a la DGII (docs/tax-filings.md). Es una anotación de la empresa o de su
 * contador: SaniGest no envía nada ni lo comprueba con la DGII, y no bloquea cambios (eso lo hace el cierre de mes).
 */
@Service
public class TaxFilingService {

    static final String NOT_FINISHED = "month: Solo se declara un mes ya terminado";
    static final String BAD_DATE = "filedOn: Debe ser posterior al mes declarado y no puede ser futura";
    static final String ALREADY_FILED = "Ya está marcado como presentado";
    static final String NOT_FILED = "No está marcado como presentado";
    static final int EVENTS = 24;
    private static final ZoneId ZONE = ZoneId.of("America/Santo_Domingo");

    private final TaxFilingRepository filings;
    private final CompanyRepository companies;
    private final CompanyAuthorizationService authorization;
    private final AuditTrail audit;
    private final Clock clock;

    public TaxFilingService(TaxFilingRepository filings, CompanyRepository companies,
            CompanyAuthorizationService authorization, AuditTrail audit, Clock clock) {
        this.filings = filings;
        this.companies = companies;
        this.authorization = authorization;
        this.audit = audit;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public TaxFilings get(Long companyId, UUID actorId, YearMonth month) {
        authorization.requirePermission(companyId, actorId, CompanyPermission.REPORTS_READ);
        return view(companyId, month);
    }

    @Transactional
    public TaxFilings mark(Long companyId, UUID actorId, YearMonth month, TaxForm form, LocalDate filedOn) {
        boolean filed = lock(companyId, actorId, month, form);
        var today = LocalDate.ofInstant(clock.instant(), ZONE);
        if (!month.isBefore(YearMonth.from(today))) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, NOT_FINISHED);
        }
        if (!filedOn.isAfter(month.atEndOfMonth()) || filedOn.isAfter(today)) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, BAD_DATE);
        }
        if (filed) throw new ServiceException(ErrorCode.ALREADY_EXISTS, ALREADY_FILED);
        return record(companyId, actorId, month, form, filedOn);
    }

    @Transactional
    public TaxFilings undo(Long companyId, UUID actorId, YearMonth month, TaxForm form) {
        if (!lock(companyId, actorId, month, form)) throw new ServiceException(ErrorCode.ALREADY_EXISTS, NOT_FILED);
        return record(companyId, actorId, month, form, null);
    }

    /** Autoriza y bloquea la empresa: dos personas no marcan lo mismo a la vez. {@code true} si ya está presentado. */
    private boolean lock(Long companyId, UUID actorId, YearMonth month, TaxForm form) {
        authorization.requirePermissionLocked(companyId, actorId, CompanyPermission.REPORTS_EXPORT);
        companies.findByIdForUpdate(companyId);
        return filings.current(companyId, month).stream().anyMatch(f -> f.form() == form);
    }

    private TaxFilings record(Long companyId, UUID actorId, YearMonth month, TaxForm form, LocalDate filedOn) {
        filings.add(companyId, month,
            new TaxFilings.Event(form, filedOn, actorId, null, clock.instant().truncatedTo(ChronoUnit.MICROS)));
        audit.record(filedOn != null ? AuditAction.TAX_FILED : AuditAction.TAX_FILING_UNDONE, actorId, companyId, null,
            "MONTH", month, "form=" + form.code() + (filedOn != null ? ",filedOn=" + filedOn : ""));
        return view(companyId, month);
    }

    private TaxFilings view(Long companyId, YearMonth month) {
        return new TaxFilings(companyId, month, filings.current(companyId, month), filings.latest(companyId, month, EVENTS));
    }
}
