package com.sanigest.purchasing.service;

import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.purchasing.dtos.command.ReceptionLineCommand;
import com.sanigest.purchasing.dtos.command.RegisterReceptionCommand;
import com.sanigest.purchasing.dtos.result.ReceptionResult;
import com.sanigest.purchasing.dtos.view.PurchaseReceptions;
import com.sanigest.purchasing.dtos.view.ReceptionProduct;
import com.sanigest.purchasing.entity.Purchase;
import com.sanigest.purchasing.entity.PurchaseReception;
import com.sanigest.purchasing.entity.embeddable.PurchaseReceptionLine;
import com.sanigest.purchasing.enums.status.ReceptionStatus;
import com.sanigest.purchasing.exceptions.DuplicateIdempotencyKeyException;
import com.sanigest.purchasing.exceptions.ReceptionErrors;
import com.sanigest.purchasing.mappers.AuditSnapshotMapper;
import com.sanigest.purchasing.messaging.outbox.DocumentAuditOutbox;
import com.sanigest.purchasing.messaging.outbox.PurchaseStockOutbox;
import com.sanigest.purchasing.policy.ReceptionPolicy;
import com.sanigest.purchasing.repository.PurchaseReceptionRepository;
import com.sanigest.purchasing.repository.PurchaseRepository;
import com.sanigest.purchasing.repository.sequence.ReceptionNumberSequence;
import com.sanigest.purchasing.utils.facade.ReceptionFacade;
import com.sanigest.validation.ValidationErrors;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Receipts of goods of a registered purchase. It does not authorize: {@link ReceptionFacade} does. The receipt, the
 * purchase's status and the stock movement (outbox) are saved in the same transaction.
 */
@Service
public class ReceptionService {

    private final PurchaseRepository purchases;
    private final PurchaseReceptionRepository receptions;
    private final ReceptionNumberSequence numbers;
    private final PurchaseStockOutbox stockOutbox;
    private final DocumentAuditOutbox auditOutbox;

    public ReceptionService(PurchaseRepository purchases, PurchaseReceptionRepository receptions,
            ReceptionNumberSequence numbers, PurchaseStockOutbox stockOutbox, DocumentAuditOutbox auditOutbox) {
        this.purchases = purchases;
        this.receptions = receptions;
        this.numbers = numbers;
        this.stockOutbox = stockOutbox;
        this.auditOutbox = auditOutbox;
    }

    @Transactional(readOnly = true)
    public PurchaseReceptions list(long companyId, UUID purchaseId) {
        return toReceptions(requireReceivable(purchases.findByCompanyIdAndId(companyId, purchaseId)));
    }

    /** Warehouse of the purchase to receive; empty in one from before warehouses. */
    @Transactional(readOnly = true)
    public Optional<UUID> warehouseOf(long companyId, UUID purchaseId) {
        return Optional.ofNullable(requireReceivable(purchases.findByCompanyIdAndId(companyId, purchaseId))
            .getWarehouseId());
    }

    @Transactional(readOnly = true)
    public Optional<ReceptionResult> findByIdempotencyKey(long companyId, UUID idempotencyKey) {
        return receptions.findByCompanyIdAndIdempotencyKey(companyId, idempotencyKey).map(this::toReceptionResult);
    }

