package com.sanigest.billing.service;

import com.sanigest.billing.enums.category.MovementCategory;
import com.sanigest.billing.repository.SupplierPaymentMovementRepository;
import com.sanigest.contract.purchasing.event.PurchaseRecordedEvent;
import com.sanigest.contract.purchasing.event.SupplierPaymentRegisteredEvent;
import com.sanigest.contract.purchasing.event.SupplierPaymentRegisteredEvent.NoteKind;

import java.time.Clock;
import java.util.EnumSet;
import java.util.Set;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Local copy of the supplier payments, the cash purchases and the money moved by supplier notes
 * ({@code supplier_payment_movements}), which belong to Purchasing Service and arrive over Kafka. Purchasing does not check the account: one that does not belong to
 * the company is stored as {@code null} (unspecified). A payment is immutable: the primary key {@code payment_id} discards redeliveries.
 */
@Service
public class SupplierPaymentMovementService {

    /** Those of Purchasing Service's {@code ExpenseCategory} and {@code AssetCategory}, with the same name. */
    static final Set<MovementCategory> EXPENSES = EnumSet.range(MovementCategory.ELECTRICITY,
        MovementCategory.PROFESSIONAL_SERVICES);
    static final Set<MovementCategory> ASSETS = EnumSet.range(MovementCategory.IT_EQUIPMENT, MovementCategory.VEHICLES);

    private final SupplierPaymentMovementRepository movements;
    private final Clock clock;

    public SupplierPaymentMovementService(SupplierPaymentMovementRepository movements, Clock clock) {
        this.movements = movements;
        this.clock = clock;
    }

    /** @return {@code false} if the payment was already recorded */
    @Transactional
    public boolean apply(SupplierPaymentRegisteredEvent event) {
        var data = event.data();
        // What nobody wrote is said by the category of the movement and the number of the purchase.
        String concept = data.noteKind() != null || data.concept() == null || data.concept().isBlank() ? null : data.concept();
        return movements.add(data, categorize(data), concept, clock.instant());
    }

    /** An unknown category (newer than this service), like the other ones, is grouped under the rest. */
    static MovementCategory categorize(SupplierPaymentRegisteredEvent.Data data) {
        if (data.noteKind() == NoteKind.CREDIT) {
            return data.purchaseType() == PurchaseRecordedEvent.Type.ASSET ? MovementCategory.ASSET_REFUND
                : MovementCategory.SUPPLIER_REFUND;
        }
        return switch (data.purchaseType()) {
            case PURCHASE -> MovementCategory.GOODS_PURCHASE;
            case EXPENSE -> findByName(EXPENSES, data.expenseCategory(), MovementCategory.OTHER_OPERATING_EXPENSE);
            case ASSET -> findByName(ASSETS, data.assetCategory(), MovementCategory.OTHER_ASSET);
        };
    }

    private static MovementCategory findByName(Set<MovementCategory> known, String name, MovementCategory rest) {
        return known.stream().filter(category -> category.name().equals(name)).findFirst().orElse(rest);
    }

    /** Stores the coordinates of an invalid message for review. Repeating it does nothing. */
    @Transactional
    public void quarantineMessage(String topic, int partition, long offset, String eventId, String reason) {
        movements.reject(topic, partition, offset, eventId, reason, clock.instant());
    }
}
