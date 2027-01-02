package com.sanigest.billing.entity;

import com.sanigest.billing.enums.category.MoneyAccountName;
import com.sanigest.billing.enums.type.MoneyAccountType;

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
 * A company's money account: cash, bank or cards to be settled. It is not deleted: movements refer to it, so it is
 * deactivated. The name is unique per company, case-insensitive ({@code uk_money_accounts_company_name} and, for the initial
 * ones, {@code MoneyAccountService}).
 */
@Entity
@Table(name = "money_accounts")
public class MoneyAccount {

    @Id
    private UUID id;

    @Column(name = "company_id", nullable = false, updatable = false)
    private long companyId;

    /** Only in the initial accounts ({@code GENERAL_CASH}…): it identifies them even if their name changes. */
    @Column(updatable = false, length = 30)
    private String code;

    /** {@code null} in an initial account the company has not named: {@link #getNameCode} says it. */
    @Column(length = 60)
    private String name;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private MoneyAccountType type;

    @Column(nullable = false)
    private boolean active;

    /** What there was at the start of {@link #startingDate}; {@code null} until the company provides it. */
    @Column(name = "starting_balance", precision = 18, scale = 2)
    private BigDecimal startingBalance;

    /** From this day, inclusive, movements count in the balance. */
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

    /** @param name {@code null} only in an initial account: it goes back to the name of its code */
    public void update(String name, MoneyAccountType type, boolean active) {
        if (MoneyAccountName.of(code).isEmpty()) Objects.requireNonNull(name, "name");
        this.name = name;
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
    /** {@code null} if the company wrote the name. */
    public MoneyAccountName getNameCode() { return name == null ? MoneyAccountName.valueOf(code) : null; }
    public MoneyAccountType getType() { return type; }
    public boolean isActive() { return active; }
    public BigDecimal getStartingBalance() { return startingBalance; }
    public LocalDate getStartingDate() { return startingDate; }
}
