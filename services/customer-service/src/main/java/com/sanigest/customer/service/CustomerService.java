package com.sanigest.customer.service;

import com.sanigest.customer.dtos.CreateCustomerCommand;
import com.sanigest.customer.entity.Customer;
import com.sanigest.customer.repository.CustomerRepository;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;

import java.util.UUID;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Persistencia del alta. No hace llamadas remotas: la identidad y la autorización las resuelve {@link CustomerFacade}
 * antes de abrir la transacción.
 */
@Service
public class CustomerService {

    static final String DUPLICATE_TAX_ID = "Ya existe un cliente con ese documento en la empresa";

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
}
