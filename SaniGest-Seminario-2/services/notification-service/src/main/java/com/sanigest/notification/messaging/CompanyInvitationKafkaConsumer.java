package com.sanigest.notification.messaging;

import com.sanigest.contract.company.event.CompanyInvitationCreatedEvent;
import com.sanigest.messaging.kafka.contract.ConsumerOptions;
import com.sanigest.messaging.kafka.contract.IncomingRecord;
import com.sanigest.messaging.kafka.contract.MessagingService;
import com.sanigest.messaging.kafka.contract.Subscription;
import com.sanigest.notification.validation.IncomingEventValidator;
import com.sanigest.notification.exceptions.InvalidEventException;
import com.sanigest.notification.dtos.ValidatedEvent;
import com.sanigest.notification.service.InboxEventService;
import com.sanigest.notification.metrics.InboxMetrics;
import com.sanigest.notification.enums.InboxProcessingResult;
import com.sanigest.notification.exceptions.UnsupportedEventException;
import com.sanigest.notification.security.EventFingerprint;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.Objects;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import org.springframework.dao.DataIntegrityViolationException;
import com.sanigest.notification.dtos.KafkaRecordMetadata;
import com.sanigest.notification.service.RejectedMessageService;

/**
 * Consumidor de un topic de notificaciones sobre {@link MessagingService#subscribeRecords}: el de invitaciones
 * ({@code company.invitation.delivery.v1}, {@link #CONSUMER_NAME}), el de facturas emitidas
 * ({@code billing.invoice-notifications.v1}, {@link #INVOICE_CONSUMER_NAME}), el de avisos de suscripción
 * ({@code company.subscription-notifications.v1}, {@link #SUBSCRIPTION_CONSUMER_NAME}) y el de recordatorios de cobro
 * ({@code billing.collection-reminders.v1}, {@link #REMINDER_CONSUMER_NAME}). Cada uno con su validador y su
 * nombre de consumidor en el Inbox.
 * <p>
 * {@link #onRecord} se ejecuta en el hilo del consumidor de kafka-messaging, de forma secuencial por partición.
 * Si devuelve normalmente, la librería confirma {@code offset + 1}; si lanza, no confirma, pausa la partición y
 * reintenta con backoff. Por eso:
 * <ul>
 *   <li>Evento válido → {@link InboxEventService#process} (transacción confirmada) → devuelve.</li>
 *   <li>Mensaje inválido (permanente) → cuarentena durable (Inbox REJECTED si es identificable) → devuelve.</li>
 *   <li>Error transitorio (PostgreSQL caído, timeout, deadlock…) o fallo al escribir la cuarentena → lanza: el
 *       offset no avanza y el registro se reintenta sin descartarse.</li>
 * </ul>
 * Los logs contienen solo eventId, topic, partición, offset, resultado y códigos; nunca el payload, el correo
 * ni el material cifrado.
 */
public class CompanyInvitationKafkaConsumer implements SmartLifecycle {

    private static final Logger LOG = LoggerFactory.getLogger(CompanyInvitationKafkaConsumer.class);

    /** Consumidor lógico estable del Inbox. No cambiar: es parte de la clave de deduplicación. */
    public static final String CONSUMER_NAME = "notification-service:company-invitation-delivery";
    /** Consumidor lógico de las facturas emitidas. No cambiar: es parte de la clave de deduplicación. */
    public static final String INVOICE_CONSUMER_NAME = "notification-service:invoice-issued";
    /** Consumidor lógico de los avisos de suscripción. No cambiar: es parte de la clave de deduplicación. */
    public static final String SUBSCRIPTION_CONSUMER_NAME = "notification-service:subscription-notice";

    /** Consumidor lógico de los recordatorios de cobro. No cambiar: es parte de la clave de deduplicación. */
    public static final String REMINDER_CONSUMER_NAME = "notification-service:collection-reminder";

    static final String PERSISTENCE_REJECTED = "PERSISTENCE_REJECTED";
    static final String NO_HANDLER = "NO_HANDLER";

    private final MessagingService messaging;
    private final String consumerName;
    private final IncomingEventValidator validator;
    private final InboxEventService inbox;
    private final RejectedMessageService quarantine;
    private final InboxMetrics metrics;
    private final String topic;
    private final ConsumerOptions options;
    private final Clock clock;
    private Subscription subscription;

    public CompanyInvitationKafkaConsumer(MessagingService messaging, IncomingEventValidator validator,
                                          InboxEventService inbox, RejectedMessageService quarantine,
                                          InboxMetrics metrics, String topic, ConsumerOptions options, Clock clock) {
        this(CONSUMER_NAME, CompanyInvitationCreatedEvent.EVENT_TYPE, CompanyInvitationCreatedEvent.EVENT_VERSION,
            messaging, validator, inbox, quarantine, metrics, topic, options, clock);
    }

