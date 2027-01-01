package com.sanigest.billing.service;

import com.sanigest.billing.dtos.report.SalesIt1;
import com.sanigest.billing.entity.It1Draft;
import com.sanigest.billing.entity.Payment;
import com.sanigest.billing.entity.embeddable.It1Entries;
import com.sanigest.billing.enums.status.InvoiceStatus;
import com.sanigest.billing.enums.type.InvoiceReceiptType;
import com.sanigest.billing.policy.SalesIt1Policy;
import com.sanigest.billing.repository.InvoiceRepository;
import com.sanigest.billing.repository.It1DraftRepository;
import com.sanigest.billing.repository.PaymentRepository;
import com.sanigest.billing.repository.query.It1SalesQuery;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.YearMonth;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Reads a month's IT-1 sales and saves its draft; the rules are in {@link SalesIt1Policy}. */
@Service
public class SalesIt1Service {

    private final It1SalesQuery query;
    private final InvoiceRepository invoices;
    private final PaymentRepository payments;
    private final It1DraftRepository drafts;
    private final Clock clock;

    public SalesIt1Service(It1SalesQuery query, InvoiceRepository invoices, PaymentRepository payments, It1DraftRepository drafts,
            Clock clock) {
        this.query = query;
        this.invoices = invoices;
        this.payments = payments;
        this.drafts = drafts;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public SalesIt1 getSales(long companyId, YearMonth month) {
        var from = month.atDay(1);
        var to = month.atEndOfMonth();
        var sales = query.findSales(companyId, from, to);
        var notes = query.findNotes(companyId, from, to);
        return new SalesIt1(month, SalesIt1Policy.countAndSum(sales, InvoiceReceiptType.CREDITO_FISCAL),
            SalesIt1Policy.countAndSum(sales, InvoiceReceiptType.CONSUMIDOR_FINAL),
            SalesIt1Policy.countAndSum(sales, InvoiceReceiptType.REGIMEN_ESPECIAL),
            SalesIt1Policy.countAndSum(sales, InvoiceReceiptType.GUBERNAMENTAL),
            SalesIt1Policy.countAndSum(notes, notesTotal -> true),
            SalesIt1Policy.countAndSum(notes, SalesIt1Policy::isLate), SalesIt1Policy.paymentForms(sales),
            SalesIt1Policy.incomeByType(sales, notes),
            SalesIt1Policy.calculateBases(query.soldLines(companyId, from, to),
                query.creditedLines(companyId, from, to)),
            payments.findWithheld(companyId, from, to).stream().map(Payment::getItbisWithheld)
                .reduce(BigDecimal.ZERO, BigDecimal::add),
            invoices.countByCompanyIdAndStatusAndIssueDateBetween(companyId, InvoiceStatus.DRAFT, from, to),
            getDraft(companyId, month), previousCredit(companyId, month));
    }

    /** @param entries already validated; they replace the previous ones */
    @Transactional
    public It1Draft save(long companyId, YearMonth month, It1Entries entries, UUID actorId) {
        var draft = drafts.findByCompanyIdAndMonth(companyId, month.toString()).orElseGet(() -> new It1Draft(companyId, month));
        draft.write(entries, actorId, clock.instant());
        return drafts.save(draft);
    }

    private BigDecimal previousCredit(long companyId, YearMonth month) {
        var previous = getDraft(companyId, month.minusMonths(1));
        return previous == null ? null : previous.getEntries().newCredit();
    }

    private It1Draft getDraft(long companyId, YearMonth month) {
        return drafts.findByCompanyIdAndMonth(companyId, month.toString()).orElse(null);
    }
}
