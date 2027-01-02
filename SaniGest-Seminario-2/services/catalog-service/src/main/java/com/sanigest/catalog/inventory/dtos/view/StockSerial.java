package com.sanigest.catalog.inventory.dtos.view;

import com.sanigest.catalog.inventory.enums.status.SerialStatus;

import java.time.LocalDate;
import java.util.UUID;

/**
 * A serial number and what is known about it.
 *
 * @param warehouseId    {@code null} if it is not in stock, or if it is between two warehouses
 * @param purchase       the last one that brought it; {@code null} if it entered with a count
 * @param sale           the invoice that took it; {@code null} if no customer has it
 * @param customerId     of Customer Service; {@code null} without a sale, and in a sale without a customer
 * @param warrantyUntil  the last day covered; {@code null} without a sale, and if the product had no warranty when it was sold
 */
public record StockSerial(UUID productId, String productName, String sku, String serial, SerialStatus status, UUID warehouseId,
        Reference purchase, Reference sale, UUID customerId, LocalDate warrantyUntil) {

    public record Reference(UUID id, String number) {

        /** @return {@code null} without a document */
        public static Reference of(UUID id, String number) {
            return id == null ? null : new Reference(id, number);
        }
    }
}
