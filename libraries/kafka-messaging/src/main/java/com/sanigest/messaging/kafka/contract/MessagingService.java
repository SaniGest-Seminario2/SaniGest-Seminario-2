package com.sanigest.messaging.kafka.contract;

import java.util.concurrent.CompletionStage;

/**
 * Publicación y suscripción de eventos. Todas las variantes de {@code publish} devuelven un
 * {@link CompletionStage} que se completa solo cuando Kafka confirma el registro según la configuración del
 * productor ({@code acks}), o de forma excepcional si la publicación falla.
 */
public interface MessagingService extends AutoCloseable {

    /** Publica el evento serializado como JSON usando {@code event.id()} como clave de Kafka. */
    CompletionStage<Void> publish(String topic, DomainEvent event);

    /**
     * Publica el evento serializado como JSON con una clave de partición explícita. Conserva {@code event.id()}
     * en el payload y lo añade como cabecera {@value #EVENT_ID_HEADER}.
     */
    CompletionStage<Void> publish(String topic, String partitionKey, DomainEvent event);

    /**
     * Publica un evento ya serializado (por ejemplo, desde un outbox) sin volver a serializarlo: el valor del
     * registro es exactamente {@code jsonPayload}. El JSON debe ser un objeto; si no lo es, el resultado falla
     * con {@link IllegalArgumentException} y no se envía nada. {@code eventId} se añade como cabecera
     * {@value #EVENT_ID_HEADER} y no se genera ningún identificador nuevo.
     */
    CompletionStage<Void> publishSerialized(String topic, String partitionKey, String eventId, String jsonPayload);

    <T extends DomainEvent> Subscription subscribe(String topic, Class<T> eventType, EventHandler<T> handler);

    /**
     * Suscribe un {@link RecordHandler} que recibe cada registro sin deserializar y con su metadata (topic,
     * partición, offset, cabeceras). Confirma el offset solo cuando el handler termina correctamente y, ante un
     * fallo, pausa únicamente esa partición con backoff exponencial y jitter, sin bloquear el polling. El
     * consumidor se crea en su propio hilo y se reintenta si el broker no está disponible al arrancar.
     * <p>
     * Método por defecto para no romper otras implementaciones de esta interfaz; {@code KafkaMessagingService}
     * lo implementa.
     */
    default Subscription subscribeRecords(String topic, ConsumerOptions options, RecordHandler handler) {
        throw new UnsupportedOperationException("subscribeRecords no está soportado por esta implementación");
    }

    @Override void close();

    /** Cabecera Kafka con el identificador del evento (UTF-8). */
    String EVENT_ID_HEADER = "event-id";
}
