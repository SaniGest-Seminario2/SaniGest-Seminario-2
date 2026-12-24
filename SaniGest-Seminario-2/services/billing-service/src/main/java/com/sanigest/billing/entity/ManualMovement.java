package com.sanigest.billing.entity;

import com.sanigest.billing.dtos.RegisterMovementCommand;
import com.sanigest.billing.enums.MovementAccount;
import com.sanigest.billing.enums.MovementType;
import com.sanigest.billing.enums.PaymentMethod;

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
 * Movimiento registrado a mano ({@code MOV-000001}): dinero que no pasa por facturas ni compras. Inmutable: no tiene
 * setters ni versión; la anulación queda fuera de alcance. Pertenece a un único {@code companyId}. Se lee como
 * {@link Movement}, junto con los cobros y los pagos.
 */
@Entity
@Table(name = "manual_movements")
public class ManualMovement {

    @Id
    private UUID id;

    @Column(name = "company_id", nullable = false, updatable = false)
    private long companyId;

    /** Correlativo por empresa. */
    @Column(nullable = false, updatable = false, length = 20)
    private String number;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false, length = 20)
    private MovementType type;

    @Column(name = "movement_date", nullable = false, updatable = false)
    private LocalDate date;

    @Column(updatable = false, length = 100)
    private String category;

    @Column(nullable = false, updatable = false, length = 200)
    private String concept;

    @Enumerated(EnumType.STRING)
    @Column(updatable = false, length = 20)
    private PaymentMethod method;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false, length = 30)
    private MovementAccount account;

    @Enumerated(EnumType.STRING)
    @Column(name = "destination_account", updatable = false, length = 30)
    private MovementAccount destinationAccount;

    @Column(updatable = false, length = 200)
    private String party;

    @Column(updatable = false, length = 50)
    private String reference;

    @Column(nullable = false, updatable = false, precision = 18, scale = 2)
    private BigDecimal amount;

    @Column(updatable = false, length = 500)
    private String notes;

    /** Clave del registro; única por empresa (índice en db/movements.sql). */
    @Column(name = "idempotency_key", nullable = false, updatable = false)
    private UUID idempotencyKey;

    @Column(name = "created_by", nullable = false, updatable = false)
    private UUID createdBy;

    /** Nombre visible del autor al registrar. */
    @Column(name = "created_by_name", nullable = false, updatable = false, length = 200)
    private String createdByName;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected ManualMovement() {}

    /** A partir de un comando ya validado por {@code MovementPolicy}. */
    public static ManualMovement create(RegisterMovementCommand c, String number, UUID createdBy, String createdByName) {
        var movement = new ManualMovement();
        movement.id = UUID.randomUUID();
        movement.companyId = c.companyId();
        movement.number = Objects.requireNonNull(number, "number");
        movement.type = Objects.requireNonNull(c.type(), "type");
        movement.date = Objects.requireNonNull(c.date(), "date");
        movement.category = c.category();
        movement.concept = Objects.requireNonNull(c.concept(), "concept");
        movement.method = c.method();
        movement.account = Objects.requireNonNull(c.account(), "account");
        movement.destinationAccount = c.destinationAccount();
        movement.party = c.party();
        movement.reference = c.reference();
        movement.amount = Objects.requireNonNull(c.amount(), "amount");
        movement.notes = c.notes();
        movement.idempotencyKey = Objects.requireNonNull(c.idempotencyKey(), "idempotencyKey");
        movement.createdBy = Objects.requireNonNull(createdBy, "createdBy");
        movement.createdByName = Objects.requireNonNull(createdByName, "createdByName");
        return movement;
    }

    @PrePersist
    void onCreate() {
        createdAt = Instant.now().truncatedTo(ChronoUnit.MICROS);
    }

    public UUID getId() { return id; }
    public long getCompanyId() { return companyId; }
    public String getNumber() { return number; }

    /** Sin importe, concepto, terceros ni notas. */
    @Override
    public String toString() {
        return "ManualMovement[id=" + id + ", companyId=" + companyId + ", type=" + type + "]";
    }
}
