package com.sanigest.billing.entity;

import com.sanigest.billing.dtos.ElectronicInvoiceResult;
import com.sanigest.billing.dtos.InvoiceMailing;
import com.sanigest.billing.dtos.InvoiceSender;
import com.sanigest.billing.enums.ElectronicDocumentType;
import com.sanigest.billing.enums.ElectronicStatus;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import org.springframework.data.domain.Persistable;

import java.time.Instant;
import java.util.UUID;

/**
 * Envío a la DGII de una factura o nota de crédito electrónica: comparte su id. En una factura guarda el correo
 * pendiente del cliente, que sale cuando la DGII la acepta: una rechazada no tiene validez y cambia de e-NCF.
 */
@Entity
@Table(name = "electronic_invoices")
public class ElectronicInvoice implements Persistable<UUID> {

    private static final int MAX_MESSAGE = 500;

    @Id
    @Column(name = "invoice_id")
    private UUID invoiceId;

    /** {@code null} en los envíos anteriores a las notas de crédito: son facturas. */
    @Enumerated(EnumType.STRING)
    @Column(name = "document_type", updatable = false, length = 20)
    private ElectronicDocumentType documentType;

    @Column(name = "company_id", nullable = false, updatable = false)
    private long companyId;

    @Column(name = "issuer_tax_id", nullable = false, length = 11)
    private String issuerTaxId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private ElectronicStatus status;

    /** Emitida con el proveedor simulado: sin validez fiscal. */
    @Column(nullable = false, updatable = false)
    private boolean simulated;

    @Column(length = MAX_MESSAGE)
    private String message;

    @Column(name = "track_id", length = 100)
    private String trackId;

    @Column(name = "security_code", length = 20)
    private String securityCode;

    @Column(name = "qr_url", length = 1000)
    private String qrUrl;

    @Column(name = "signed_at")
    private Instant signedAt;

    /** e-NCF rechazados antes del actual, separados por coma. */
    @Column(name = "rejected_ncfs", columnDefinition = "text")
    private String rejectedNcfs;

    /** Intentos seguidos sin respuesta. */
    @Column(nullable = false)
    private int attempts;

    /** Cuándo enviarla o consultarla; {@code null} con un resultado final. */
    @Column(name = "next_attempt_at")
    private Instant nextAttemptAt;

    @Column(name = "mail_to", length = 254)
    private String mailTo;

    @Column(name = "mail_company_name", length = 255)
    private String mailCompanyName;

    @Column(name = "mail_company_email", length = 254)
    private String mailCompanyEmail;

    @Column(name = "mail_footer", columnDefinition = "text")
    private String mailFooter;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    private transient boolean fresh;

    protected ElectronicInvoice() {}

    /** @param mailing correo para cuando se acepte; {@code null} si no se envía */
    public ElectronicInvoice(FiscalDocument document, String issuerTaxId, boolean simulated, InvoiceMailing mailing,
            Instant now) {
        this.invoiceId = document.getId();
        this.documentType = document instanceof CreditNote ? ElectronicDocumentType.CREDIT_NOTE
            : ElectronicDocumentType.INVOICE;
        this.companyId = document.getCompanyId();
        this.issuerTaxId = issuerTaxId;
        this.simulated = simulated;
        this.status = ElectronicStatus.PENDING;
        this.nextAttemptAt = now;
        this.createdAt = now;
        this.fresh = true;
        if (mailing != null) {
            mailTo = mailing.recipientEmail();
            mailCompanyName = mailing.sender().companyName();
            mailCompanyEmail = mailing.sender().email();
            mailFooter = mailing.sender().invoiceFooter();
        }
    }

    /** El id viene asignado: sin esto Spring Data haría {@code merge}. */
    @Override
    public boolean isNew() {
        return fresh;
    }

    @Override
    public UUID getId() {
        return invoiceId;
    }

    /** Reserva el intento: nadie más lo toma hasta {@code leaseUntil}, aunque el proceso muera a medias. */
    public void claim(Instant leaseUntil) {
        attempts++;
        nextAttemptAt = leaseUntil;
    }

    /** @param checkAt cuándo consultar de nuevo si quedó en proceso */
    public void record(ElectronicInvoiceResult result, Instant checkAt) {
        status = result.status();
        message = result.message() == null || result.message().length() <= MAX_MESSAGE ? result.message()
            : result.message().substring(0, MAX_MESSAGE);
        if (result.trackId() != null) trackId = result.trackId();
        if (result.securityCode() != null) securityCode = result.securityCode();
        if (result.qrUrl() != null) qrUrl = result.qrUrl();
        if (result.signedAt() != null) signedAt = result.signedAt();
        attempts = 0;
        nextAttemptAt = status.isFinal() ? null : checkAt;
    }

    public void postpone(String reason, Instant retryAt) {
        message = reason;
        nextAttemptAt = retryAt;
    }

    /** Vuelve a la cola tras un rechazo, ya con otro e-NCF en la factura. */
    public void resend(String rejectedNcf, Instant now) {
        if (status != ElectronicStatus.REJECTED) {
            throw new IllegalStateException("Solo se reenvía una factura rechazada");
        }
        rejectedNcfs = rejectedNcfs == null ? rejectedNcf : rejectedNcfs + "," + rejectedNcf;
        status = ElectronicStatus.PENDING;
        message = null;
        trackId = null;
        securityCode = null;
        qrUrl = null;
        signedAt = null;
        attempts = 0;
        nextAttemptAt = now;
    }

    /** Correo pendiente, una sola vez; {@code null} si no hay. */
    public InvoiceMailing takeMailing() {
        if (mailTo == null) {
            return null;
        }
        var mailing = new InvoiceMailing(mailTo, new InvoiceSender(mailCompanyName, mailCompanyEmail, true, mailFooter,
            issuerTaxId, true));
        mailTo = null;
        mailCompanyName = null;
        mailCompanyEmail = null;
        mailFooter = null;
        return mailing;
    }

    public UUID getInvoiceId() { return invoiceId; }
    public boolean isCreditNote() { return documentType == ElectronicDocumentType.CREDIT_NOTE; }
    public long getCompanyId() { return companyId; }
    public String getIssuerTaxId() { return issuerTaxId; }
    public ElectronicStatus getStatus() { return status; }
    public boolean isSimulated() { return simulated; }
    public String getMessage() { return message; }
    public String getTrackId() { return trackId; }
    public String getSecurityCode() { return securityCode; }
    public String getQrUrl() { return qrUrl; }
    public Instant getSignedAt() { return signedAt; }
    public String getRejectedNcfs() { return rejectedNcfs; }
    public int getAttempts() { return attempts; }
    public Instant getNextAttemptAt() { return nextAttemptAt; }

    /** Sin datos fiscales ni correos. */
    @Override
    public String toString() {
        return "ElectronicInvoice[invoiceId=" + invoiceId + ", status=" + status + "]";
    }
}
