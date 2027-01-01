package com.sanigest.company.entity;

import com.sanigest.company.dtos.result.PaymentResult;
import com.sanigest.company.enums.type.SubscriptionPlan;

import jakarta.persistence.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

/** Charge attempt, approved or declined. It is only inserted. {@code reference} is unique: a charge is applied once. */
@Entity
@Table(name = "subscription_payments")
public class SubscriptionPayment {

    @Id private UUID id;
    @Column(name = "company_id", nullable = false, updatable = false) private Long companyId;
    @Enumerated(EnumType.STRING) @Column(nullable = false, updatable = false, length = 20) private SubscriptionPlan plan;
    @Column(nullable = false, updatable = false, precision = 15, scale = 2) private BigDecimal amount;
    @Column(nullable = false, updatable = false, length = 3) private String currency;
    @Column(nullable = false, updatable = false) private boolean approved;
    @Column(unique = true, updatable = false, length = 100) private String reference;
    @Column(name = "decline_reason", updatable = false, length = 200) private String declineReason;
    @Column(name = "created_at", nullable = false, updatable = false) private Instant createdAt;

    protected SubscriptionPayment() {}

    public SubscriptionPayment(Long companyId, SubscriptionPlan plan, BigDecimal amount, String currency,
            PaymentResult result, Instant createdAt) {
        this.id = UUID.randomUUID();
        this.companyId = companyId;
        this.plan = plan;
        this.amount = amount;
        this.currency = currency;
        this.approved = result.approved();
        this.reference = result.reference();
        this.declineReason = result.declineReason();
        this.createdAt = createdAt.truncatedTo(ChronoUnit.MICROS);
    }

    public UUID getId() { return id; }
    public SubscriptionPlan getPlan() { return plan; }
    public BigDecimal getAmount() { return amount; }
    public String getCurrency() { return currency; }
    public boolean isApproved() { return approved; }
    public String getDeclineReason() { return declineReason; }
    public Instant getCreatedAt() { return createdAt; }
}
