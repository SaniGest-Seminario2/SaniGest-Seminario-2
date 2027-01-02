package com.sanigest.catalog.inventory.dtos.view;

import com.sanigest.catalog.enums.type.ProductUnit;
import com.sanigest.catalog.inventory.enums.status.StockTransferStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Goods that go from one warehouse to another.
 *
 * @param closeReason      why something is missing; {@code null} if everything arrived, like {@code adjustmentNumber}
 * @param adjustmentNumber the adjustment that took out what is missing
 * @param lineCount        its products, also in the list, where {@code lines} is empty
 */
public record StockTransfer(UUID id, long companyId, String number, UUID fromWarehouseId, UUID toWarehouseId,
        StockTransferStatus status, String notes, String closeReason, String adjustmentNumber, Instant createdAt, Instant sentAt,
        Instant receivedAt, long version, int lineCount, List<Line> lines) {

    /**
     * @param received what has arrived so far
     * @param lot      the one it takes; {@code null}: what expires first
     * @param serials  one for each unit, if the product has serial numbers
     * @param receivedSerials those that have arrived
     */
    public record Line(UUID productId, String productName, String sku, ProductUnit unit, BigDecimal quantity, BigDecimal received,
            String lot, List<String> serials, List<String> receivedSerials) {

        /** What has not arrived. */
        public BigDecimal pending() {
            return quantity.subtract(received);
        }

        public List<String> pendingSerials() {
            return serials.stream().filter(serial -> !receivedSerials.contains(serial)).toList();
        }
    }

    public StockTransfer withLines(List<Line> lines) {
        return new StockTransfer(id, companyId, number, fromWarehouseId, toWarehouseId, status, notes, closeReason,
            adjustmentNumber, createdAt, sentAt, receivedAt, version, lines.size(), List.copyOf(lines));
    }
}
