package com.sanigest.billing.service;

import com.sanigest.billing.dtos.ImportResult;
import com.sanigest.billing.dtos.InvoiceCustomer;
import com.sanigest.billing.dtos.OpeningReceivable;
import com.sanigest.billing.entity.Invoice;
import com.sanigest.billing.enums.InvoiceStatus;
import com.sanigest.billing.repository.InvoiceRepository;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Saldos iniciales: lo que los clientes ya debían al empezar a usar SaniGest. Se guardan junto a las facturas
 * ({@link InvoiceStatus#OPENING_BALANCE}) para que se cobren igual, pero no son ventas: no usan NCF ni el límite del plan,
 * ni publican eventos.
 */
@Service
public class OpeningReceivableService {

    static final String NOT_FOUND = "El saldo inicial no existe en la empresa";
    static final String HAS_PAYMENTS = "El saldo inicial ya tiene cobros y no se puede eliminar";

    private final InvoiceRepository invoices;

    public OpeningReceivableService(InvoiceRepository invoices) {
        this.invoices = invoices;
    }

    /**
     * Registra las filas en una transacción, omitiendo las que ya existen: el mismo número del mismo cliente. Las
     * importaciones de una empresa se serializan: repetir una que aún no terminó tampoco duplica.
     *
     * @param customers    el de cada fila, en el mismo orden
     * @param validateOnly comprueba sin registrar nada
     */
    @Transactional
    public ImportResult importAll(long companyId, List<OpeningReceivable> rows, List<InvoiceCustomer> customers, UUID actorId,
            boolean validateOnly) {
        if (!validateOnly) invoices.lock("import-opening-receivables-" + companyId);
        var seen = invoices.findByStatusAndNumbers(companyId, InvoiceStatus.OPENING_BALANCE,
                rows.stream().map(row -> row.number().toLowerCase(Locale.ROOT)).toList())
            .stream().map(i -> key(i.getCustomerId(), i.getNumber())).collect(Collectors.toSet());
        var existing = new ArrayList<Integer>();
        var added = new ArrayList<Invoice>();
        for (int i = 0; i < rows.size(); i++) {
            if (seen.add(key(customers.get(i).id(), rows.get(i).number()))) {
                added.add(Invoice.openingBalance(companyId, rows.get(i), customers.get(i), actorId));
            } else {
                existing.add(i);
            }
        }
        if (!validateOnly) invoices.saveAllAndFlush(added);
        return new ImportResult(added.size(), existing);
    }

    /** Con la fila bloqueada: un cobro simultáneo la impide o, si llega después, ya no la encuentra. */
    @Transactional
    public void delete(long companyId, UUID invoiceId) {
        var invoice = invoices.findByCompanyIdAndIdForUpdate(companyId, invoiceId).filter(Invoice::isOpeningBalance)
            .orElseThrow(() -> new ServiceException(ErrorCode.NOT_FOUND, NOT_FOUND));
        if (invoice.getCollected().signum() != 0) throw new ServiceException(ErrorCode.ALREADY_EXISTS, HAS_PAYMENTS);
        invoices.delete(invoice);
    }

    private static String key(UUID customerId, String number) {
        return customerId + "|" + number.toLowerCase(Locale.ROOT);
    }
}
