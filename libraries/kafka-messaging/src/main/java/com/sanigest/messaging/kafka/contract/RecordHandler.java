package com.sanigest.messaging.kafka.contract;

/**
 * Procesa un registro recibido con {@link MessagingService#subscribeRecords}.
 * <ul>
 *   <li>Si termina sin excepción, la librería confirma el offset {@code offset + 1} de forma síncrona antes de
 *       procesar el siguiente registro de esa partición. El handler debe haber hecho durable su efecto
 *       (por ejemplo, confirmado su transacción) antes de devolver el control.</li>
 *   <li>Si lanza una excepción, el offset no se confirma: la partición se pausa con backoff y el mismo registro
 *       se vuelve a entregar. Los errores permanentes (mensajes inválidos) los debe resolver el propio handler
 *       (cuarentena durable) y devolver el control normalmente; si no, la partición no avanzará.</li>
 * </ul>
 * Se invoca siempre desde el hilo del consumidor, nunca de forma concurrente para la misma suscripción.
 */
@FunctionalInterface
public interface RecordHandler {
    void handle(IncomingRecord record) throws Exception;
}
