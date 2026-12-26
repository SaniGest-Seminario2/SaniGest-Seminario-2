package com.sanigest.billing.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.util.UUID;

/**
 * Movimiento conciliado con una línea del estado de cuenta. Uno por cuenta y movimiento: una transferencia entre dos bancos
 * propios se concilia una vez en cada uno. {@link Movement} no es una tabla, así que no hay clave foránea hacia él.
 */
@Entity
@Table(name = "reconciled_movements")
public class ReconciledMovement {

    @Id
    private UUID id;

    @Column(name = "account_id", nullable = false, updatable = false)
    private UUID accountId;

    @Column(name = "movement_id", nullable = false, updatable = false)
    private UUID movementId;

    @Column(name = "line_id", nullable = false, updatable = false)
    private UUID lineId;

    protected ReconciledMovement() {}

    public ReconciledMovement(UUID accountId, UUID movementId, UUID lineId) {
        this.id = UUID.randomUUID();
        this.accountId = accountId;
        this.movementId = movementId;
        this.lineId = lineId;
    }

    public UUID getMovementId() { return movementId; }
    public UUID getLineId() { return lineId; }
}
