package com.sanigest.billing.service;

import com.sanigest.billing.dtos.command.SaveMoneyAccountCommand;
import com.sanigest.billing.dtos.command.StartingBalanceCommand;
import com.sanigest.billing.dtos.summary.AccountBalance;
import com.sanigest.billing.entity.MoneyAccount;
import com.sanigest.billing.enums.category.MoneyAccountName;
import com.sanigest.billing.exceptions.MoneyAccountErrors;
import com.sanigest.billing.policy.PaymentPolicy;
import com.sanigest.billing.mappers.AuditSnapshotMapper;
import com.sanigest.billing.messaging.outbox.DocumentAuditOutbox;
import com.sanigest.billing.repository.MoneyAccountRepository;
import com.sanigest.billing.repository.MoneyAccountRepository.AccountFlow;
import com.sanigest.billing.utils.facade.MovementFacade;
import com.sanigest.billing.utils.text.MovementTexts;
import com.sanigest.contract.audit.event.DocumentAuditedEvent.Action;
import com.sanigest.contract.audit.event.DocumentSnapshot;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;

import java.text.Collator;
import java.time.LocalDate;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Catalog of money accounts per company. {@link MovementFacade} resolves the authorization first. */
@Service
public class MoneyAccountService {

    /** Limits that PostgreSQL accepts and no movement reaches. */
    private static final LocalDate FIRST_DAY = LocalDate.of(1, 1, 1);
    private static final LocalDate LAST_DAY = LocalDate.of(9999, 12, 31);

    private final MoneyAccountRepository accounts;
    private final DocumentAuditOutbox auditOutbox;

    public MoneyAccountService(MoneyAccountRepository accounts, DocumentAuditOutbox auditOutbox) {
        this.accounts = accounts;
        this.auditOutbox = auditOutbox;
    }

    /**
     * Active and inactive: first the initial ones the company has not named, then by name. A company without
     * accounts gets the initial ones.
     */
    @Transactional
    public List<MoneyAccount> list(long companyId) {
        ensureDefaults(companyId);
        var byName = Collator.getInstance(Locale.of("es", "DO"));
        return accounts.findByCompanyId(companyId).stream()
            .sorted(Comparator.comparing(MoneyAccount::getNameCode, Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(MoneyAccount::getName, Comparator.nullsFirst(byName))).toList();
    }

    @Transactional
    public MoneyAccount create(SaveMoneyAccountCommand command, UUID actorId) {
        ensureDefaults(command.companyId());
        requireFreeName(command, null);
        var account = save(MoneyAccount.create(command.companyId(), command.name(), command.type()));
        auditOutbox.append(Action.CREATED, DocumentSnapshot.empty(), account, actorId);
        return account;
    }

    @Transactional
    public MoneyAccount update(SaveMoneyAccountCommand command, UUID actorId) {
        var account = accounts.findByCompanyIdAndId(command.companyId(), command.accountId())
            .orElseThrow(MoneyAccountErrors::notFound);
        var nameCode = MoneyAccountName.of(account.getCode()).orElse(null);
        if (command.name() == null && nameCode == null) throw invalidArgument("name", PaymentPolicy.REQUIRED);
        requireFreeName(command, nameCode);
        var before = AuditSnapshotMapper.of(account);
        account.update(command.name(), command.type(), command.active());
        var saved = save(account);
        auditOutbox.append(Action.UPDATED, before, saved, actorId);
        return saved;
    }

    /** Sets or corrects the opening balance and returns the account with its current balance. */
    /** Empty if the account has no opening balance or does not exist. */
    @Transactional(readOnly = true)
    public Optional<LocalDate> startingDate(long companyId, UUID accountId) {
        return accounts.findByCompanyIdAndId(companyId, accountId).map(MoneyAccount::getStartingDate);
    }

    @Transactional
    public AccountBalance startWith(StartingBalanceCommand command, LocalDate today, UUID actorId) {
        if (command.date().isAfter(today)) throw invalidArgument("date", PaymentPolicy.DATE_IN_FUTURE);
        var account = accounts.findByCompanyIdAndId(command.companyId(), command.accountId())
            .orElseThrow(MoneyAccountErrors::notFound);
        var before = AuditSnapshotMapper.of(account);
        account.startWith(command.amount(), command.date());
        accounts.flush();
        auditOutbox.append(Action.UPDATED, before, account, actorId);
        return compute(List.of(account), command.companyId(), null, null).getFirst();
    }

    /** All the accounts, by name, with their balances in the period. {@code null} = no limit. */
    @Transactional
    public List<AccountBalance> calculateBalances(long companyId, LocalDate from, LocalDate to) {
        return compute(list(companyId), companyId, from, to);
    }

    /** Like {@link #balances}, without creating the initial accounts or sorting: for the list's totals. */
    @Transactional(readOnly = true)
    public List<AccountBalance> balancesForTotals(long companyId, LocalDate from, LocalDate to) {
        return compute(accounts.findByCompanyId(companyId), companyId, from, to);
    }

    private List<AccountBalance> compute(List<MoneyAccount> all, long companyId, LocalDate from, LocalDate to) {
        LocalDate until = to == null ? LAST_DAY : to;
        Map<UUID, AccountFlow> flows = accounts.findFlows(companyId, from == null ? FIRST_DAY : from, until).stream()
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
        var account = accounts.findByCompanyIdAndId(companyId, accountId)
            .orElseThrow(() -> invalidArgument(field, MoneyAccountErrors.UNKNOWN));
        if (!account.isActive()) throw invalidArgument(field, MoneyAccountErrors.INACTIVE);
    }

    private void ensureDefaults(long companyId) {
        if (!accounts.existsByCompanyId(companyId)) accounts.insertDefaults(companyId);
    }

    /**
     * The unique index does not see the names of the initial accounts, which are not stored. It runs before changing the
     * account: the query would write it.
     *
     * @param nameCode the one the account has if the command brings no name
     */
    private void requireFreeName(SaveMoneyAccountCommand command, MoneyAccountName nameCode) {
        var names = foldedNamesOf(command.name(), nameCode);
        boolean repeated = accounts.findByCompanyId(command.companyId()).stream()
            .filter(other -> !other.getId().equals(command.accountId()))
            .anyMatch(other -> !Collections.disjoint(names, foldedNamesOf(other.getName(), other.getNameCode())));
        if (repeated) throw duplicateName();
    }

    private MoneyAccount save(MoneyAccount account) {
        try {
            return accounts.saveAndFlush(account);
        } catch (DataIntegrityViolationException exception) {
            throw duplicateName();
        }
    }

    /** What its readers see, in every language. */
    private static Set<String> foldedNamesOf(String name, MoneyAccountName nameCode) {
        var names = name == null ? MovementTexts.accountNames(nameCode) : List.of(name);
        return names.stream().map(text -> text.toLowerCase(Locale.ROOT)).collect(Collectors.toSet());
    }

    private static ServiceException duplicateName() {
        return new ServiceException(ErrorCode.ALREADY_EXISTS, MoneyAccountErrors.DUPLICATE_NAME);
    }

    private static ServiceException invalidArgument(String field, String message) {
        return new ServiceException(ErrorCode.INVALID_ARGUMENT, field + ": " + message);
    }
}
