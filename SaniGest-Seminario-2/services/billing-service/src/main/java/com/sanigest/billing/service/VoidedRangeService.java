package com.sanigest.billing.service;

import com.sanigest.billing.dtos.result.ElectronicVoidResult;
import com.sanigest.billing.entity.VoidedRange;
import com.sanigest.billing.enums.status.ElectronicStatus;
import com.sanigest.billing.enums.type.VoidType;
import com.sanigest.billing.exceptions.VoidedRangeErrors;
import com.sanigest.billing.repository.VoidedRangeRepository;
import com.sanigest.billing.repository.sequence.NcfSequence;
import com.sanigest.billing.worker.VoidedRangeSender;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Voiding of unused numbers. Each method is a short transaction; the DGII is called outside, in {@link VoidedRangeSender}. */
@Service
public class VoidedRangeService {

    private static final Limit LISTED = Limit.of(100);
    /** Longer than the maximum time of a call to the provider. */
    private static final Duration LEASE = Duration.ofMinutes(2);
    private static final Duration CHECK = Duration.ofSeconds(10);
    private static final Duration RETRY = Duration.ofMinutes(1);

    private final VoidedRangeRepository repository;
    private final NcfSequence sequences;
    private final Clock clock;

    public VoidedRangeService(VoidedRangeRepository repository, NcfSequence sequences, Clock clock) {
        this.repository = repository;
        this.sequences = sequences;
        this.clock = clock;
    }

    /** @param type {@code null} in an electronic series, and {@code issuerTaxId} in a traditional one */
    @Transactional
    public VoidedRange create(long companyId, String series, long from, long to, String reason, VoidType type,
            String issuerTaxId, UUID actorId, String actorName) {
        sequences.removeFromRange(companyId, series, from, to);
        return repository.save(new VoidedRange(companyId, series, from, to, reason, type, issuerTaxId, actorId, actorName,
            now()));
    }

    @Transactional(readOnly = true)
    public List<VoidedRange> list(long companyId) {
        return repository.findByCompanyIdOrderByCreatedAtDesc(companyId, LISTED);
    }

    @Transactional
    public void resend(long companyId, UUID id) {
        var row = repository.findForUpdate(id).filter(voidedRange -> voidedRange.getCompanyId() == companyId)
            .orElseThrow(() -> new ServiceException(ErrorCode.NOT_FOUND, VoidedRangeErrors.NOT_FOUND));
        if (row.getStatus() != ElectronicStatus.REJECTED) {
            throw new ServiceException(ErrorCode.ALREADY_EXISTS, VoidedRangeErrors.NOT_REJECTED);
        }
        row.send(now());
    }

    @Transactional(readOnly = true)
    public List<UUID> findDue(int limit) {
        return repository.findDue(now(), Limit.of(limit));
    }

    /** Takes the submission if it is still pending; empty if another process got there first. */
    @Transactional
    public Optional<VoidedRange> claim(UUID id) {
        var row = repository.findForUpdate(id)
            .filter(voidedRange -> voidedRange.getNextAttemptAt() != null && !voidedRange.getNextAttemptAt()
                .isAfter(now()));
        row.ifPresent(voidedRange -> voidedRange.claim(now().plus(LEASE)));
        return row;
    }

    @Transactional
    public void record(UUID id, ElectronicVoidResult result) {
        var row = repository.findForUpdate(id).orElseThrow();
        if (!row.getStatus().isFinal()) row.record(result.status(), result.message(), now().plus(CHECK));
    }

    /** No answer: it is retried a minute later. */
    @Transactional
    public void postponeDelivery(UUID id) {
        var row = repository.findForUpdate(id).orElseThrow();
        if (!row.getStatus().isFinal()) row.record(ElectronicStatus.PENDING, ElectronicInvoiceService.NOT_RESPONDING, now().plus(RETRY));
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }
}
