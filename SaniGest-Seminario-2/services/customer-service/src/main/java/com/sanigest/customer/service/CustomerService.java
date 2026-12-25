package com.sanigest.customer.service;

import com.sanigest.customer.dtos.CreateCustomerCommand;
import com.sanigest.customer.dtos.CustomerPage;
import com.sanigest.customer.dtos.CustomerQuery;
import com.sanigest.customer.dtos.UpdateCustomerCommand;
import com.sanigest.customer.entity.Customer;
import com.sanigest.customer.enums.CustomerSort;
import com.sanigest.customer.repository.CustomerRepository;
import com.sanigest.customer.repository.CustomerSpecifications;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;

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
