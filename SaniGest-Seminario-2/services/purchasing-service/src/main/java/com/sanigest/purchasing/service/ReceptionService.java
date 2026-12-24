package com.sanigest.purchasing.service;

import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;
import com.sanigest.purchasing.dtos.PurchaseReceptions;
import com.sanigest.purchasing.dtos.ReceptionLineCommand;
import com.sanigest.purchasing.dtos.ReceptionProduct;
import com.sanigest.purchasing.dtos.ReceptionResult;
import com.sanigest.purchasing.dtos.RegisterReceptionCommand;
import com.sanigest.purchasing.entity.Purchase;
import com.sanigest.purchasing.entity.PurchaseReception;
import com.sanigest.purchasing.entity.PurchaseReceptionLine;
import com.sanigest.purchasing.enums.ReceptionStatus;
import com.sanigest.purchasing.messaging.PurchaseStockOutbox;
import com.sanigest.purchasing.policy.ReceptionPolicy;
import com.sanigest.purchasing.repository.PurchaseReceptionRepository;
import com.sanigest.purchasing.repository.PurchaseRepository;
import com.sanigest.purchasing.repository.ReceptionNumberSequence;
import com.sanigest.validation.ValidationErrors;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Recepciones de mercancía de una compra registrada. No autoriza: lo hace {@link ReceptionFacade}. La recepción, el
 * estado de la compra y el movimiento de existencias (outbox) se guardan en la misma transacción.
 */
@Service
public class ReceptionService {

    /** Mismo mensaje si no existe, si es de otra empresa, si es un borrador, un gasto o un activo, o si el id no es un UUID. */
    public static final String NOT_FOUND = "La compra no existe en la empresa o no admite recepciones";
    static final String ALREADY_COMPLETE = "La mercancía de la compra ya se recibió completa";
    static final String VERSION_CONFLICT = "La compra cambió; revisa lo pendiente antes de registrar la recepción";

    private final PurchaseRepository purchases;
    private final PurchaseReceptionRepository receptions;
    private final ReceptionNumberSequence numbers;
    private final PurchaseStockOutbox stockOutbox;

    public ReceptionService(PurchaseRepository purchases, PurchaseReceptionRepository receptions,
            ReceptionNumberSequence numbers, PurchaseStockOutbox stockOutbox) {
        this.purchases = purchases;
        this.receptions = receptions;
        this.numbers = numbers;
        this.stockOutbox = stockOutbox;
    }

    @Transactional(readOnly = true)
    public PurchaseReceptions list(long companyId, UUID purchaseId) {
        return detail(receivable(purchases.findByCompanyIdAndId(companyId, purchaseId)));
    }

    @Transactional(readOnly = true)
    public Optional<ReceptionResult> findByIdempotencyKey(long companyId, UUID idempotencyKey) {
        return receptions.findByCompanyIdAndIdempotencyKey(companyId, idempotencyKey).map(this::result);
    }

    /**
     * Registra la recepción con la compra bloqueada ({@code FOR UPDATE}): dos recepciones simultáneas se serializan y la
     * segunda ve lo pendiente y la versión nuevos, así que nunca se recibe más de lo comprado. Primero el conflicto (ya
     * completa o versión vieja, 409); después fecha y cantidades (400).
     */
    @Transactional
    public ReceptionResult register(RegisterReceptionCommand command, UUID actorId, String actorName, LocalDate today) {
        var existing = receptions.findByCompanyIdAndIdempotencyKey(command.companyId(), command.idempotencyKey());
        if (existing.isPresent()) {
            return result(existing.get());
        }
        var purchase = receivable(purchases.findByCompanyIdAndIdForUpdate(command.companyId(), command.purchaseId()));
        if (purchase.getReceptionStatus() == ReceptionStatus.COMPLETE) {
            throw new ServiceException(ErrorCode.ALREADY_EXISTS, ALREADY_COMPLETE);
        }
        if (purchase.getVersion() != command.purchaseVersion()) {
            throw new ServiceException(ErrorCode.ALREADY_EXISTS, VERSION_CONFLICT);
        }
        var previous = receptions.findByCompanyIdAndPurchaseIdOrderByNumberAsc(command.companyId(), purchase.getId());
        var lines = lines(command, PurchaseReceptions.of(purchase, previous), today);

        var reception = PurchaseReception.create(purchase, numbers.next(command.companyId()), command.receptionDate(),
            command.notes(), lines, command.idempotencyKey(), actorId, actorName);
        var all = new ArrayList<>(previous);
        all.add(reception);
        purchase.applyReception(PurchaseReceptions.of(purchase, all).nothingPending());
        try {
            receptions.saveAndFlush(reception);
            purchases.saveAndFlush(purchase);
        } catch (DataIntegrityViolationException e) {
            throw new DuplicateIdempotencyKeyException(e);
        }
        stockOutbox.received(purchase, reception);
        return new ReceptionResult(reception, PurchaseReceptions.of(purchase, all));
    }

    /** Líneas a guardar, con el nombre del producto en la compra; cada una dentro de lo pendiente. */
    private static List<PurchaseReceptionLine> lines(RegisterReceptionCommand command, PurchaseReceptions current,
            LocalDate today) {
        var errors = new ValidationErrors();
        if (command.receptionDate().isAfter(today)) {
            errors.reject("receptionDate", ReceptionPolicy.DATE_IN_FUTURE);
        }
        var products = current.products().stream()
            .collect(Collectors.toMap(ReceptionProduct::productId, Function.identity()));
        var lines = new ArrayList<PurchaseReceptionLine>();
        for (int i = 0; i < command.lines().size(); i++) {
            ReceptionLineCommand line = command.lines().get(i);
            var product = products.get(line.productId());
            if (product == null) {
                errors.reject("lines[" + i + "].productId", ReceptionPolicy.NOT_IN_PURCHASE);
            } else if (line.quantity().compareTo(product.pending()) > 0) {
                errors.reject("lines[" + i + "].quantity", ReceptionPolicy.OVER_PENDING
                    + (product.pending().signum() == 0 ? "0" : product.pending().stripTrailingZeros().toPlainString()));
            } else {
                lines.add(new PurchaseReceptionLine(line.productId(), product.productName(), line.quantity()));
            }
        }
        if (errors.hasErrors()) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, errors.details());
        }
        return lines;
    }

    private ReceptionResult result(PurchaseReception reception) {
        return new ReceptionResult(reception, detail(purchases.findByCompanyIdAndId(reception.getCompanyId(),
            reception.getPurchaseId()).orElseThrow()));
    }

    private PurchaseReceptions detail(Purchase purchase) {
        return PurchaseReceptions.of(purchase, receptions.findByCompanyIdAndPurchaseIdOrderByNumberAsc(
            purchase.getCompanyId(), purchase.getId()));
    }

    private static Purchase receivable(Optional<Purchase> purchase) {
        return purchase.filter(Purchase::isReceivable)
            .orElseThrow(() -> new ServiceException(ErrorCode.NOT_FOUND, NOT_FOUND));
    }
}
