package com.sanigest.billing.entity;

import com.sanigest.billing.dtos.command.RegisterMovementCommand;
import com.sanigest.billing.enums.category.MovementCategory;
import com.sanigest.billing.enums.type.MovementTaxType;
import com.sanigest.billing.enums.type.MovementType;
import com.sanigest.billing.enums.type.PaymentMethod;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.UUID;

/**
 * Movement recorded by hand ({@code MOV-000001}): money that does not go through invoices or purchases. It is
 * not edited: it can only be voided, once. It belongs to a single {@code companyId}. It is read as a
 * {@link Movement}, together with collections and payments.
 */
@Entity
@Table(name = "manual_movements")
public class ManualMovement {

    @Id
    private UUID id;

    @Column(name = "company_id", nullable = false, updatable = false)
    private long companyId;

    /** Sequential per company. */
    @Column(nullable = false, updatable = false, length = 20)
    private String number;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false, length = 20)
    private MovementType type;

    @Column(name = "movement_date", nullable = false, updatable = false)
    private LocalDate date;

    @Enumerated(EnumType.STRING)
    @Column(updatable = false, length = 100)
    private MovementCategory category;

    /** Only in a tax payment; {@code null} also in those recorded before it was requested. */
    @Enumerated(EnumType.STRING)
    @Column(name = "tax_type", updatable = false, length = 10)
    private MovementTaxType taxType;

    @Column(nullable = false, updatable = false, length = 200)
    private String concept;

    @Enumerated(EnumType.STRING)
    @Column(updatable = false, length = 20)
    private PaymentMethod method;

    /** {@link MoneyAccount}. */
    @Column(name = "account_id", nullable = false, updatable = false)
    private UUID accountId;

    @Column(name = "destination_account_id", updatable = false)
    private UUID destinationAccountId;

    @Column(updatable = false, length = 200)
    private String party;

    @Column(updatable = false, length = 50)
    private String reference;

    @Column(nullable = false, updatable = false, precision = 18, scale = 2)
    private BigDecimal amount;

    @Column(updatable = false, length = 500)
    private String notes;

    /** Record key; unique per company ({@code uk_manual_movements_company_idempotency_key}). */
    @Column(name = "idempotency_key", nullable = false, updatable = false)
    private UUID idempotencyKey;

    @Column(name = "created_by", nullable = false, updatable = false)
    private UUID createdBy;

    /** Author's display name when recording. */
    @Column(name = "created_by_name", nullable = false, updatable = false, length = 200)
    private String createdByName;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    /** All four, or none. Voided, it stays in the list, but does not count in totals or balances. */
    @Column(name = "voided_at")
    private Instant voidedAt;

    @Column(name = "voided_by")
    private UUID voidedBy;

    @Column(name = "voided_by_name", length = 200)
    private String voidedByName;

    @Column(name = "void_reason", length = 500)
    private String voidReason;

    protected ManualMovement() {}

    /** From a command already validated by {@code MovementPolicy}. */
    public static ManualMovement create(RegisterMovementCommand command, String number, UUID createdBy,
        String createdByName) {
        var movement = new ManualMovement();
        movement.id = UUID.randomUUID();
        movement.companyId = command.companyId();
        movement.number = Objects.requireNonNull(number, "number");
        movement.type = Objects.requireNonNull(command.type(), "type");
        movement.date = Objects.requireNonNull(command.date(), "date");
        movement.category = command.category();
        movement.taxType = command.taxType();
        movement.concept = Objects.requireNonNull(command.concept(), "concept");
        movement.method = command.method();
        movement.accountId = Objects.requireNonNull(command.accountId(), "accountId");
        movement.destinationAccountId = command.destinationAccountId();
        movement.party = command.party();
        movement.reference = command.reference();
        movement.amount = Objects.requireNonNull(command.amount(), "amount");
        movement.notes = command.notes();
        movement.idempotencyKey = Objects.requireNonNull(command.idempotencyKey(), "idempotencyKey");
        movement.createdBy = Objects.requireNonNull(createdBy, "createdBy");
        movement.createdByName = Objects.requireNonNull(createdByName, "createdByName");
        return movement;
    }

    public void voidIt(String reason, UUID actorId, String actorName, Instant now) {
        if (isVoided()) throw new IllegalStateException("The movement is already voided");
        voidReason = Objects.requireNonNull(reason, "reason");
        voidedBy = Objects.requireNonNull(actorId, "actorId");
        voidedByName = Objects.requireNonNull(actorName, "actorName");
        voidedAt = now.truncatedTo(ChronoUnit.MICROS);
    }

    public boolean isVoided() { return voidedAt != null; }

    @PrePersist
    void onCreate() {
        createdAt = Instant.now().truncatedTo(ChronoUnit.MICROS);
    }

    public UUID getId() { return id; }
    public long getCompanyId() { return companyId; }
    public String getNumber() { return number; }
    public MovementType getType() { return type; }
    public LocalDate getDate() { return date; }
    public MovementCategory getCategory() { return category; }
    public MovementTaxType getTaxType() { return taxType; }
    public String getConcept() { return concept; }
    public PaymentMethod getMethod() { return method; }
    public UUID getAccountId() { return accountId; }
    public UUID getDestinationAccountId() { return destinationAccountId; }
    public String getParty() { return party; }
    public String getReference() { return reference; }
    public BigDecimal getAmount() { return amount; }
    public String getNotes() { return notes; }
    public UUID getCreatedBy() { return createdBy; }
    public String getVoidReason() { return voidReason; }

    /** No amount, concept, third parties or notes. */
    @Override
    public String toString() {
        return "ManualMovement[id=" + id + ", companyId=" + companyId + ", type=" + type + "]";
    }
}
