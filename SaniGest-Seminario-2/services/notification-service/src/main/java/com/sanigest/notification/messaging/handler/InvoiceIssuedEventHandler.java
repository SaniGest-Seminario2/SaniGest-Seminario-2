package com.sanigest.notification.messaging.handler;

import com.sanigest.contract.billing.event.InvoiceIssuedEvent;
import com.sanigest.notification.dtos.ValidatedEvent;
import com.sanigest.notification.entity.Notification;
import com.sanigest.notification.entity.NotificationPayload;
import com.sanigest.notification.enums.type.NotificationChannel;
import com.sanigest.notification.enums.type.NotificationType;
import com.sanigest.notification.metrics.InboxMetrics;
import com.sanigest.notification.repository.NotificationPayloadRepository;
import com.sanigest.notification.repository.NotificationRepository;

import java.time.Instant;

import org.springframework.stereotype.Component;

import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * {@code billing.invoice.issued} v1 → one EMAIL {@link Notification} of type INVOICE_ISSUED, PENDING and without
 * an expiration, with the invoice's snapshot as template data. It queries neither Billing nor Company Service:
 * the email shows what there was when issuing.
 */
@Component
public class InvoiceIssuedEventHandler implements IncomingEventHandler {

    public static final String TEMPLATE_KEY = "invoice-issued";
    public static final int TEMPLATE_VERSION = 1;

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final NotificationRepository notifications;
    private final NotificationPayloadRepository payloads;
    private final InboxMetrics metrics;

    public InvoiceIssuedEventHandler(NotificationRepository notifications, NotificationPayloadRepository payloads,
                                     InboxMetrics metrics) {
        this.notifications = notifications;
        this.payloads = payloads;
        this.metrics = metrics;
    }

    @Override
    public String eventType() {
        return InvoiceIssuedEvent.EVENT_TYPE;
    }

    @Override
    public int eventVersion() {
        return InvoiceIssuedEvent.EVENT_VERSION;
    }

    @Override
    public void handle(ValidatedEvent validated, Instant now) {
        var event = (InvoiceIssuedEvent) validated.payload();
        var data = event.data();
        var draft = new Notification.Draft(event.eventId(), validated.sourceService(), null, data.companyId(),
            data.invoiceId().toString(), NotificationType.INVOICE_ISSUED, NotificationChannel.EMAIL,
            data.recipientEmail(), TEMPLATE_KEY, TEMPLATE_VERSION, null);
        Notification notification = notifications.saveAndFlush(Notification.create(draft, now));
        payloads.saveAndFlush(NotificationPayload.create(notification.getId(), templateData(data), null, now));
        metrics.notificationCreated();
    }

    /** Snapshot of what the email shows. Absent optional values are not written. */
    static String templateData(InvoiceIssuedEvent.Data data) {
        ObjectNode node = JSON.createObjectNode();
        node.put("invoiceId", data.invoiceId().toString());
        node.put("companyId", data.companyId());
        node.put("number", data.number());
        putIfPresent(node, "ncf", data.ncf());
        node.put("issueDate", data.issueDate());
        putIfPresent(node, "dueDate", data.dueDate());
        node.put("paymentCondition", data.paymentCondition().name());
        node.put("subtotal", data.subtotal());
        node.put("discount", data.discount());
        node.put("itbis", data.itbis());
        putIfPresent(node, "addedTaxes", data.addedTaxes());
        node.put("total", data.total());
        node.put("customerName", data.customerName());
        node.put("recipientEmail", data.recipientEmail());
        node.put("companyName", data.companyName());
        putIfPresent(node, "companyEmail", data.companyEmail());
        putIfPresent(node, "invoiceFooter", data.invoiceFooter());
        putIfPresent(node, "companyTaxId", data.companyTaxId());
        putIfPresent(node, "language", data.language());
        if (data.electronic() != null) {
            ObjectNode seal = node.putObject("electronic");
            putIfPresent(seal, "securityCode", data.electronic().securityCode());
            putIfPresent(seal, "qrUrl", data.electronic().qrUrl());
            putIfPresent(seal, "signedAt", data.electronic().signedAt() == null ? null : data.electronic().signedAt().toString());
            seal.put("simulated", data.electronic().simulated());
        }
        return JSON.writeValueAsString(node);
    }

    private static void putIfPresent(ObjectNode node, String name, String value) {
        if (value != null) {
            node.put(name, value);
        }
    }
}
