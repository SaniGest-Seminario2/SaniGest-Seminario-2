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

Instale también la librería en el proceso de construcción de la imagen del servicio. El broker local está documentado en `infrastructure/kafka/README.md`.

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

`publish` devuelve un `CompletionStage` que se completa cuando Kafka confirma el envío o con una excepción si falla. El ID del evento se usa como clave. Para gestionar el ciclo de vida en Spring, registre `KafkaMessagingService` como bean con `destroyMethod = "close"` y suscríbase al iniciar el servicio. No cree una instancia por mensaje.

El consumidor confirma el offset después de que el manejador termina correctamente. Si falla el procesamiento o la deserialización, reintenta el mensaje y puede detener el avance de esa partición; los manejadores deben ser idempotentes porque un mensaje puede entregarse más de una vez. No hay dead-letter topic automático. Si el consumidor se detiene por un error inesperado, se registra el error y debe reiniciarse la suscripción. Cada topic se deserializa al tipo indicado, por lo que los productores y consumidores deben acordar el contrato.

Para configurar Kafka, pase un `Properties` como tercer argumento. Por ejemplo, use `auto.offset.reset=earliest` si un grupo nuevo debe leer desde el principio; el valor predeterminado de Kafka es `latest`. Las propiedades de seguridad de Kafka también se pueden pasar por este medio. La librería controla los serializadores y deserializadores y desactiva el commit automático.

## Organización

- `contract`: interfaces de eventos, manejadores, suscripciones y mensajería.
- `config`: propiedades de los clientes de Kafka.
- `producer`: serialización y publicación de eventos.
- `consumer`: consumo, confirmación y reintentos.
- `KafkaMessagingService`: fachada que coordina los componentes y su ciclo de vida.
