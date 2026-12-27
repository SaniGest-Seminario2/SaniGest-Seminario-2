package com.sanigest.catalog.messaging;

import com.sanigest.catalog.repository.ProductRepository;
import com.sanigest.contract.inventory.event.ProductCostEvent;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Carga inicial: al arrancar registra en el outbox el costo de los productos anteriores a {@link ProductCostOutbox}. Uno
 * nuevo guarda su evento al crearse, así que después de la primera vez no encuentra nada. Un fallo no impide arrancar: se
 * reintenta en el siguiente arranque.
 */
@Component
public class ProductCostBackfill {

    static final int BATCH = 200;
    private static final Logger log = LoggerFactory.getLogger(ProductCostBackfill.class);

    private final ProductRepository products;
    private final ProductCostOutbox outbox;
    private final TransactionTemplate transaction;

    public ProductCostBackfill(ProductRepository products, ProductCostOutbox outbox,
            PlatformTransactionManager transactionManager) {
        this.products = products;
        this.outbox = outbox;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    @EventListener(ApplicationReadyEvent.class)
    public void onReady() {
        try {
            int total = run();
            if (total > 0) log.info("Costos de productos anteriores registrados en el outbox: {}", total);
        } catch (RuntimeException e) {
            log.warn("No se completó la carga inicial de costos de productos ({}); se reintentará al arrancar",
                e.getClass().getSimpleName());
        }
    }

    /** Por lotes, cada uno en su transacción. Devuelve cuántos registró. */
    public int run() {
        int total = 0;
        int done;
        do {
            done = transaction.execute(status -> {
                var pending = products.findWithoutCostEvent(ProductCostEvent.AGGREGATE_TYPE, BATCH);
                pending.forEach(outbox::recorded);
                return pending.size();
            });
            total += done;
        } while (done == BATCH);
        return total;
    }
}
