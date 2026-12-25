package com.sanigest.billing.entity;

import com.sanigest.billing.enums.MoneyAccountType;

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
 * Cuenta de dinero de una empresa: caja, banco o tarjetas por liquidar. No se borra: los movimientos la citan, así que
 * se desactiva. El nombre es único por empresa sin distinguir mayúsculas (índice en db/movements.sql).
 */
@Entity
@Table(name = "money_accounts")
public class MoneyAccount {

    @Id
    private UUID id;

    @Column(name = "company_id", nullable = false, updatable = false)
    private long companyId;

    /** Solo en las cuentas iniciales ({@code GENERAL_CASH}…): las identifica aunque cambien de nombre. */
    @Column(updatable = false, length = 30)
    private String code;

    @Column(nullable = false, length = 60)
    private String name;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private MoneyAccountType type;

    @Column(nullable = false)
    private boolean active;

    /** Lo que había al empezar {@link #startingDate}; {@code null} mientras la empresa no lo indique. */
    @Column(name = "starting_balance", precision = 18, scale = 2)
    private BigDecimal startingBalance;

    /** Desde este día, incluido, los movimientos cuentan en el saldo. */
    @Column(name = "starting_date")
    private LocalDate startingDate;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected MoneyAccount() {}

    public static MoneyAccount create(long companyId, String name, MoneyAccountType type) {
        var account = new MoneyAccount();
        account.id = UUID.randomUUID();
        account.companyId = companyId;
        account.update(name, type, true);
        return account;
    }

    public void update(String name, MoneyAccountType type, boolean active) {
        this.name = Objects.requireNonNull(name, "name");
        this.type = Objects.requireNonNull(type, "type");
        this.active = active;
    }

    public void startWith(BigDecimal balance, LocalDate date) {
        startingBalance = Objects.requireNonNull(balance, "balance");
        startingDate = Objects.requireNonNull(date, "date");
    }

    @PrePersist
    void onCreate() {
        createdAt = Instant.now().truncatedTo(ChronoUnit.MICROS);
    }

    public UUID getId() { return id; }
    public long getCompanyId() { return companyId; }
    public String getCode() { return code; }
    public String getName() { return name; }
    public MoneyAccountType getType() { return type; }
    public boolean isActive() { return active; }
    public BigDecimal getStartingBalance() { return startingBalance; }
    public LocalDate getStartingDate() { return startingDate; }
}
