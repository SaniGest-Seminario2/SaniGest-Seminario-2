package com.sanigest.company.entity;

import com.sanigest.company.enums.SubscriptionPlan;

import jakarta.persistence.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

/** Pago iniciado por el propietario. Fija plan e importe: un cambio de precio no altera un pago ya abierto. */
@Entity
@Table(name = "subscription_checkouts")
public class SubscriptionCheckout {

    @Id private UUID id;
    @Column(name = "company_id", nullable = false, updatable = false) private Long companyId;
    @Enumerated(EnumType.STRING) @Column(nullable = false, updatable = false, length = 20) private SubscriptionPlan plan;
    @Column(nullable = false, updatable = false, precision = 15, scale = 2) private BigDecimal amount;
    @Column(nullable = false, updatable = false, length = 3) private String currency;
    @Column(nullable = false, updatable = false, length = 30) private String provider;
    /** Paso inmediato de Básico a Pro: cobra la diferencia y no cambia la fecha de renovación. */
    @Column(nullable = false, updatable = false, columnDefinition = "boolean default false") private boolean upgrade;
    @Column(name = "created_by", nullable = false, updatable = false) private UUID createdBy;
    @Column(name = "expires_at", nullable = false, updatable = false) private Instant expiresAt;
    @Column(nullable = false) private boolean completed;

    protected SubscriptionCheckout() {}

    public SubscriptionCheckout(Long companyId, SubscriptionPlan plan, BigDecimal amount, String currency,
            String provider, UUID createdBy, Instant expiresAt, boolean upgrade) {
        this.id = UUID.randomUUID();
        this.companyId = companyId;
        this.plan = plan;
        this.amount = amount;
        this.currency = currency;
        this.provider = provider;
        this.createdBy = createdBy;
        this.upgrade = upgrade;
        this.expiresAt = expiresAt.truncatedTo(ChronoUnit.MICROS);
    }

    public void complete() { completed = true; }

    public UUID getId() { return id; }
    public Long getCompanyId() { return companyId; }
    public SubscriptionPlan getPlan() { return plan; }
    public BigDecimal getAmount() { return amount; }
    public String getCurrency() { return currency; }
    public String getProvider() { return provider; }
    public Instant getExpiresAt() { return expiresAt; }
    public boolean isUpgrade() { return upgrade; }
    public boolean isCompleted() { return completed; }
}
