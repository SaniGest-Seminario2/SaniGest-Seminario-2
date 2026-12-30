# Kafka messaging

Librería Java reutilizable para publicar eventos JSON y suscribirse a topics de Kafka. Cada suscripción ejecuta su propio consumidor y utiliza el `group.id` configurado; los servicios con el mismo grupo comparten las particiones de cada topic.

## Instalación

Ejecute `mvn install` en `libraries/kafka-messaging` y agregue al servicio:

```xml
<dependency>
    <groupId>com.sanigest</groupId>
    <artifactId>kafka-messaging</artifactId>
    <version>0.1.0-SNAPSHOT</version>
</dependency>
```

Instale también la librería en el proceso de construcción de la imagen del servicio. El broker local se describe en [Broker](#broker).

## Uso

Defina los contratos de eventos compartidos entre productor y consumidor. Cada tipo debe implementar `DomainEvent` y ser compatible con Jackson:

```java
import com.sanigest.messaging.kafka.contract.DomainEvent;
import java.time.Instant;

public record CompanyCreatedEvent(String id, String type, Instant timestamp,
                                  String version, CompanyData data) implements DomainEvent {}
public record CompanyData(String companyId, String name) {}
```

```java
import com.sanigest.messaging.kafka.KafkaMessagingService;
import com.sanigest.messaging.kafka.contract.Subscription;

var messaging = new KafkaMessagingService("localhost:9092", "company-consumers");
Subscription subscription = messaging.subscribe("company.created", CompanyCreatedEvent.class,
    event -> System.out.println(event.data().name()));

messaging.publish("company.created", event)
    .whenComplete((ignored, error) -> {
        if (error != null) error.printStackTrace();
    });

// Al terminar la aplicación:
subscription.close();
messaging.close();
```

`publish` devuelve un `CompletionStage` que se completa cuando Kafka confirma el envío o con una excepción si falla. El ID del evento se usa como clave. Hay dos variantes:

- `publish(topic, partitionKey, event)`: usa una clave de partición explícita.
- `publishSerialized(topic, partitionKey, eventId, json)`: publica un JSON ya serializado, por ejemplo desde un outbox, sin volver a serializarlo. El JSON debe ser un objeto; si no lo es, falla con `IllegalArgumentException` y no envía nada.

Las dos añaden la cabecera `event-id` y no generan identificadores nuevos. Las publicaciones no se serializan entre hilos: el productor es único y thread-safe. El constructor con `closeTimeout` acota la espera de `close()`. Para gestionar el ciclo de vida en Spring, registre `KafkaMessagingService` como bean con `destroyMethod = "close"` y suscríbase al iniciar el servicio. No cree una instancia por mensaje.

El consumidor confirma el offset después de que el manejador termina correctamente. Si falla el procesamiento o la deserialización, reintenta el mensaje y puede detener el avance de esa partición; los manejadores deben ser idempotentes porque un mensaje puede entregarse más de una vez. No hay dead-letter topic automático. Si el consumidor se detiene por un error inesperado, se registra el error y debe reiniciarse la suscripción. Cada topic se deserializa al tipo indicado, por lo que los productores y consumidores deben acordar el contrato.

Para configurar Kafka, pase un `Properties` como tercer argumento. Por ejemplo, use `auto.offset.reset=earliest` si un grupo nuevo debe leer desde el principio; el valor predeterminado de Kafka es `latest`. Las propiedades de seguridad de Kafka también se pueden pasar por este medio. La librería controla los serializadores y deserializadores y desactiva el commit automático.

Limitaciones conocidas de `subscribe` (se mantienen por compatibilidad):
- reintenta indefinidamente cada segundo y retrocede todas las particiones asignadas;
- deserializa a una clase fija antes de llamar al manejador, así que un mensaje que no encaja se reintenta para siempre;
- puede registrar el mensaje de excepción de Jackson.

Para consumidores que deben validar el contenido o aplicar Inbox Pattern, use `subscribeRecords`.

## Consumo de registros sin deserializar: `subscribeRecords`

```java
var messaging = KafkaMessagingService.forConsumers("kafka:19092", "mi-grupo-v1", properties); // sin productor
Subscription s = messaging.subscribeRecords("mi.topic.v1", ConsumerOptions.defaults(), record -> {
    // record: topic, partition, offset, key, value (String), timestamp, headers
    procesarEnTransaccion(record);   // devolver = resuelto de forma durable
});
```

- **Contrato del `RecordHandler`:**
  - si **devuelve**, la librería confirma `offset + 1` con `commitSync`, solo para ese registro;
  - si **lanza**, no confirma: hace `seek` al registro, **pausa solo esa partición** y la reanuda tras un backoff exponencial con *equal jitter*, entre `initialBackoff` y `maxBackoff`;
  - nunca se confirma un offset posterior a uno pendiente de la misma partición, y las demás particiones siguen avanzando;
  - el manejador decide qué es permanente (devolver tras registrarlo) y qué es transitorio (lanzar).
- **`ConsumerOptions`:** `(pollTimeout, initialBackoff, maxBackoff, maxImmediateAttempts, closeTimeout)`. `defaults()` vale 500 ms, 1 s, 30 s, 3 y 10 s. Al llegar a `maxImmediateAttempts` se registra un SEVERE y después uno cada 10 intentos; el registro no se descarta nunca.
- **Hilo y conexión:**
  - cada suscripción tiene un hilo propio (`kafka-records-<topic>`);
  - el `KafkaConsumer` se crea dentro de ese hilo y, si el broker no está disponible, reintenta con backoff, de modo que el servicio puede arrancar sin Kafka;
  - un fallo de `poll` también espera con backoff.
- **Rebalances:** al revocar o perder particiones se descarta su estado de reintento.
- **Cierre:** `close()` detiene el bucle, espera de forma acotada a que termine el registro en curso (que se confirma si tuvo éxito) y cierra el consumidor con `closeTimeout`. No usa `wakeup`.
- **Logs:** solo topic, partición, offset, intento y nombre simple de la excepción. Nunca la clave, el valor, las cabeceras ni mensajes de excepción. `IncomingRecord.toString()` tampoco los incluye.
- **Sin productor:** `forConsumers(bootstrap, groupId, properties)` crea la fachada sin productor. En ella, `publish*` devuelve un `CompletionStage` fallido (`IllegalStateException`).
- **Compatibilidad:** `MessagingService.subscribeRecords` es un método `default` que lanza `UnsupportedOperationException`, de modo que las implementaciones existentes de la interfaz siguen compilando.

## Broker

The local broker and its topics are defined in `compose.yml` (services `kafka` and `kafka-init`). That file is the source of truth for topic names, partitions and retention.

- Inside Compose, connect to `kafka:19092`.
- From the host machine, connect to `localhost:9092`. Change the port with `KAFKA_PORT` in `.env`.
- Access is PLAINTEXT, without authentication or encryption. This single-node setup is for local development only.

Production also needs:

- TLS and SASL.
- ACLs per topic. `company.invitation.delivery.v1` carries encrypted tokens: restrict it to its authorized consumer.
- `auto.create.topics.enable=false`.
- `replication.factor >= 3` and `min.insync.replicas >= 2`, so that `acks=all` offers real durability.

## Organización

- `contract`: interfaces de eventos, manejadores, suscripciones y mensajería.
- `config`: propiedades de los clientes de Kafka.
- `producer`: serialización y publicación de eventos.
- `consumer`: consumo, confirmación y reintentos (`KafkaRecordSubscription` para `subscribeRecords`).
- `KafkaMessagingService`: fachada que coordina los componentes y su ciclo de vida.
