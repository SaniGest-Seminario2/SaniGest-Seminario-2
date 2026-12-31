package com.sanigest.billing.service;

import com.sanigest.billing.dtos.AccountBalance;
import com.sanigest.billing.dtos.SaveMoneyAccountCommand;
import com.sanigest.billing.dtos.StartingBalanceCommand;
import com.sanigest.billing.entity.MoneyAccount;
import com.sanigest.billing.policy.PaymentPolicy;
import com.sanigest.billing.repository.MoneyAccountRepository;
import com.sanigest.billing.repository.MoneyAccountRepository.AccountFlow;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;

import java.text.Collator;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Catalog of money accounts per company. {@link MovementFacade} resolves the authorization first. */
@Service
public class MoneyAccountService {

    /** Same message if it does not exist, if it belongs to another company or if the id is not a UUID. */
    public static final String NOT_FOUND = "The account does not exist in the company";
    static final String DUPLICATE_NAME = "There is already an account with that name";
    static final String UNKNOWN = "accountNotFound";
    static final String INACTIVE = "accountInactive";
    /** Limits that PostgreSQL accepts and no movement reaches. */
    private static final LocalDate FIRST_DAY = LocalDate.of(1, 1, 1);
    private static final LocalDate LAST_DAY = LocalDate.of(9999, 12, 31);

    private final MoneyAccountRepository accounts;

    public MoneyAccountService(MoneyAccountRepository accounts) {
        this.accounts = accounts;
    }

    /** Active and inactive, by name. A company without accounts gets the initial ones. */
    @Transactional
    public List<MoneyAccount> list(long companyId) {
        ensureDefaults(companyId);
        var byName = Collator.getInstance(Locale.of("es", "DO"));
        return accounts.findByCompanyId(companyId).stream()
            .sorted(Comparator.comparing(MoneyAccount::getName, byName)).toList();
    }

    @Transactional
    public MoneyAccount create(SaveMoneyAccountCommand command) {
        ensureDefaults(command.companyId());
        return save(MoneyAccount.create(command.companyId(), command.name(), command.type()));
    }

    @Transactional
    public MoneyAccount update(SaveMoneyAccountCommand command) {
        var account = accounts.findByCompanyIdAndId(command.companyId(), command.accountId())
            .orElseThrow(MoneyAccountService::notFound);
        account.update(command.name(), command.type(), command.active());
        return save(account);
    }

    /** Sets or corrects the opening balance and returns the account with its current balance. */
    /** Empty if the account has no opening balance or does not exist. */
    @Transactional(readOnly = true)
    public Optional<LocalDate> startingDate(long companyId, UUID accountId) {
        return accounts.findByCompanyIdAndId(companyId, accountId).map(MoneyAccount::getStartingDate);
    }

    @Transactional
    public AccountBalance startWith(StartingBalanceCommand command, LocalDate today) {
        if (command.date().isAfter(today)) throw invalid("date", PaymentPolicy.DATE_IN_FUTURE);
        var account = accounts.findByCompanyIdAndId(command.companyId(), command.accountId())
            .orElseThrow(MoneyAccountService::notFound);
        account.startWith(command.amount(), command.date());
        accounts.flush();
        return compute(List.of(account), command.companyId(), null, null).getFirst();
    }

    /** All the accounts, by name, with their balances in the period. {@code null} = no limit. */
    @Transactional
    public List<AccountBalance> balances(long companyId, LocalDate from, LocalDate to) {
        return compute(list(companyId), companyId, from, to);
    }

    /** Like {@link #balances}, without creating the initial accounts or sorting: for the list's totals. */
    @Transactional(readOnly = true)
    public List<AccountBalance> balancesForTotals(long companyId, LocalDate from, LocalDate to) {
        return compute(accounts.findByCompanyId(companyId), companyId, from, to);
    }

    private List<AccountBalance> compute(List<MoneyAccount> all, long companyId, LocalDate from, LocalDate to) {
        LocalDate until = to == null ? LAST_DAY : to;
        Map<UUID, AccountFlow> flows = accounts.flows(companyId, from == null ? FIRST_DAY : from, until).stream()
            .collect(Collectors.toMap(AccountFlow::getAccountId, Function.identity()));
        return all.stream().map(account -> {
            if (account.getStartingDate() == null || account.getStartingDate().isAfter(until)) {
                return new AccountBalance(account, null, null);
            }
            var start = account.getStartingBalance();
            var flow = flows.get(account.getId());
            if (flow == null) return new AccountBalance(account, start, start);
            return new AccountBalance(account, flow.getBefore() == null ? start : start.add(flow.getBefore()),
                start.add(flow.getTotal()));
        }).toList();
    }

    /** Checks that a new movement's account belongs to the company and is active. */
    @Transactional(readOnly = true)
    public void requireActive(long companyId, UUID accountId, String field) {
        var account = accounts.findByCompanyIdAndId(companyId, accountId).orElseThrow(() -> invalid(field, UNKNOWN));
        if (!account.isActive()) throw invalid(field, INACTIVE);
    }

    private void ensureDefaults(long companyId) {
        if (!accounts.existsByCompanyId(companyId)) accounts.insertDefaults(companyId);
    }

    private MoneyAccount save(MoneyAccount account) {
        try {
            return accounts.saveAndFlush(account);
        } catch (DataIntegrityViolationException e) {
            throw new ServiceException(ErrorCode.ALREADY_EXISTS, DUPLICATE_NAME);
        }
    }

    private static ServiceException invalid(String field, String message) {
        return new ServiceException(ErrorCode.INVALID_ARGUMENT, field + ": " + message);
    }

    public static ServiceException notFound() {
        return new ServiceException(ErrorCode.NOT_FOUND, NOT_FOUND);
    }
}
