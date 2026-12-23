package com.sanigest.billing.service;

import com.sanigest.billing.dtos.PageResult;
import com.sanigest.billing.dtos.SalePage;
import com.sanigest.billing.dtos.SaleQuery;
import com.sanigest.billing.entity.Invoice;
import com.sanigest.billing.enums.InvoiceStatus;
import com.sanigest.billing.repository.InvoiceRepository;
import com.sanigest.billing.repository.SaleSpecifications;
import com.sanigest.billing.repository.SaleTotalsQuery;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;

import java.util.UUID;
import java.util.function.Function;

import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Consulta de ventas: facturas emitidas, de contado o a crédito. Solo lectura y sin llamadas remotas (la autorización
 * la resuelve {@link SaleFacade}). Reutiliza la tabla y el repositorio de facturas: una venta no es otra entidad.
 */
@Service
public class SaleService {

    /** Mismo mensaje si no existe, si es de otra empresa, si es un borrador o si el id no es un UUID. */
    public static final String NOT_FOUND = "La venta no existe en la empresa";

    private final InvoiceRepository invoices;
    private final SaleTotalsQuery totals;

    public SaleService(InvoiceRepository invoices, SaleTotalsQuery totals) {
        this.invoices = invoices;
        this.totals = totals;
    }

    /** Página ya convertida dentro de la transacción, más los totales del filtro completo. Orden estable. */
    @Transactional(readOnly = true)
    public <T> SalePage<T> list(SaleQuery query, Function<Invoice, T> mapper) {
        Sort sort = switch (query.sort()) {
            case ISSUE_DATE_DESC -> Sort.by(Sort.Order.desc("issueDate"), Sort.Order.desc("number"), Sort.Order.asc("id"));
            case ISSUE_DATE_ASC -> Sort.by(Sort.Order.asc("issueDate"), Sort.Order.asc("number"), Sort.Order.asc("id"));
            case TOTAL_DESC -> Sort.by(Sort.Order.desc("total"), Sort.Order.desc("issueDate"), Sort.Order.asc("id"));
        };
        var page = invoices.findAll(SaleSpecifications.matching(query), PageRequest.of(query.page(), query.size(), sort));
        return new SalePage<>(PageResult.of(page, mapper), totals.totals(query));
    }

    @Transactional(readOnly = true)
    public <T> T get(long companyId, UUID invoiceId, Function<Invoice, T> mapper) {
        return invoices.findByCompanyIdAndId(companyId, invoiceId)
            .filter(i -> i.getStatus() == InvoiceStatus.ISSUED)
            .map(mapper)
            .orElseThrow(SaleService::notFound);
    }

    static ServiceException notFound() {
        return new ServiceException(ErrorCode.NOT_FOUND, NOT_FOUND);
    }
}