    /**
     * Records the receipt with the purchase locked ({@code FOR UPDATE}): two simultaneous receipts are serialized and
     * the second one sees the new pending quantity and version, so more than what was purchased is never received. First
     * the conflict (already complete or old version, 409); then date and quantities (400).
     */
    @Transactional
    public ReceptionResult register(RegisterReceptionCommand command, UUID actorId, String actorName, LocalDate today) {
        var existing = receptions.findByCompanyIdAndIdempotencyKey(command.companyId(), command.idempotencyKey());
        if (existing.isPresent()) {
            return toReceptionResult(existing.get());
        }
        var purchase = requireReceivable(purchases.findByCompanyIdAndIdForUpdate(command.companyId(),
            command.purchaseId()));
        if (purchase.getReceptionStatus() == ReceptionStatus.COMPLETE) {
            throw new ServiceException(ErrorCode.ALREADY_EXISTS, ReceptionErrors.ALREADY_COMPLETE);
        }
        if (purchase.getVersion() != command.purchaseVersion()) {
            throw new ServiceException(ErrorCode.ALREADY_EXISTS, ReceptionErrors.VERSION_CONFLICT);
        }
        var previous = receptions.findByCompanyIdAndPurchaseIdOrderByNumberAsc(command.companyId(), purchase.getId());
        var before = PurchaseReceptions.of(purchase, previous);
        var lines = buildLines(command, before, today);

        var reception = PurchaseReception.create(purchase, numbers.next(command.companyId()), command.receptionDate(),
            command.notes(), command.warehouseId(), lines, command.idempotencyKey(), actorId, actorName);
        var all = new ArrayList<>(previous);
        all.add(reception);
        var previousStatus = AuditSnapshotMapper.ofReceptionStatus(purchase);
        purchase.applyReception(PurchaseReceptions.of(purchase, all).nothingPending());
        try {
            receptions.saveAndFlush(reception);
            purchases.saveAndFlush(purchase);
        } catch (DataIntegrityViolationException exception) {
            throw new DuplicateIdempotencyKeyException(exception);
        }
        stockOutbox.appendReception(purchase, reception, before.products());
        auditOutbox.appendReceived(previousStatus, purchase, reception, actorId);
        return new ReceptionResult(reception, PurchaseReceptions.of(purchase, all));
    }

    /** Lines to save, with the product's name in the purchase; those of each product, among all of them, within what is pending. */
    private static List<PurchaseReceptionLine> buildLines(RegisterReceptionCommand command, PurchaseReceptions current,
            LocalDate today) {
        var errors = new ValidationErrors();
        if (command.receptionDate().isAfter(today)) {
            errors.reject("receptionDate", ReceptionPolicy.DATE_IN_FUTURE);
        }
        var products = current.products().stream()
            .collect(Collectors.toMap(ReceptionProduct::productId, Function.identity()));
        var lines = new ArrayList<PurchaseReceptionLine>();
        var arrived = new HashMap<UUID, BigDecimal>();
        for (int i = 0; i < command.lines().size(); i++) {
            ReceptionLineCommand line = command.lines().get(i);
            var product = products.get(line.productId());
            if (product == null) {
                errors.reject("lines[" + i + "].productId", ReceptionPolicy.NOT_IN_PURCHASE);
            } else if (arrived.merge(line.productId(), line.quantity(), BigDecimal::add).compareTo(product.pending()) > 0) {
                errors.reject("lines[" + i + "].quantity", ReceptionPolicy.OVER_PENDING.formatted(
                    product.pending().signum() == 0 ? "0" : product.pending().stripTrailingZeros().toPlainString()));
            } else {
                lines.add(new PurchaseReceptionLine(line.productId(), product.productName(), line.quantity(),
                    line.lot(), line.expiresOn()).withSerials(line.serials()));
            }
        }
        if (errors.hasErrors()) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, errors.details());
        }
        return lines;
    }

    private ReceptionResult toReceptionResult(PurchaseReception reception) {
        return new ReceptionResult(reception, toReceptions(purchases.findByCompanyIdAndId(reception.getCompanyId(),
            reception.getPurchaseId()).orElseThrow()));
    }

    private PurchaseReceptions toReceptions(Purchase purchase) {
        return PurchaseReceptions.of(purchase, receptions.findByCompanyIdAndPurchaseIdOrderByNumberAsc(
            purchase.getCompanyId(), purchase.getId()));
    }

    private static Purchase requireReceivable(Optional<Purchase> purchase) {
        return purchase.filter(Purchase::isReceivable)
            .orElseThrow(() -> new ServiceException(ErrorCode.NOT_FOUND, ReceptionErrors.NOT_FOUND));
    }
}
