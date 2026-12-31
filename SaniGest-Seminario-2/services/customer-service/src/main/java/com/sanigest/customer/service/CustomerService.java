package com.sanigest.customer.service;

import com.sanigest.customer.dtos.CreateCustomerCommand;
import com.sanigest.customer.dtos.CustomerPage;
import com.sanigest.customer.dtos.CustomerQuery;
import com.sanigest.customer.dtos.ImportResult;
import com.sanigest.customer.dtos.UpdateCustomerCommand;
import com.sanigest.customer.entity.Customer;
import com.sanigest.customer.enums.CustomerSort;
import com.sanigest.customer.repository.CustomerRepository;
import com.sanigest.customer.repository.CustomerSpecifications;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Customer persistence. It makes no remote calls: {@link CustomerFacade} resolves identity and authorization before
 * opening the transaction.
 */
@Service
public class CustomerService {

    /** Same message if it does not exist, if it belongs to another company or if the id is not a UUID. */
    public static final String NOT_FOUND = "customerNotFound";
    static final String DUPLICATE_TAX_ID = "There is already a customer with that document in the company";

    static final String VERSION_CONFLICT = "The customer was changed by another user";

    private final CustomerRepository repository;

    public CustomerService(CustomerRepository repository) {
        this.repository = repository;
    }

    /**
     * The prior check gives a clear message in the usual case; the partial unique index
     * {@code uk_customers_company_tax_id} is the guarantee against two concurrent creations with the same
     * document.
     */
    @Transactional
    public Customer create(CreateCustomerCommand command, UUID actorId) {
        if (command.taxId() != null && repository.existsByCompanyIdAndTaxId(command.companyId(), command.taxId())) {
            throw new ServiceException(ErrorCode.ALREADY_EXISTS, DUPLICATE_TAX_ID);
        }
        try {
            return repository.saveAndFlush(Customer.create(command, actorId));
        } catch (DataIntegrityViolationException e) {
            throw new ServiceException(ErrorCode.ALREADY_EXISTS, DUPLICATE_TAX_ID);
        }
    }

    /**
     * Creation of several customers in one transaction, skipping those that already exist: the same document or,
     * without a document, the same name. A customer repeated within {@code rows} is recorded once. A company's imports
     * are
     * serialized: repeating one that has not finished yet does not duplicate either.
     *
     * @param validateOnly checks without recording anything
     */
    @Transactional
    public ImportResult importAll(long companyId, List<CreateCustomerCommand> rows, UUID actorId,
            boolean validateOnly) {
        if (!validateOnly) {
            repository.lock("import-customers-" + companyId);
        }
        var taxIds = new HashSet<>(repository.findExistingTaxIds(companyId,
            rows.stream().map(CreateCustomerCommand::taxId).filter(Objects::nonNull).toList()));
        var names = new HashSet<>(repository.findExistingNames(companyId,
            rows.stream().filter(row -> row.taxId() == null).map(CustomerService::nameKey).toList()));
        var existing = new ArrayList<Integer>();
        for (int i = 0; i < rows.size(); i++) {
            var row = rows.get(i);
            if (row.taxId() == null ? !names.add(nameKey(row)) : !taxIds.add(row.taxId())) {
                existing.add(i);
            } else if (!validateOnly) {
                create(row, actorId);
            }
        }
        return new ImportResult(rows.size() - existing.size(), existing);
    }

    /** The ones that have any of the documents (digits only) or of the names (ignoring case). */
    @Transactional(readOnly = true)
    public List<Customer> find(long companyId, List<String> taxIds, List<String> names) {
        return repository.findMatching(companyId, taxIds, names.stream().map(n -> n.toLowerCase(Locale.ROOT)).toList());
    }

    private static String nameKey(CreateCustomerCommand row) {
        return row.fullName().toLowerCase(Locale.ROOT);
    }

    /** Already issued invoices keep the data they were issued with. */
    @Transactional
    public Customer update(UpdateCustomerCommand command) {
        var values = command.values();
        var customer = repository.findByCompanyIdAndIdForUpdate(values.companyId(), command.customerId())
            .orElseThrow(CustomerService::notFound);
        if (customer.getVersion() != command.expectedVersion()) {
            throw new ServiceException(ErrorCode.ALREADY_EXISTS, VERSION_CONFLICT);
        }
        if (values.taxId() != null && repository.existsByCompanyIdAndTaxIdAndIdNot(values.companyId(), values.taxId(),
                command.customerId())) {
            throw new ServiceException(ErrorCode.ALREADY_EXISTS, DUPLICATE_TAX_ID);
        }
        customer.update(values);
        try {
            return repository.saveAndFlush(customer);
        } catch (DataIntegrityViolationException e) {
            throw new ServiceException(ErrorCode.ALREADY_EXISTS, DUPLICATE_TAX_ID);
        }
    }

    /** Where to send a customer's payment reminders; empty if it does not exist or has no email. */
    @Transactional(readOnly = true)
    public Optional<String> reminderEmail(long companyId, UUID customerId) {
        return repository.findByCompanyIdAndId(companyId, customerId).map(Customer::getEmail);
    }

    @Transactional(readOnly = true)
    public Customer get(long companyId, UUID customerId) {
        return repository.findByCompanyIdAndId(companyId, customerId)
            .orElseThrow(CustomerService::notFound);
    }

    private static ServiceException notFound() {
        return new ServiceException(ErrorCode.NOT_FOUND, NOT_FOUND);
    }

    /** Page already converted with {@code mapper} within the transaction. It breaks ties by {@code id}. */
    @Transactional(readOnly = true)
    public <T> CustomerPage<T> list(CustomerQuery query, Function<Customer, T> mapper) {
        Sort sort = query.sort() == CustomerSort.CREATED_AT_DESC
            ? Sort.by(Sort.Order.desc("createdAt"), Sort.Order.asc("id"))
            : Sort.by(Sort.Order.asc("fullName").ignoreCase(), Sort.Order.asc("id"));
        var page = repository.findAll(CustomerSpecifications.matching(query),
            PageRequest.of(query.page(), query.size(), sort));
        return new CustomerPage<>(page.getContent().stream().map(mapper).toList(), page.getNumber(), page.getSize(),
            page.getTotalElements(), page.getTotalPages());
    }
}
