package com.sanigest.purchasing.service;

import com.sanigest.purchasing.dtos.Withholdable;
import com.sanigest.purchasing.dtos.WithholdingCommand;
import com.sanigest.purchasing.dtos.WithholdingRate;
import com.sanigest.purchasing.entity.Purchase;
import com.sanigest.purchasing.entity.Supplier;
import com.sanigest.purchasing.entity.SupplierNote;
import com.sanigest.purchasing.entity.SupplierPayment;
import com.sanigest.purchasing.entity.Withholding;
import com.sanigest.purchasing.enums.SupplierNoteKind;
import com.sanigest.purchasing.enums.WithholdingConcept;
import com.sanigest.purchasing.repository.SupplierNoteRepository;
import com.sanigest.purchasing.repository.SupplierPaymentRepository;
import com.sanigest.purchasing.repository.SupplierRepository;
import com.sanigest.purchasing.repository.WithholdingRates;
import com.sanigest.validation.ValidationErrors;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.function.Function;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Retenciones de ISR e ITBIS a proveedores. La empresa decide el concepto y la base; aquí se comprueba que quepan en el
 * registro y se calculan los importes con la tasa vigente en la fecha del <b>pago</b>, no la de la factura.
 */
@Service
public class WithholdingService {

    /** Norma General 02-2026: desde su emisión no se retiene lo de la 02-05 a una empresa que facturó con e-CF. */
    static final LocalDate ELECTRONIC_EXEMPTION = LocalDate.of(2026, 9, 16);
    private static final int COMPANY_TAX_ID_LENGTH = 9;

    static final String OVER_SERVICES = "Supera los servicios sin ITBIS a los que falta retenerles: ";
    static final String OVER_ITBIS = "Supera el ITBIS del que falta retener: ";
    static final String ONE_ISR_CONCEPT = "Los pagos anteriores de esta factura usaron otro concepto";
    static final String ELECTRONIC = "No se retiene: es una empresa y facturó con e-CF (Norma 02-2026)";
    static final String NO_RATE = "No hay una tasa para esa fecha";

    private final WithholdingRates rates;
    private final SupplierRepository suppliers;
    private final SupplierNoteRepository notes;
    private final SupplierPaymentRepository payments;

    public WithholdingService(WithholdingRates rates, SupplierRepository suppliers, SupplierNoteRepository notes,
            SupplierPaymentRepository payments) {
        this.rates = rates;
        this.suppliers = suppliers;
        this.notes = notes;
        this.payments = payments;
    }

    @Transactional(readOnly = true)
    public List<WithholdingRate> rates() {
        return rates.all();
    }

    /** Lo facturado con sus notas menos la base de lo ya retenido. */
    @Transactional(readOnly = true)
    public Withholdable withholdable(Purchase purchase) {
        var previous = notes.findByCompanyIdAndPurchaseIdOrderByNumberAsc(purchase.getCompanyId(), purchase.getId());
        var withheld = payments.findByCompanyIdAndPurchaseIdOrderByPaymentDateAscNumberAsc(purchase.getCompanyId(),
            purchase.getId()).stream().map(SupplierPayment::getWithholding).toList();
        return new Withholdable(
            left(purchase.getServicesAmount(), previous, SupplierNote::getServicesAmount, withheld, Withholding::getIsrBase),
            left(purchase.getItbis(), previous, SupplierNote::getItbis, withheld, Withholding::getItbisBase),
            withheld.stream().map(Withholding::getIsrConcept).filter(c -> c != null).findFirst().orElse(null),
            suppliers.findByCompanyIdAndId(purchase.getCompanyId(), purchase.getSupplierId())
                .map(Supplier::getTaxId).orElse(null));
    }

    /**
     * Retención ya calculada; vacía si no se pidió. Los problemas quedan en {@code errors}.
     *
     * @param paidOn fecha del pago: decide la tasa y si aplica la Norma 02-2026
     */
    @Transactional(readOnly = true)
    public Withholding withhold(WithholdingCommand command, Purchase purchase, LocalDate paidOn,
            ValidationErrors errors) {
        var result = new Withholding();
        if (command.isEmpty()) return result;
        var left = withholdable(purchase);
        if (command.isrConcept() != null) {
            if (left.isrConcept() != null && left.isrConcept() != command.isrConcept()) {
                errors.reject("withholding.isrConcept", ONE_ISR_CONCEPT);
            }
            within(command.isrBase(), left.isrBase(), "withholding.isrBase", OVER_SERVICES, errors);
            var rate = rate(command.isrConcept(), paidOn, "withholding.isrConcept", errors);
            result.withholdIsr(command.isrConcept(), rate, command.isrBase());
        }
        if (command.itbisConcept() != null) {
            if (command.itbisConcept().isExemptWithElectronicInvoice() && electronicCompany(purchase, left)
                    && !paidOn.isBefore(ELECTRONIC_EXEMPTION)) {
                errors.reject("withholding.itbisConcept", ELECTRONIC);
            }
            within(command.itbisBase(), left.itbisBase(), "withholding.itbisBase", OVER_ITBIS, errors);
            var rate = rate(command.itbisConcept(), paidOn, "withholding.itbisConcept", errors);
            result.withholdItbis(command.itbisConcept(), rate, command.itbisBase());
        }
        return result;
    }

    private static boolean electronicCompany(Purchase purchase, Withholdable left) {
        return purchase.getNcf() != null && purchase.getNcf().startsWith("E") && left.supplierTaxId() != null
            && left.supplierTaxId().length() == COMPANY_TAX_ID_LENGTH;
    }

    private BigDecimal rate(WithholdingConcept concept, LocalDate date, String field, ValidationErrors errors) {
        var rate = rates.on(concept, date);
        if (rate.isEmpty()) errors.reject(field, NO_RATE);
        return rate.map(WithholdingRate::rate).orElse(BigDecimal.ZERO);
    }

    private static void within(BigDecimal base, BigDecimal left, String field, String message, ValidationErrors errors) {
        if (base.compareTo(left) > 0) errors.reject(field, message + left.toPlainString());
    }

    private static BigDecimal left(BigDecimal billed, List<SupplierNote> notes, Function<SupplierNote, BigDecimal> ofNote,
            List<Withholding> withheld, Function<Withholding, BigDecimal> ofWithholding) {
        BigDecimal withNotes = notes.stream()
            .map(n -> n.getKind() == SupplierNoteKind.DEBIT ? ofNote.apply(n) : ofNote.apply(n).negate())
            .reduce(billed, BigDecimal::add);
        return withheld.stream().map(ofWithholding).reduce(withNotes, BigDecimal::subtract).max(BigDecimal.ZERO.setScale(2));
    }
}
