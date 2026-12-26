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
import java.util.UUID;
import java.util.function.Function;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Persistencia de clientes. No hace llamadas remotas: la identidad y la autorización las resuelve {@link CustomerFacade}
 * antes de abrir la transacción.
 */
@Service
public class CustomerService {

    /** Mismo mensaje si no existe, si es de otra empresa o si el id no es un UUID. */
    public static final String NOT_FOUND = "El cliente no existe en la empresa";
    static final String DUPLICATE_TAX_ID = "Ya existe un cliente con ese documento en la empresa";

    static final String VERSION_CONFLICT = "El cliente fue modificado por otro usuario; recárguelo antes de guardar";

    private final CustomerRepository repository;

    public CustomerService(CustomerRepository repository) {
        this.repository = repository;
    }

    /**
     * La comprobación previa da un mensaje claro en el caso habitual; el índice único parcial
     * {@code uk_customers_company_tax_id} es la garantía ante dos altas concurrentes con el mismo documento.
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
     * Alta de varios clientes en una transacción, omitiendo los que ya existen: el mismo documento o, sin documento, el
     * mismo nombre. Un cliente repetido dentro de {@code rows} se registra una vez. Las importaciones de una empresa se
     * serializan: repetir una que aún no terminó tampoco duplica.
     *
     * @param validateOnly comprueba sin registrar nada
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

    /** Los que tienen alguno de los documentos (solo dígitos) o de los nombres (sin distinguir mayúsculas). */
    @Transactional(readOnly = true)
    public List<Customer> find(long companyId, List<String> taxIds, List<String> names) {
        return repository.findMatching(companyId, taxIds, names.stream().map(n -> n.toLowerCase(Locale.ROOT)).toList());
    }

    private static String nameKey(CreateCustomerCommand row) {
        return row.fullName().toLowerCase(Locale.ROOT);
    }

    /** Las facturas ya emitidas conservan los datos con los que se emitieron. */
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

    @Transactional(readOnly = true)
    public Customer get(long companyId, UUID customerId) {
        return repository.findByCompanyIdAndId(companyId, customerId)
            .orElseThrow(CustomerService::notFound);
    }

    private static ServiceException notFound() {
        return new ServiceException(ErrorCode.NOT_FOUND, NOT_FOUND);
    }

    /** Página ya convertida con {@code mapper} dentro de la transacción. Desempata por {@code id}. */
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
