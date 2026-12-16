package com.sanigest.purchasing.service;

import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;
import com.sanigest.purchasing.dtos.CreateSupplierCommand;
import com.sanigest.purchasing.dtos.PageResult;
import com.sanigest.purchasing.dtos.SupplierQuery;
import com.sanigest.purchasing.entity.Supplier;
import com.sanigest.purchasing.enums.SupplierSort;
import com.sanigest.purchasing.repository.SupplierRepository;
import com.sanigest.purchasing.repository.SupplierSpecifications;

import java.util.UUID;
import java.util.function.Function;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Persistencia del alta. No hace llamadas remotas: la identidad y la autorización las resuelve {@link SupplierFacade}
 * antes de abrir la transacción.
 */
@Service
public class SupplierService {

    static final String DUPLICATE_TAX_ID = "Ya existe un proveedor con ese documento en la empresa";

    private final SupplierRepository repository;

    public SupplierService(SupplierRepository repository) {
        this.repository = repository;
    }

    /**
     * La comprobación previa da un mensaje claro en el caso habitual; el índice único parcial
     * {@code uk_suppliers_company_tax_id} es la garantía ante dos altas concurrentes con el mismo documento.
     */
    @Transactional
    public Supplier create(CreateSupplierCommand command, UUID actorId) {
        if (command.taxId() != null && repository.existsByCompanyIdAndTaxId(command.companyId(), command.taxId())) {
            throw new ServiceException(ErrorCode.ALREADY_EXISTS, DUPLICATE_TAX_ID);
        }
        try {
            return repository.saveAndFlush(Supplier.create(command, actorId));
        } catch (DataIntegrityViolationException e) {
            throw new ServiceException(ErrorCode.ALREADY_EXISTS, DUPLICATE_TAX_ID);
        }
    }

    /**
     * Página del listado, ya convertida con {@code mapper} dentro de la transacción. El {@code id} desempata el orden
     * para que la paginación sea estable entre páginas.
     */
    @Transactional(readOnly = true)
    public <T> PageResult<T> list(SupplierQuery query, Function<Supplier, T> mapper) {
        Sort sort = query.sort() == SupplierSort.CREATED_AT_DESC
            ? Sort.by(Sort.Order.desc("createdAt"), Sort.Order.asc("id"))
            : Sort.by(Sort.Order.asc("name").ignoreCase(), Sort.Order.asc("id"));
        var page = repository.findAll(SupplierSpecifications.matching(query),
            PageRequest.of(query.page(), query.size(), sort));
        return PageResult.of(page, mapper);
    }
}
