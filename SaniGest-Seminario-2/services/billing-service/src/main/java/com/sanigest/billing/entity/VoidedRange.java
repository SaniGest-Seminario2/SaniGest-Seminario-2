package com.sanigest.billing.entity;

import com.sanigest.billing.enums.status.ElectronicStatus;
import com.sanigest.billing.enums.type.VoidType;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.time.Instant;
import java.util.UUID;

/**
 * Receipt numbers that the company declares it will not use. It cannot be undone. Those of an electronic series are
 * reported to the DGII in the background; the traditional ones have no {@code status} (the company reports them in the
 * 608 format).
 */
@Entity
@Table(name = "ncf_voids")
public class VoidedRange {

    public static final int MAX_REASON = 500;

    @Id
    private UUID id;

    @Column(name = "company_id", nullable = false, updatable = false)
    private long companyId;

    @Column(nullable = false, updatable = false, length = 3)
    private String series;

    @Column(name = "from_number", nullable = false, updatable = false)
    private long from;

    @Column(name = "to_number", nullable = false, updatable = false)
    private long to;

    @Column(nullable = false, updatable = false, length = MAX_REASON)
    private String reason;

    /** For the 608; {@code null} in an electronic series and in those from before it was requested. */
    @Enumerated(EnumType.STRING)
    @Column(name = "void_type", updatable = false, length = 30)
    private VoidType type;

    @Column(name = "issuer_tax_id", updatable = false, length = 11)
    private String issuerTaxId;

    @Column(name = "created_by", nullable = false, updatable = false)
    private UUID createdBy;

    @Column(name = "created_by_name", nullable = false, updatable = false, length = 255)
    private String createdByName;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Enumerated(EnumType.STRING)
    @Column(length = 30)
    private ElectronicStatus status;

    @Column(length = MAX_REASON)
    private String message;

    /** When to report it; {@code null} with a final result or in a traditional series. */
    @Column(name = "next_attempt_at")
    private Instant nextAttemptAt;

    /** Besides concurrency, it tells Spring Data that a freshly created one is new. */
    @Version
    private Long version;

    protected VoidedRange() {}

    /**
     * @param type        {@code null} in an electronic series
     * @param issuerTaxId the company's RNC in an electronic series; {@code null} in a traditional
     * one
     */
    public VoidedRange(long companyId, String series, long from, long to, String reason, VoidType type,
            String issuerTaxId, UUID createdBy, String createdByName, Instant now) {
        this.id = UUID.randomUUID();
        this.companyId = companyId;
        this.series = series;
        this.from = from;
        this.to = to;
        this.reason = reason;
        this.type = type;
        this.issuerTaxId = issuerTaxId;
        this.createdBy = createdBy;
        this.createdByName = createdByName;
        this.createdAt = now;
        if (issuerTaxId != null) send(now);
    }

    /** To the submission queue, when created or after a rejection. */
    public void send(Instant now) {
        status = ElectronicStatus.PENDING;
        message = null;
        nextAttemptAt = now;
    }

    /** Nobody else takes it until {@code leaseUntil}, even if the process dies halfway. */
    public void claim(Instant leaseUntil) {
        nextAttemptAt = leaseUntil;
    }

    public void record(ElectronicStatus result, String detail, Instant checkAt) {
        status = result;
        message = detail == null || detail.length() <= MAX_REASON ? detail : detail.substring(0, MAX_REASON);
        nextAttemptAt = result.isFinal() ? null : checkAt;
    }

    public UUID getId() { return id; }
    public long getCompanyId() { return companyId; }
    public String getSeries() { return series; }
    public long getFrom() { return from; }
    public long getTo() { return to; }
    public String getReason() { return reason; }
    public VoidType getType() { return type; }
    public String getIssuerTaxId() { return issuerTaxId; }
    public String getCreatedByName() { return createdByName; }
    public Instant getCreatedAt() { return createdAt; }
    public ElectronicStatus getStatus() { return status; }
    public String getMessage() { return message; }
    public Instant getNextAttemptAt() { return nextAttemptAt; }

    @Override
    public String toString() {
        return "VoidedRange[id=" + id + ", status=" + status + "]";
    }
}
