package com.sanigest.billing.client.provider;

import com.sanigest.billing.dtos.integration.ElectronicInvoiceDocument;
import com.sanigest.billing.dtos.result.ElectronicInvoiceResult;
import com.sanigest.billing.dtos.result.ElectronicVoidResult;
import com.sanigest.billing.entity.VoidedRange;
import com.sanigest.billing.exceptions.ElectronicProviderUnavailableException;

/**
 * Whoever signs the electronic invoice, sends it to the DGII and queries the result. Changing provider means writing
 * another implementation and choosing it in {@code billing.electronic.provider}: no other class knows about it.
 * <p>
 * Remote calls: always outside the transaction. A submission may be repeated if the response was lost, so
 * {@link #submit} must be idempotent by e-NCF.
 */
public interface ElectronicInvoiceProvider {

    /** With {@code true}, the invoices are marked as having no fiscal validity. */
    boolean simulated();

    /** @throws ElectronicProviderUnavailableException if there is no answer; it is retried later */
    ElectronicInvoiceResult submit(ElectronicInvoiceDocument document);

    /**
     * Result of a submission that was left in process ({@code document.trackId()}).
     *
     * @throws ElectronicProviderUnavailableException if there is no answer; it is retried later
     */
    ElectronicInvoiceResult checkStatus(ElectronicInvoiceDocument document);

    /**
     * Reports that some e-NCFs will not be used. It is repeated while the result is not final: it must be idempotent by
     * range.
     *
     * @throws ElectronicProviderUnavailableException if there is no answer; it is retried later
     */
    ElectronicVoidResult voidRange(VoidedRange range);
}
