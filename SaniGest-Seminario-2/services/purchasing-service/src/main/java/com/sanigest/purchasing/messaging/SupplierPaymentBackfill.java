package com.sanigest.purchasing.messaging;

import com.sanigest.contract.purchasing.event.SupplierPaymentRegisteredEvent;
import com.sanigest.purchasing.entity.Purchase;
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
 * Carga inicial: al arrancar registra en el outbox los pagos y las compras de contado que aún no tienen evento (los
 * anteriores a {@link SupplierPaymentOutbox}). Uno nuevo guarda su evento en la misma transacción, así que después de la primera
 * vez no encuentra nada. Un fallo no impide arrancar: se reintenta en el siguiente arranque.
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
            if (total > 0) log.info("Pagos a proveedores y compras de contado anteriores registrados en el outbox: {}", total);
        } catch (RuntimeException e) {
            log.warn("No se completó la carga inicial de pagos a proveedores ({}); se reintentará al arrancar",
                e.getClass().getSimpleName());
        }
    }

    /** Por lotes, cada uno en su transacción. Devuelve cuántos registró. */
    public int run() {
        return run(this::payments) + run(this::cashPurchases);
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

    private int payments() {
        var pending = payments.findWithoutEvent(SupplierPaymentRegisteredEvent.AGGREGATE_TYPE, BATCH);
        var documents = purchases.findAllById(pending.stream().map(p -> p.getPurchaseId()).distinct().toList())
            .stream().collect(Collectors.toMap(Purchase::getId, Function.identity()));
        pending.forEach(p -> outbox.registered(p, documents.get(p.getPurchaseId())));
        return pending.size();
    }

    private int cashPurchases() {
        var pending = purchases.findCashWithoutEvent(SupplierPaymentRegisteredEvent.CASH_PURCHASE_AGGREGATE_TYPE, BATCH);
        pending.forEach(outbox::paidInCash);
        return pending.size();
    }
}