    /**
     * @param requiredEventType    tipo que debe tener handler al arrancar
     * @param requiredEventVersion su versión
     */
    public CompanyInvitationKafkaConsumer(String consumerName, String requiredEventType, int requiredEventVersion,
                                          MessagingService messaging, IncomingEventValidator validator,
                                          InboxEventService inbox, RejectedMessageService quarantine,
                                          InboxMetrics metrics, String topic, ConsumerOptions options, Clock clock) {
        this.consumerName = Objects.requireNonNull(consumerName, "consumerName");
        this.messaging = Objects.requireNonNull(messaging, "messaging");
        this.validator = Objects.requireNonNull(validator, "validator");
        this.inbox = Objects.requireNonNull(inbox, "inbox");
        this.quarantine = Objects.requireNonNull(quarantine, "quarantine");
        this.metrics = Objects.requireNonNull(metrics, "metrics");
        this.topic = Objects.requireNonNull(topic, "topic");
        this.options = Objects.requireNonNull(options, "options");
        this.clock = Objects.requireNonNull(clock, "clock");
        if (!inbox.supports(requiredEventType, requiredEventVersion)) {
            throw new IllegalStateException("No hay handler registrado para " + requiredEventType + ".v"
                + requiredEventVersion);
        }
    }

    /**
     * Procesa un registro. Devolver normalmente significa "resuelto de forma durable" (procesado, duplicado o en
     * cuarentena): solo entonces se confirma el offset.
     */
    public void onRecord(IncomingRecord record) {
        long start = System.nanoTime();
        metrics.received();
        var metadata = metadata(record);
        ValidatedEvent event;
        try {
            event = validator.validate(record.value(), record.header(MessagingService.EVENT_ID_HEADER));
        } catch (InvalidEventException invalid) {
            rejectInvalid(invalid, metadata, start);
            return;
        }
        InboxProcessingResult result;
        try {
            result = inbox.process(event, metadata);
        } catch (UnsupportedEventException e) {
            quarantined(metadata, NO_HANDLER, event, start);
            return;
        } catch (DataIntegrityViolationException e) {
            // Restricción de la base incumplida de forma determinista: reintentar no la resolvería.
            quarantined(metadata, PERSISTENCE_REJECTED, event, start);
            return;
        } catch (RuntimeException e) {
            metrics.failure(e);
            LOG.warn("Fallo transitorio procesando eventId {} en {}: {}. Offset no confirmado; se reintentará",
                event.eventId(), metadata.coordinates(), e.getClass().getSimpleName());
            throw e;
        }
        metrics.result(result, elapsed(start));
        switch (result) {
            case PROCESSED -> LOG.info("Evento {} v{} procesado: eventId {} en {}", event.eventType(),
                event.eventVersion(), event.eventId(), metadata.coordinates());
            case DUPLICATE -> LOG.info("Evento duplicado ignorado: eventId {} en {}", event.eventId(), metadata.coordinates());
            case REJECTED -> LOG.warn("Evento previamente rechazado: eventId {} en {}", event.eventId(), metadata.coordinates());
            case CONFLICT -> metrics.rejected(InboxEventService.EVENT_ID_CONFLICT);
        }
    }

    private void rejectInvalid(InvalidEventException invalid, KafkaRecordMetadata metadata, long start) {
        try {
            if (invalid.identified() != null) {
                InboxProcessingResult result = inbox.reject(invalid.identified(), invalid.code(), metadata);
                metrics.result(result, elapsed(start));
            } else {
                quarantine.quarantine(metadata, invalid.code(), invalid.eventId(), null);
            }
        } catch (RuntimeException e) {
            metrics.failure(e);
            LOG.warn("No se pudo registrar en cuarentena el mensaje de {} ({}): {}. Offset no confirmado",
                metadata.coordinates(), invalid.code(), e.getClass().getSimpleName());
            throw e;
        }
        metrics.rejected(invalid.code());
        LOG.warn("Mensaje rechazado en {}: {} (eventId {}). Registrado en cuarentena", metadata.coordinates(),
            invalid.code(), invalid.eventId());
    }

    private void quarantined(KafkaRecordMetadata metadata, String code, ValidatedEvent event, long start) {
        try {
            quarantine.quarantine(metadata, code, event.eventId(), event.fingerprint());
        } catch (RuntimeException e) {
            metrics.failure(e);
            throw e;
        }
        metrics.rejected(code);
        metrics.result(InboxProcessingResult.REJECTED, elapsed(start));
        LOG.error("Evento {} en {} rechazado de forma permanente ({}). Registrado en cuarentena", event.eventId(),
            metadata.coordinates(), code);
    }

    private KafkaRecordMetadata metadata(IncomingRecord record) {
        String value = record.value();
        return new KafkaRecordMetadata(consumerName, record.topic(), record.partition(), record.offset(),
            record.timestamp(), clock.instant(), value == null ? null : EventFingerprint.sha256Hex(value),
            value == null ? 0 : value.getBytes(StandardCharsets.UTF_8).length);
    }

    private static Duration elapsed(long start) {
        return Duration.ofNanos(System.nanoTime() - start);
    }

    @Override
    public synchronized void start() {
        if (subscription == null) {
            subscription = messaging.subscribeRecords(topic, options, this::onRecord);
            LOG.info("Consumidor {} suscrito a {}", consumerName, topic);
        }
    }

    /** Deja de recibir, espera (acotado) el registro en curso y cierra el consumidor. No confirma nada pendiente. */
    @Override
    public synchronized void stop() {
        if (subscription != null) {
            subscription.close();
            subscription = null;
            LOG.info("Consumidor {} detenido", consumerName);
        }
    }

    @Override
    public synchronized boolean isRunning() {
        return subscription != null;
    }
}
