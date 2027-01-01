package com.sanigest.company.service;

import com.sanigest.company.dtos.view.MonthClosing;
import com.sanigest.company.enums.action.AuditAction;
import com.sanigest.company.enums.permission.CompanyPermission;
import com.sanigest.company.exceptions.MonthClosingErrors;
import com.sanigest.company.repository.CompanyRepository;
import com.sanigest.company.repository.MonthClosingRepository;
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
 * Month close (docs/month-close.md). The books are closed through a date: closing a month also closes the
 * earlier ones, and reopening it reopens the later ones. Billing and Purchasing Service get that date in
 * {@code CheckPermissions} and reject whatever falls on it or before.
 */
@Service
public class MonthClosingService {

    static final int EVENTS = 24;
    /** The same zone as the invoice and purchase dates. */
    private static final ZoneId ZONE = ZoneId.of("America/Santo_Domingo");

    private final MonthClosingRepository closings;
    private final CompanyRepository companies;
    private final CompanyAuthorizationService authorization;
    private final AuditService audit;
    private final Clock clock;

    public MonthClosingService(MonthClosingRepository closings, CompanyRepository companies,
            CompanyAuthorizationService authorization, AuditService audit, Clock clock) {
        this.closings = closings;
        this.companies = companies;
        this.authorization = authorization;
        this.audit = audit;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public MonthClosing get(Long companyId, UUID actorId) {
        authorization.requirePermission(companyId, actorId, CompanyPermission.FINANCE_READ);
        return getClosing(companyId);
    }

    @Transactional
    public MonthClosing close(Long companyId, UUID actorId, YearMonth month) {
        var closedThrough = lock(companyId, actorId, CompanyPermission.MONTHS_CLOSE);
        if (month.isAfter(lastFinishedMonth())) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, MonthClosingErrors.NOT_FINISHED);
        }
        if (closedThrough != null && !month.atEndOfMonth()
            .isAfter(closedThrough)) throw versionConflict(MonthClosingErrors.ALREADY_CLOSED);
        return record(companyId, actorId, month, null, month.atEndOfMonth());
    }

    /** @param reason required, already validated */
    @Transactional
    public MonthClosing reopen(Long companyId, UUID actorId, YearMonth month, String reason) {
        var closedThrough = lock(companyId, actorId, CompanyPermission.MONTHS_REOPEN);
        if (closedThrough == null || month.atEndOfMonth()
            .isAfter(closedThrough)) throw versionConflict(MonthClosingErrors.NOT_CLOSED);
        return record(companyId, actorId, month, reason, month.atDay(1).minusDays(1));
    }

    /** Authorizes and locks the company: two simultaneous closes are serialized and the second one sees the first one's. */
    private LocalDate lock(Long companyId, UUID actorId, CompanyPermission permission) {
        authorization.requirePermissionLocked(companyId, actorId, permission);
        companies.findByIdForUpdate(companyId);
        return closings.closedThrough(companyId).orElse(null);
    }

    private MonthClosing record(Long companyId, UUID actorId, YearMonth month, String reason, LocalDate through) {
        boolean closed = reason == null;
        closings.add(companyId, new MonthClosing.Event(closed, month, reason, actorId, null,
            clock.instant().truncatedTo(ChronoUnit.MICROS)), through);
        // The reason is free text: it stays in month_closings and not in the audit.
        audit.record(closed ? AuditAction.MONTH_CLOSED : AuditAction.MONTH_REOPENED, actorId, companyId, null, "MONTH",
            month, "closedThrough=" + through);
        return getClosing(companyId);
    }

    private MonthClosing getClosing(Long companyId) {
        return new MonthClosing(companyId, closings.closedThrough(companyId).orElse(null), lastFinishedMonth(),
            closings.findLatest(companyId, EVENTS));
    }

    private YearMonth lastFinishedMonth() {
        return YearMonth.from(LocalDate.ofInstant(clock.instant(), ZONE)).minusMonths(1);
    }

    private static ServiceException versionConflict(String message) {
        return new ServiceException(ErrorCode.ALREADY_EXISTS, message);
    }
}
