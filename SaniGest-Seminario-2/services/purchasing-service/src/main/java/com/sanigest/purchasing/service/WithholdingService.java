package com.sanigest.purchasing.service;

import com.sanigest.purchasing.dtos.command.WithholdingCommand;
import com.sanigest.purchasing.dtos.view.Withholdable;
import com.sanigest.purchasing.dtos.view.WithholdingRate;
import com.sanigest.purchasing.entity.Purchase;
import com.sanigest.purchasing.entity.Supplier;
import com.sanigest.purchasing.entity.SupplierNote;
import com.sanigest.purchasing.entity.SupplierPayment;
import com.sanigest.purchasing.entity.embeddable.Withholding;
import com.sanigest.purchasing.enums.category.WithholdingConcept;
import com.sanigest.purchasing.enums.type.SupplierNoteKind;
import com.sanigest.purchasing.exceptions.WithholdingErrors;
import com.sanigest.purchasing.repository.SupplierNoteRepository;
import com.sanigest.purchasing.repository.SupplierPaymentRepository;
import com.sanigest.purchasing.repository.SupplierRepository;
import com.sanigest.purchasing.repository.WithholdingRateRepository;
import com.sanigest.validation.ValidationErrors;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.function.Function;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * ISR and ITBIS withholdings from suppliers. The company decides the concept and the base; here it is checked that they
 * fit in the document and the amounts are calculated with the rate in effect on the <b>payment</b>'s date, not the
 * invoice's.
 */
@Service
public class WithholdingService {

    /** Norma General 02-2026: since it was issued, what 02-05 says is not withheld from a company that invoiced with an e-CF. */
    static final LocalDate ELECTRONIC_EXEMPTION = LocalDate.of(2026, 9, 16);
    private static final int COMPANY_TAX_ID_LENGTH = 9;

    private final WithholdingRateRepository rates;
    private final SupplierRepository suppliers;
    private final SupplierNoteRepository notes;
    private final SupplierPaymentRepository payments;

    public WithholdingService(WithholdingRateRepository rates, SupplierRepository suppliers,
        SupplierNoteRepository notes,
            SupplierPaymentRepository payments) {
        this.rates = rates;
        this.suppliers = suppliers;
        this.notes = notes;
        this.payments = payments;
    }

    @Transactional(readOnly = true)
    public List<WithholdingRate> listRates() {
        return rates.findAll();
    }

    /** What was invoiced with its notes minus the base of what was already withheld. */
    @Transactional(readOnly = true)
    public Withholdable calculateWithholdable(Purchase purchase) {
        var previous = notes.findByCompanyIdAndPurchaseIdOrderByNumberAsc(purchase.getCompanyId(), purchase.getId());
        var withheld = payments.findByCompanyIdAndPurchaseIdOrderByPaymentDateAscNumberAsc(purchase.getCompanyId(),
            purchase.getId()).stream().map(SupplierPayment::getWithholding).toList();
        return new Withholdable(
            remainingBase(purchase.getServicesAmount(), previous, SupplierNote::getServicesAmount, withheld,
                Withholding::getIsrBase),
            remainingBase(purchase.getItbis(), previous, SupplierNote::getItbis, withheld, Withholding::getItbisBase),
            withheld.stream().map(Withholding::getIsrConcept).filter(withholdingConcept -> withholdingConcept != null)
            .findFirst().orElse(null),
            suppliers.findByCompanyIdAndId(purchase.getCompanyId(), purchase.getSupplierId())
                .map(Supplier::getTaxId).orElse(null));
    }

    /**
     * Withholding already calculated; empty if it was not requested. The problems are left in
     * {@code errors}.
     *
     * @param paidOn payment date: it decides the rate and whether Norma 02-2026 applies
     */
    @Transactional(readOnly = true)
    public Withholding createWithholding(WithholdingCommand command, Purchase purchase, LocalDate paidOn,
            ValidationErrors errors) {
        var result = new Withholding();
        if (command.isEmpty()) return result;
        var left = calculateWithholdable(purchase);
        if (command.isrConcept() != null) {
            if (left.isrConcept() != null && left.isrConcept() != command.isrConcept()) {
                errors.reject("withholding.isrConcept", WithholdingErrors.ONE_ISR_CONCEPT);
            }
            requireWithin(command.isrBase(), left.isrBase(), "withholding.isrBase", WithholdingErrors.OVER_SERVICES,
                errors);
            var rate = findRate(command.isrConcept(), paidOn, "withholding.isrConcept", errors);
            result.withholdIsr(command.isrConcept(), rate, command.isrBase());
        }
        if (command.itbisConcept() != null) {
            if (command.itbisConcept().isExemptWithElectronicInvoice() && electronicCompany(purchase, left)
                    && !paidOn.isBefore(ELECTRONIC_EXEMPTION)) {
                errors.reject("withholding.itbisConcept", WithholdingErrors.ELECTRONIC);
            }
            requireWithin(command.itbisBase(), left.itbisBase(), "withholding.itbisBase", WithholdingErrors.OVER_ITBIS,
                errors);
            var rate = findRate(command.itbisConcept(), paidOn, "withholding.itbisConcept", errors);
            result.withholdItbis(command.itbisConcept(), rate, command.itbisBase());
        }
        return result;
    }

    private static boolean electronicCompany(Purchase purchase, Withholdable left) {
        return purchase.getNcf() != null && purchase.getNcf().startsWith("E") && left.supplierTaxId() != null
            && left.supplierTaxId().length() == COMPANY_TAX_ID_LENGTH;
    }

    private BigDecimal findRate(WithholdingConcept concept, LocalDate date, String field, ValidationErrors errors) {
        var rate = rates.findInForce(concept, date);
        if (rate.isEmpty()) errors.reject(field, WithholdingErrors.NO_RATE);
        return rate.map(WithholdingRate::rate).orElse(BigDecimal.ZERO);
    }

    private static void requireWithin(BigDecimal base, BigDecimal left, String field, String message,
        ValidationErrors errors) {
        if (base.compareTo(left) > 0) errors.reject(field, message.formatted(left.toPlainString()));
    }

    private static BigDecimal remainingBase(BigDecimal billed, List<SupplierNote> notes,
        Function<SupplierNote, BigDecimal> ofNote,
            List<Withholding> withheld, Function<Withholding, BigDecimal> ofWithholding) {
        BigDecimal withNotes = notes.stream()
            .map(supplierNote -> supplierNote.getKind() == SupplierNoteKind.DEBIT ? ofNote.apply(supplierNote)
                : ofNote.apply(supplierNote).negate())
            .reduce(billed, BigDecimal::add);
        return withheld.stream().map(ofWithholding).reduce(withNotes, BigDecimal::subtract).max(BigDecimal.ZERO.setScale(2));
    }
}
