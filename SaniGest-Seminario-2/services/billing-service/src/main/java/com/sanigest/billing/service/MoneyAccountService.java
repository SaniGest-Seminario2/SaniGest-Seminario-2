package com.sanigest.billing.service;

import com.sanigest.billing.dtos.SaveMoneyAccountCommand;
import com.sanigest.billing.entity.MoneyAccount;
import com.sanigest.billing.repository.MoneyAccountRepository;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;

import java.text.Collator;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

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
