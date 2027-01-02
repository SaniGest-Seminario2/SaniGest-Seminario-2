package com.sanigest.catalog.worker;

import com.sanigest.catalog.messaging.outbox.ProductCostOutbox;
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
 * Initial load: on startup it records in the outbox the cost of the products from before {@link ProductCostOutbox}. A new
 * one stores its event when created, so after the first time it finds nothing. A failure does not prevent startup: it is
 * retried on the next one.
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
            if (total > 0) log.info("Earlier product costs recorded in the outbox: {}", total);
        } catch (RuntimeException exception) {
            log.warn("The initial load of product costs was not completed ({}); it will be retried on startup",
                exception.getClass().getSimpleName());
        }
    }

    /** In batches, each one in its own transaction. Returns how many it recorded. */
    public int run() {
        int total = 0;
        int done;
        do {
            done = transaction.execute(status -> {
                var pending = products.findWithoutCostEvent(ProductCostEvent.AGGREGATE_TYPE, BATCH);
                pending.forEach(outbox::appendCost);
                return pending.size();
            });
            total += done;
        } while (done == BATCH);
        return total;
    }
}
