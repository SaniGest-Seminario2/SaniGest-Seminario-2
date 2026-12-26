package com.sanigest.purchasing.service;

import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;
import com.sanigest.purchasing.dtos.CreateSupplierCommand;
import com.sanigest.purchasing.dtos.ImportResult;
import com.sanigest.purchasing.dtos.PageResult;
import com.sanigest.purchasing.dtos.SupplierBalance;
import com.sanigest.purchasing.dtos.SupplierQuery;
import com.sanigest.purchasing.dtos.UpdateSupplierCommand;
import com.sanigest.purchasing.entity.Supplier;
import com.sanigest.purchasing.enums.PurchaseType;
import com.sanigest.purchasing.enums.SupplierSort;
import com.sanigest.purchasing.policy.PurchaseCalculator;
import com.sanigest.purchasing.repository.PurchaseRepository;
import com.sanigest.purchasing.repository.SupplierRepository;
import com.sanigest.purchasing.repository.SupplierSpecifications;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Persistencia de proveedores. No hace llamadas remotas: la identidad y la autorización las resuelve {@link SupplierFacade}
 * antes de abrir la transacción.
 */
@Service
public class SupplierService {

    static final String DUPLICATE_TAX_ID = "Ya existe un proveedor con ese documento en la empresa";
    static final String VERSION_CONFLICT =
        "El proveedor fue modificado por otro usuario; recárguelo antes de guardar";
    /** Mismo mensaje si no existe, si es de otra empresa o si el id no es un UUID. */
    public static final String NOT_FOUND = "El proveedor no existe en la empresa";

    private final SupplierRepository repository;
    private final PurchaseRepository purchases;

    public SupplierService(SupplierRepository repository, PurchaseRepository purchases) {
        this.repository = repository;
        this.purchases = purchases;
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
     * Alta de varios proveedores en una transacción, omitiendo los que ya existen con el mismo documento (obligatorio en
     * el alta: {@code SupplierPolicy}). Uno repetido dentro de {@code rows} se registra una vez. Las importaciones de una
     * empresa se serializan: repetir una que aún no terminó tampoco duplica.
     *
     * @param validateOnly comprueba sin registrar nada
     */
    @Transactional
    public ImportResult importAll(long companyId, List<CreateSupplierCommand> rows, UUID actorId,
            boolean validateOnly) {
        if (!validateOnly) {
            purchases.lock("import-suppliers-" + companyId);
        }
        var taxIds = repository.findByCompanyIdAndTaxIdIn(companyId,
                rows.stream().map(CreateSupplierCommand::taxId).toList()).stream()
            .map(Supplier::getTaxId).collect(Collectors.toCollection(HashSet::new));
        var existing = new ArrayList<Integer>();
        for (int i = 0; i < rows.size(); i++) {
            var row = rows.get(i);
            if (!taxIds.add(row.taxId())) {
                existing.add(i);
            } else if (!validateOnly) {
                create(row, actorId);
            }
        }
        return new ImportResult(rows.size() - existing.size(), existing);
    }

    @Transactional(readOnly = true)
    public Supplier get(long companyId, UUID supplierId) {
        return repository.findByCompanyIdAndId(companyId, supplierId).orElseThrow(SupplierService::notFound);
    }

    /**
     * Bloquea la fila y aplica concurrencia optimista con la versión que leyó el cliente. Un guardado sin cambios no
     * escribe ni sube la versión. El flush inmediato detecta aquí un documento registrado a la vez por otra transacción
     * y deja la versión y la fecha nuevas en la entidad devuelta.
     */
    @Transactional
    public Supplier update(UpdateSupplierCommand command) {
        var values = command.values();
        var supplier = repository.findByCompanyIdAndIdForUpdate(command.companyId(), command.supplierId())
            .orElseThrow(SupplierService::notFound);
        if (supplier.getVersion() != command.expectedVersion()) {
            throw new ServiceException(ErrorCode.ALREADY_EXISTS, VERSION_CONFLICT);
        }
        if (values.taxId() != null && repository.existsByCompanyIdAndTaxIdAndIdNot(command.companyId(), values.taxId(),
                command.supplierId())) {
            throw new ServiceException(ErrorCode.ALREADY_EXISTS, DUPLICATE_TAX_ID);
        }
        supplier.update(values);
        try {
            return repository.saveAndFlush(supplier);
        } catch (DataIntegrityViolationException e) {
            throw new ServiceException(ErrorCode.ALREADY_EXISTS, DUPLICATE_TAX_ID);
        }
    }

    /**
     * Lo que se le debe al proveedor en cuentas por pagar de los tipos {@code visible}; {@code null} si no puede ver
     * ninguno.
     */
    @Transactional(readOnly = true)
    public BigDecimal outstanding(long companyId, UUID supplierId, Set<PurchaseType> visible) {
        return outstanding(companyId, List.of(supplierId), visible).apply(supplierId);
    }

    /** Una sola consulta para toda la página. */
    private Function<UUID, BigDecimal> outstanding(long companyId, List<UUID> supplierIds, Set<PurchaseType> visible) {
        if (visible.isEmpty()) return id -> null;
        Map<UUID, BigDecimal> balances = supplierIds.isEmpty() ? Map.of()
            : purchases.outstandingBySupplier(companyId, supplierIds, visible).stream()
                .collect(Collectors.toMap(SupplierBalance::supplierId, SupplierBalance::outstanding));
        return id -> PurchaseCalculator.round2(balances.getOrDefault(id, BigDecimal.ZERO));
    }

    private static ServiceException notFound() {
        return new ServiceException(ErrorCode.NOT_FOUND, NOT_FOUND);
    }

    /**
     * Página del listado, ya convertida con {@code mapper} dentro de la transacción. El {@code id} desempata el orden
     * para que la paginación sea estable entre páginas.
     *
     * @param visible tipos de cuentas por pagar que suma el saldo; vacío ⇒ el saldo llega {@code null} a {@code mapper}
     */
    @Transactional(readOnly = true)
    public <T> PageResult<T> list(SupplierQuery query, Set<PurchaseType> visible,
            BiFunction<Supplier, BigDecimal, T> mapper) {
        Sort sort = query.sort() == SupplierSort.CREATED_AT_DESC
            ? Sort.by(Sort.Order.desc("createdAt"), Sort.Order.asc("id"))
            : Sort.by(Sort.Order.asc("name").ignoreCase(), Sort.Order.asc("id"));
        var page = repository.findAll(SupplierSpecifications.matching(query),
            PageRequest.of(query.page(), query.size(), sort));
        var balances = outstanding(query.companyId(), page.map(Supplier::getId).getContent(), visible);
        return PageResult.of(page, supplier -> mapper.apply(supplier, balances.apply(supplier.getId())));
    }
}
