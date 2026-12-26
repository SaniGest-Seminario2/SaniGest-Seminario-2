package com.sanigest.billing.service;

import com.sanigest.billing.config.BusinessCalendar;
import com.sanigest.billing.dtos.Report607;
import com.sanigest.billing.dtos.Report608;
import com.sanigest.billing.entity.Invoice;
import com.sanigest.billing.entity.Payment;
import com.sanigest.billing.enums.InvoiceStatus;
import com.sanigest.billing.policy.Report607Policy;
import com.sanigest.billing.repository.CreditNoteRepository;
import com.sanigest.billing.repository.InvoiceRepository;
import com.sanigest.billing.repository.PaymentRepository;
import com.sanigest.billing.repository.VoidedRangeRepository;

import java.time.YearMonth;
import java.time.ZoneId;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Lee lo que afecta al 607 y al 608 de un mes; las reglas del 607 están en {@link Report607Policy}. */
@Service
public class SalesTaxReportService {

    private static final String TRADITIONAL = "B";
    private static final String ELECTRONIC = "E";
    private static final ZoneId ZONE = ZoneId.of(BusinessCalendar.ZONE);

    private final InvoiceRepository invoices;
    private final CreditNoteRepository notes;
    private final PaymentRepository payments;
    private final VoidedRangeRepository voids;

    public SalesTaxReportService(InvoiceRepository invoices, CreditNoteRepository notes, PaymentRepository payments,
            VoidedRangeRepository voids) {
        this.invoices = invoices;
        this.notes = notes;
        this.payments = payments;
        this.voids = voids;
    }

    @Transactional(readOnly = true)
    public Report607 sales(long companyId, YearMonth month, String companyTaxId) {
        var from = month.atDay(1);
        var to = month.atEndOfMonth();
        var found = invoices.findByCompanyIdAndStatusAndNcfStartingWithAndIssueDateBetween(companyId, InvoiceStatus.ISSUED,
            TRADITIONAL, from, to).stream().collect(Collectors.toMap(Invoice::getId, Function.identity()));
        var withheld = payments.findWithheld(companyId, from, to);
        // Facturas de otro mes, o electrónicas, en que se retuvo en este.
        var others = withheld.stream().map(Payment::getInvoiceId).collect(Collectors.toSet());
        others.removeAll(found.keySet());
        if (!others.isEmpty()) {
            // La factura de un saldo inicial la declaró otro sistema: aquí faltan los datos para reenviarla.
            for (var invoice : invoices.findByCompanyIdAndIdIn(companyId, others)) {
                if (!invoice.isOpeningBalance()) found.put(invoice.getId(), invoice);
            }
        }
        int electronic = invoices.countByCompanyIdAndStatusAndNcfStartingWithAndIssueDateBetween(companyId,
            InvoiceStatus.ISSUED, ELECTRONIC, from, to)
            + notes.countByCompanyIdAndNcfStartingWithAndIssueDateBetween(companyId, ELECTRONIC, from, to);
        return Report607Policy.build(month, companyTaxId, new Report607Policy.Source(found.values(),
            notes.findByCompanyIdAndNcfStartingWithAndIssueDateBetween(companyId, TRADITIONAL, from, to), withheld, electronic,
            invoices.countByCompanyIdAndStatusAndIssueDateBetween(companyId, InvoiceStatus.DRAFT, from, to)));
    }

    /** Por el día en que se anularon, en la zona horaria de la empresa. */
    @Transactional(readOnly = true)
    public Report608 voided(long companyId, YearMonth month, String companyTaxId) {
        var ranges = voids.findByCompanyIdAndSeriesStartingWithAndCreatedAtGreaterThanEqualAndCreatedAtLessThanOrderByCreatedAt(
            companyId, TRADITIONAL, month.atDay(1).atStartOfDay(ZONE).toInstant(),
            month.plusMonths(1).atDay(1).atStartOfDay(ZONE).toInstant());
        return new Report608(month, companyTaxId, ranges.stream().map(v -> new Report608.Range(v.getId(), v.getSeries(),
            v.getFrom(), v.getTo(), v.getCreatedAt().atZone(ZONE).toLocalDate(), v.getType(), v.getReason())).toList());
    }
}
