package com.sanigest.purchasing.worker;

import com.sanigest.contract.purchasing.event.SupplierPaymentRegisteredEvent;
import com.sanigest.purchasing.entity.Purchase;
import com.sanigest.purchasing.messaging.outbox.SupplierPaymentOutbox;
import com.sanigest.purchasing.repository.PurchaseRepository;
import com.sanigest.purchasing.repository.SupplierPaymentRepository;

import java.util.function.Function;
import java.util.function.IntSupplier;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Initial load: on startup it records in the outbox the payments and the cash purchases that have no event yet (those from
 * before {@link SupplierPaymentOutbox}). A new one stores its event in the same transaction, so after the first time it finds
 * nothing. A failure does not prevent startup: it is retried on the next startup.
 */
@Component
public class SupplierPaymentBackfill {

    static final int BATCH = 200;
    private static final Logger log = LoggerFactory.getLogger(SupplierPaymentBackfill.class);

    private final SupplierPaymentRepository payments;
    private final PurchaseRepository purchases;
    private final SupplierPaymentOutbox outbox;
    private final TransactionTemplate transaction;

    public SupplierPaymentBackfill(SupplierPaymentRepository payments, PurchaseRepository purchases,
            SupplierPaymentOutbox outbox, PlatformTransactionManager transactionManager) {
        this.payments = payments;
        this.purchases = purchases;
        this.outbox = outbox;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    @EventListener(ApplicationReadyEvent.class)
    public void onReady() {
        try {
            int total = run();
            if (total > 0) log.info("Earlier supplier payments and cash purchases recorded in the outbox: {}", total);
        } catch (RuntimeException exception) {
            log.warn("The initial load of supplier payments was not completed ({}); it will be retried on startup",
                exception.getClass().getSimpleName());
        }
    }

    /** In batches, each one in its own transaction. Returns how many it recorded. */
    public int run() {
        return run(this::publishPendingPayments) + run(this::cashPurchases);
    }

    private int run(IntSupplier batch) {
        int total = 0;
        int done;
        do {
            done = transaction.execute(status -> batch.getAsInt());
            total += done;
        } while (done == BATCH);
        return total;
    }

    private int publishPendingPayments() {
        var pending = payments.findWithoutEvent(SupplierPaymentRegisteredEvent.AGGREGATE_TYPE, BATCH);
        var documents = purchases.findAllById(pending.stream().map(supplierPayment -> supplierPayment.getPurchaseId())
            .distinct().toList())
            .stream().collect(Collectors.toMap(Purchase::getId, Function.identity()));
        pending.forEach(supplierPayment -> outbox.appendPayment(supplierPayment,
            documents.get(supplierPayment.getPurchaseId())));
        return pending.size();
    }

    private int cashPurchases() {
        var pending = purchases.findCashWithoutEvent(SupplierPaymentRegisteredEvent.CASH_PURCHASE_AGGREGATE_TYPE, BATCH);
        pending.forEach(outbox::paidInCash);
        return pending.size();
    }
}
