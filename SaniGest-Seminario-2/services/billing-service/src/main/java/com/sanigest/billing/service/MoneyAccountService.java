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

/** Catálogo de cuentas de dinero por empresa. La autorización la resuelve antes {@link MovementFacade}. */
@Service
public class MoneyAccountService {

    /** Mismo mensaje si no existe, si es de otra empresa o si el id no es un UUID. */
    public static final String NOT_FOUND = "La cuenta no existe en la empresa";
    static final String DUPLICATE_NAME = "Ya existe una cuenta con ese nombre";
    static final String UNKNOWN = "La cuenta no existe";
    static final String INACTIVE = "La cuenta está inactiva";
    /** Límites que admite PostgreSQL y que ningún movimiento alcanza. */
    private static final LocalDate FIRST_DAY = LocalDate.of(1, 1, 1);
    private static final LocalDate LAST_DAY = LocalDate.of(9999, 12, 31);

    private final MoneyAccountRepository accounts;

    public MoneyAccountService(MoneyAccountRepository accounts) {
        this.accounts = accounts;
    }

    /** Activas e inactivas, por nombre. Una empresa sin cuentas recibe las iniciales. */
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

    /** Fija o corrige el saldo de partida y devuelve la cuenta con su saldo actual. */
    /** Vacío si la cuenta no tiene saldo de partida o no existe. */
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

    /** Todas las cuentas, por nombre, con sus saldos en el período. {@code null} = sin límite. */
    @Transactional
    public List<AccountBalance> balances(long companyId, LocalDate from, LocalDate to) {
        return compute(list(companyId), companyId, from, to);
    }

    /** Como {@link #balances}, sin crear las cuentas iniciales ni ordenar: para los totales del listado. */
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

    /** Comprueba que la cuenta de un movimiento nuevo es de la empresa y está activa. */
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
