# Outbox Publisher de Company Service

El Outbox Publisher lee los eventos de `outbox_events` (ver [company-outbox.md](company-outbox.md)) y los publica en Kafka mediante `kafka-messaging`, con entrega **at-least-once**. Usa el patrón *Polling Transactional Outbox*: cada instancia consulta PostgreSQL periódicamente y reclama eventos con `FOR UPDATE SKIP LOCKED`. No usa CDC ni Debezium.

Notification Service consume el topic con Inbox Pattern y registra las notificaciones de forma idempotente ([notification-inbox.md](notification-inbox.md)). Todavía no hay envío de correos ni aceptación de invitaciones.

## Qué significa cada estado

| Estado | Significa | No significa |
|---|---|---|
| `PENDING` | El evento está confirmado en PostgreSQL y espera su turno (o un reintento). | Que Kafka lo haya recibido. |
| `PROCESSING` | Un worker lo reclamó y tiene un lease vigente o vencido. | Que se haya publicado. |
| `PUBLISHED` | Kafka confirmó el registro según `acks=all`. | Que Notification Service lo haya procesado, ni que el correo se haya enviado. |
| `FAILED` | Agotó sus intentos o tuvo un error permanente. Queda en cuarentena. | Que esté garantizada su entrega: requiere intervención o una estrategia explícita de recuperación. |

## Componentes

```
                 ┌──────────────────────── Company Service ────────────────────────┐
 @Scheduled      │ OutboxPublisherScheduler ──► OutboxPublisher ──► executor acotado │
 fixedDelay      │                                 │   (max-concurrency hilos)        │
                 │        tx corta 1               │                   │              │
                 │  OutboxClaimService ◄───────────┘                   │ sin tx       │
                 │        │                                            ▼              │
                 │        │                              MessagingService (kafka-     │
                 │        ▼                              messaging, productor único)  │
                 │  OutboxEventRepository  ◄── tx corta 2 ── OutboxStateService       │
                 │  (+ fragmento JDBC: claim / markPublished / scheduleRetry / ...)  │
                 │  OutboxRetryPolicy · OutboxMetrics · OutboxLogThrottle            │
                 └────────┬──────────────────────────────────────────┬───────────────┘
                          ▼                                          ▼
                   PostgreSQL (outbox_events)          Kafka: company.invitation.delivery.v1
```

| Clase | Responsabilidad |
|---|---|
| `OutboxPublisherProperties` | Configuración `company.outbox.publisher.*`, validada al arrancar. |
| `CompanyKafkaProperties` / `KafkaConfiguration` | Productor Kafka con `acks=all`, idempotencia y timeouts acotados. El bean `MessagingService` es perezoso. |
| `OutboxEventRepositoryCustom(Impl)` | SQL nativo de reclamación y de actualizaciones condicionales, vía `JdbcClient`. |
| `OutboxClaimService` | Transacción de reclamación (y cuarentena de los eventos agotados). No publica. |
| `OutboxStateService` | Transacciones de resultado: `markPublished`, `scheduleRetry` y `markFailed`, condicionadas por `claimId`. |
| `OutboxRetryPolicy` | Clasificación de errores y backoff exponencial con jitter. |
| `OutboxPublisher` | Ronda de publicación, concurrencia acotada y ciclo de vida (`SmartLifecycle`). |
| `OutboxPublisherScheduler` | `@Scheduled(fixedDelay)`. Solo existe con `enabled=true`. |
| `OutboxClaimedEvent` | Copia inmutable de la fila reclamada (sin entidades JPA). `toString` sin payload. |

## Secuencia de publicación

```
Scheduler     OutboxPublisher        OutboxClaimService/PG          Kafka           OutboxStateService/PG
   │ tick           │                        │                        │                     │
   │───────────────►│ libre = max-concurrency − en curso               │                     │
   │                │ claim(min(batch, libre))──►BEGIN                 │                     │
   │                │                        │ UPDATE … FROM (SELECT … FOR UPDATE SKIP LOCKED)
   │                │                        │ status=PROCESSING, claim_id=nuevo, attempts+1  │
   │                │◄── eventos (inmutables)│ COMMIT                  │                     │
   │◄───────────────│ (la ronda vuelve: solo encola en el executor)   │                     │
   │                │ [hilo outbox-publisher-N, SIN transacción]      │                     │
   │                │ publishSerialized(topic, partitionKey, eventId, payload)──►│            │
   │                │◄──────────── ack (acks=all) o error / timeout ─────────────│            │
   │                │ ack  → markPublished(eventId, claimId) ─────────────────────────────►│ BEGIN/UPDATE … WHERE
   │                │ error→ scheduleRetry(…, nextAttemptAt) | markFailed(…)  ───────────►│ claim_id=:claimId
   │                │                                                                       │ COMMIT
```

## Límites transaccionales

Cada evento pasa por tres pasos independientes:

1. **Reclamación** (`OutboxClaimService.claimAvailableEvents`, `@Transactional`). Una sola sentencia selecciona con `FOR UPDATE SKIP LOCKED` y persiste la reclamación antes del `COMMIT`. Nunca se libera un bloqueo sin haber guardado la reclamación.
2. **Publicación** en Kafka, en un hilo del executor y **sin transacción**. Ninguna conexión PostgreSQL queda abierta mientras se espera al broker. La prueba TC-09 lo verifica con `pg_stat_activity`.
3. **Resultado** (`OutboxStateService`, `@Transactional` en cada método): un `UPDATE` condicional.

Las llamadas entre beans pasan por el proxy de Spring (el publicador invoca a otros servicios), así que no hay problemas de auto-invocación. Ni la creación de invitaciones ni ningún otro caso de negocio esperan a Kafka: solo escriben en el outbox.

## Reclamación concurrente con `FOR UPDATE SKIP LOCKED`

```sql
WITH candidates AS (
    SELECT id, status AS previous_status
    FROM outbox_events
    WHERE ((status = 'PENDING'    AND next_attempt_at <= :now)
        OR (status = 'PROCESSING' AND locked_until    <= :now))   -- lease vencido
      AND attempts < :maxAttempts
    ORDER BY next_attempt_at, created_at, id
    LIMIT :limit
    FOR UPDATE SKIP LOCKED
)
UPDATE outbox_events e
SET status = 'PROCESSING', locked_by = :workerId, locked_until = :now + lease,
    claim_id = gen_random_uuid(), attempts = e.attempts + 1, updated_at = :now, version = e.version + 1
FROM candidates c WHERE e.id = c.id
RETURNING …;
```

- **Sin bloqueos globales:** `SKIP LOCKED` hace que otro worker salte las filas ya bloqueadas y tome las siguientes. Tras obtener el bloqueo, PostgreSQL reevalúa el `WHERE` en `READ COMMITTED`, de modo que una fila que otro worker acaba de reclamar y confirmar ya no cumple la condición.
- **Orden determinista:** `next_attempt_at, created_at, id`. Como `RETURNING` no garantiza orden, se reordena en Java.
- **Índices:** usa `idx_outbox_pending_events` e `idx_outbox_processing_lease`, que son parciales y ya existían. No hace falta ningún índice nuevo, porque las actualizaciones por resultado van por clave primaria.
- **Versionado:** todas las sentencias incrementan `version`, igual que haría `@Version`. Como no se cargan entidades, no queda ningún contexto de persistencia desactualizado.
- **Identificación del worker:** `workerId` = host o contenedor + PID + sufijo aleatorio. Es único por ejecución, sirve para diagnosticar y **no** sustituye a `claimId`.

## Leases, `claimId` y fencing tokens

- Cada reclamación genera un `claim_id` nuevo y un lease (`locked_until = now + lease-duration`).
- Las actualizaciones de resultado exigen `id = :eventId AND status = 'PROCESSING' AND claim_id = :claimId`. Si no actualizan ninguna fila, el resultado se considera **obsoleto**: se descarta, se cuenta en la métrica `sanigest.outbox.claim.stale` y se registra en el log, sin sobrescribir nada.
- **Por qué no basta `lockedBy`:** la misma instancia puede reclamar de nuevo un evento cuyo lease venció mientras un hilo anterior seguía esperando a Kafka. Ambos tendrían el mismo `lockedBy`, pero no el mismo `claimId`.
- `PUBLISHED` es terminal: no tiene `claim_id`, así que ningún resultado antiguo puede devolverlo a `PENDING`.
- **Restricciones** (`db/outbox-publisher.sql`):
  - `ck_outbox_events_claim`: `claim_id` existe si y solo si el estado es `PROCESSING`.
  - `ck_outbox_events_claimed_attempts`: un evento `PROCESSING` o `PUBLISHED` tiene `attempts > 0`.
  - Se mantiene `ck_outbox_events_lease`, que exige `locked_by` y `locked_until` en `PROCESSING`.
- **Dimensionado del lease:** la ronda reclama como máximo la capacidad libre del executor y cada evento empieza a publicarse de inmediato, sin esperar en cola. Por eso el lease solo necesita cubrir una publicación y la actualización de su resultado. Al arrancar se exige `lease-duration ≥ 2 × publish-timeout`. No hay renovación de leases.

### Transiciones

```
PENDING ──claim──► PROCESSING ──ack + claimId vigente──► PUBLISHED (terminal)
   ▲                  │ │
   │  scheduleRetry   │ └──error permanente / intentos agotados──► FAILED (cuarentena)
   └──────────────────┘
PROCESSING (lease vencido, attempts < max) ──claim──► PROCESSING (claim_id nuevo)
PROCESSING (lease vencido, attempts ≥ max) ──────────► FAILED ("LEASE_EXPIRED_MAX_ATTEMPTS")
```

## Intentos

- `attempts` cuenta las **reclamaciones**: se incrementa al reclamar y no cambia al confirmar ni al reprogramar. Un mismo intento nunca cuenta dos veces.
- Una reclamación abandonada (el proceso cae antes de llamar a Kafka o antes de registrar el resultado) cuenta como intento.
- `max-attempts` se aplica también a los leases vencidos. En la misma transacción de reclamación, los eventos vencidos con `attempts ≥ max-attempts` pasan a `FAILED`, ya sean `PROCESSING` con lease vencido (`LEASE_EXPIRED_MAX_ATTEMPTS`) o `PENDING` si se redujo la configuración (`MAX_ATTEMPTS_EXCEEDED`). Así ninguno queda en `PROCESSING` para siempre.
- **Compatibilidad:** al arrancar, `db/outbox-publisher.sql` devuelve a `PENDING`, sin consumir intentos, cualquier fila `PROCESSING` sin `claim_id` procedente de una versión anterior. No se descarta ningún evento.

## Política de reintentos (`OutboxRetryPolicy`)

**Espera base:** `min(maxBackoff, initialBackoff · 2^(attempts−1))`. El cálculo está protegido contra desbordamiento numérico.

**Jitter:** se aplica *equal jitter*, de modo que la espera final es uniforme en `[base/2, base]`. Siempre es positiva y nunca supera `max-backoff`. Con los valores por defecto (5 s y 30 min), la base es:

| Intento | Base |
|---|---|
| 1 | 5 s |
| 2 | 10 s |
| 3 | 20 s |
| 4 | 40 s |
| 5 | 80 s |
| 6 | 160 s |
| 10 o más | 30 min (tope) |

**Clasificación de errores:**

| Clase | Ejemplos | Decisión |
|---|---|---|
| `RETRYABLE` | `PUBLISH_TIMEOUT` (timeout externo, ambiguo), `RetriableException` de Kafka (sin metadatos, `delivery.timeout`, red), errores inesperados | Reintento con backoff exponencial. |
| `OPERATIONAL` | Errores de autenticación o autorización de Kafka, otras `KafkaException` no transitorias | Se registra en el log con nivel ERROR (limitado en frecuencia) y se reintenta con la espera máxima, siempre dentro de `max-attempts`. |
| `PERMANENT` | `InvalidTopicException`, `RecordTooLargeException`, `SerializationException`, payload que no es un objeto JSON | `FAILED` inmediato. |

`last_error` solo guarda códigos saneados, como `KAFKA_RETRIABLE:TimeoutException` o `MAX_ATTEMPTS_EXCEEDED last=PUBLISH_TIMEOUT`. Nunca guarda mensajes de excepción, payloads, correos ni tokens; cualquier otro texto se sustituye por `UNKNOWN`.

## Confirmación de Kafka y configuración del productor

- **Publicación sin reserializar:** el publicador usa `MessagingService.publishSerialized(topic, partitionKey, eventId, json)`. El JSON almacenado se envía tal cual: no se serializa de nuevo, no se escapa como cadena, no se descifra nada y no se genera ningún `eventId` nuevo.
- **Confirmación real:** el `CompletionStage` se completa en el callback de Kafka, es decir, después de la respuesta del broker. Se espera con `publish-timeout`, y solo entonces se marca `PUBLISHED`.
- **Productor** (`company.kafka.producer.*`, con valores fijos que no se pueden sobrescribir):

  | Propiedad | Valor |
  |---|---|
  | `acks` | `all` |
  | `enable.idempotence` | `true` |
  | `retries` | por defecto, acotado por `delivery.timeout.ms` |
  | `max.in.flight.requests.per.connection` | ≤ 5 |
  | `request.timeout.ms` | 5 s |
  | `delivery.timeout.ms` | 10 s |
  | `max.block.ms` | 3 s |
  | `retry.backoff.ms` | 200 ms |
  | `linger.ms` | 5 |

  Al arrancar se exige que `publish-timeout` (15 s) sea mayor que `max.block + delivery.timeout` (13 s). Así, normalmente es Kafka quien resuelve el envío con un error concreto y el timeout externo queda como último recurso.
- **Timeout ambiguo:** un timeout externo **no** implica que Kafka no recibiera el registro. Se programa un reintento con el mismo `eventId`, lo que puede generar un duplicado. Si la confirmación llega tarde, se ignora: el estado ya no depende de ella y el `claimId` protege frente a reclamaciones nuevas.
- **Idempotencia del productor:** evita los duplicados que provocan los reintentos internos del cliente dentro de una misma sesión del productor. **No** evita los duplicados por reinicios del publicador ni por fallos entre el `ack` de Kafka y el `UPDATE` en PostgreSQL. Eso le corresponde al consumidor.
- **Durabilidad:** `acks=all` solo ofrece durabilidad real si el broker tiene replicación (`replication.factor ≥ 3`) y `min.insync.replicas ≥ 2`. El entorno local tiene un único nodo con `min.insync.replicas=1`, así que solo sirve para desarrollo.
- **Un solo productor:** hay un único productor por proceso, reutilizado por todos los hilos (`KafkaProducer` es thread-safe). Se crea de forma perezosa en la primera ronda, de modo que un Kafka inaccesible, incluso sin DNS, no impide arrancar el servicio ni crear invitaciones. Si su creación falla, la ronda no reclama nada y por tanto no consume intentos.

## Semántica at-least-once y ventanas de duplicación

El outbox **no** ofrece exactly-once entre PostgreSQL, Kafka y los consumidores. Hay duplicados posibles en estos escenarios:

- **A. Caída antes de publicar:** el lease vence y otra ronda publica el evento. No hay duplicado.
- **B. Caída después del `ack` y antes de `markPublished`:** el lease vence y el evento se publica de nuevo con el mismo `eventId`. La prueba Kafka TC-04 lo verifica: dos copias idénticas.
- **C. Respuesta tardía:** el worker A pierde su lease y el worker B reclama el evento con otro `claimId`. Cualquier resultado de A se rechaza (TC-05). Las publicaciones de A y B pueden ser ambas efectivas.
- **D. Intentos agotados:** el evento pasa a `FAILED` de forma segura.
- **Timeout externo seguido de una confirmación tardía de Kafka:** reintento y posible duplicado.

El evento conserva su `eventId` en el payload y en la cabecera Kafka `event-id`. El futuro Notification Service **debe** deduplicar por `eventId` (Inbox Pattern o equivalente) y procesar de forma idempotente.

## Orden de los eventos

- La clave Kafka es `partitionKey = invitationId`. Nunca se usan el correo ni el token. Una misma clave va siempre a la misma partición.
- **Lo que no garantiza la clave:** no garantiza el orden original cuando varios eventos de la misma invitación están pendientes a la vez, porque pueden publicarse concurrentemente o reintentarse en workers distintos. Hoy solo existe `CompanyInvitationCreated`, así que no se implementan secuencias por agregado.
- **Eventos futuros** (reenvío, revocación, aceptación): no deben depender del orden de llegada. Cada evento debe llevar metadatos que el consumidor pueda comparar, como `occurredAt` o una versión del agregado, y el consumidor debe descartar los obsoletos. Por ejemplo, ignorar un "created" posterior a un "revoked". Si se necesitara orden estricto, una opción es publicar por agregado solo cuando no haya un evento anterior pendiente.

## Invitaciones que expiran antes de publicarse

El publicador es genérico: no lee ni modifica `company_invitations`, y nunca cambia una invitación a `ACCEPTED`, `REVOKED` ni `EXPIRED`. Si Kafka está caído más tiempo que el TTL de la invitación (48 h), el evento se publicará de todas formas con su `expiresAt` original. Por eso:

- Notification Service debe evitar enviar invitaciones con `expiresAt` vencido.
- La aceptación debe volver a validar en Company Service la vigencia y el estado de la invitación.
- `PUBLISHED` no prueba que el correo se haya enviado.

## Preservación del evento y protección del payload

- **Se envía sin cambios:** se envían `eventId`, `eventType`, `eventVersion`, `occurredAt`, `aggregateType`, `aggregateId`, `data` y `protectedToken` exactamente como se guardaron. Lo mismo vale para el nonce, el ciphertext y los metadatos autenticados (AAD). El evento no se reconstruye con datos actuales de la empresa o del usuario.
- **Lo que normaliza `jsonb`:** PostgreSQL normaliza los espacios y el orden de las claves. El contenido es el mismo objeto JSON (las pruebas comparan el árbol), y el AAD se calcula a partir de los valores, no de los bytes.
- **Sin acceso a las claves:** el publicador no depende de ningún proveedor de claves ni del servicio de cifrado. Una prueba lo verifica sobre los tipos de su constructor.
- **Lo que nunca se registra en logs:** payloads, tokens, hashes, claves ni correos. Solo se registran `eventId`, `eventType`, `aggregateType`, `attempts` y códigos de error.
- **Logs repetitivos:** durante una caída del broker, cada tipo de aviso se registra como mucho una vez por minuto, con el número de repeticiones omitidas (`OutboxLogThrottle`). Las métricas siguen contando todas las ocurrencias.

## Eventos `FAILED`

- **Se conservan:** quedan almacenados con `eventId`, tipo, agregado, `attempts`, `last_error` saneado y fechas. No se borran automáticamente ni se publican en un DLT.
- **Recuperación manual futura**, cuando exista una herramienta administrativa con auditoría:
  1. Corregir la causa.
  2. Devolver el evento a `PENDING` con `attempts = 0` y `next_attempt_at = now()`, mediante una operación auditada que conserve el `eventId`.
- **Retención:** el payload contiene el correo y el token cifrado. Hay que definir cuánto tiempo se conservan los eventos `FAILED` y `PUBLISHED`, y cuándo se redacta `protectedToken`.

## Observabilidad

Métricas de Micrometer. Se añadió `spring-boot-starter-actuator`; la exposición web se limita a `health` (`config-data/company-service.yml`). Solo `GET /actuator/health`, `/actuator/health/liveness` y `/actuator/health/readiness` son accesibles sin JWT, sin detalles ni componentes; la readiness incluye PostgreSQL pero no Kafka, porque el Outbox permite seguir aceptando operaciones con el broker caído.

| Métrica | Tipo | Etiquetas |
|---|---|---|
| `sanigest.outbox.claimed` | counter | ninguna |
| `sanigest.outbox.lease.expired` | counter: eventos reclamados de nuevo tras vencer su lease | ninguna |
| `sanigest.outbox.processing.stale` | counter: eventos `PROCESSING` vencidos sin intentos restantes, pasados a `FAILED` | ninguna |
| `sanigest.outbox.publish.success` | counter | ninguna |
| `sanigest.outbox.publish.retry` | counter | `reason` (código, sin detalle) |
| `sanigest.outbox.publish.failure` | counter | `reason` |
| `sanigest.outbox.claim.stale` | counter: resultados de reclamaciones obsoletas descartados | ninguna |
| `sanigest.outbox.publish.duration` | timer | `outcome` = success, failure o interrupted |

Nunca se usan `eventId`, el correo, `companyId` ni `invitationId` como etiquetas.

El tamaño de las colas no se calcula con consultas periódicas, para no cargar la base de datos. Para consultarlo bajo demanda o desde una herramienta de monitorización externa:

```sql
SELECT status, count(*) FROM outbox_events GROUP BY status;
SELECT now() - min(created_at) AS oldest_pending FROM outbox_events WHERE status = 'PENDING';
SELECT count(*) FROM outbox_events WHERE status = 'PROCESSING' AND locked_until < now();
```

## Apagado controlado

`OutboxPublisher` es un `SmartLifecycle`. Spring lo detiene antes de destruir los beans, y por tanto antes de cerrar el productor Kafka. Al detenerse:

1. Deja de reclamar eventos (`stopping`).
2. Llama a `executor.shutdown()` y espera hasta `shutdown-timeout` (5 s, menos que los 10 s de gracia de `docker stop`).
3. Si algún hilo sigue esperando, ejecuta `shutdownNow()`. Los hilos interrumpidos no marcan nada.
4. Se destruye el bean `MessagingService`, que cierra el productor con `close-timeout` (5 s). Nunca hay esperas indefinidas.

Las reclamaciones que no terminaron siguen en `PROCESSING` y se recuperan cuando vence su lease. Durante el apagado nunca se marca nada como `PUBLISHED` sin confirmación.

## Configuración

```yaml
company:
  outbox:
    publisher:
      enabled: ${OUTBOX_PUBLISHER_ENABLED:true}   # false: no hay scheduler y los eventos quedan en PENDING
      poll-interval: 2s                         # fixed delay; sin solapamiento en la instancia
      batch-size: 50                            # 1..500; nunca más que la capacidad libre
      max-concurrency: 5                        # 1..64 hilos dedicados
      lease-duration: 2m                        # ≥ 2 × publish-timeout
      publish-timeout: 15s                      # > kafka max-block + delivery-timeout
      max-attempts: 10                          # 1..100
      initial-backoff: 5s
      max-backoff: 30m                          # ≥ initial-backoff
      shutdown-timeout: 5s
  kafka:
    bootstrap-servers: ${KAFKA_BOOTSTRAP_SERVERS:localhost:9092}   # kafka:19092 en Docker Compose
    client-id: company-service
    close-timeout: 5s
    producer: { request-timeout: 5s, delivery-timeout: 10s, max-block: 3s, retry-backoff: 200ms, max-in-flight: 5 }
    properties: {}   # TLS/SASL en producción, con los secretos en variables de entorno
```

## Infraestructura y seguridad del topic

- **Topic:** `company.invitation.delivery.v1`, distinto del topic general de eventos porque transporta secretos cifrados. En desarrollo lo crea el servicio `kafka-init` de Docker Compose, de forma idempotente, con 3 particiones, réplica 1 y `retention.ms` de 7 días.
- **Desarrollo:** PLAINTEXT sin autenticación, en un solo nodo. El puerto se publica solo en `127.0.0.1`. **No es una configuración segura para producción.**
- **Producción:**
  - TLS en todos los listeners.
  - SASL (SCRAM u OAUTHBEARER) mediante `company.kafka.properties`, con las credenciales en secretos.
  - ACLs: solo Company Service puede escribir en el topic y solo Notification Service puede leerlo.
  - Desactivar `auto.create.topics.enable`.
  - Configurar `replication.factor ≥ 3` y `min.insync.replicas ≥ 2`.
  - Retención limitada, alineada con el TTL de las invitaciones.
  - Backups y mirroring cifrados y con acceso restringido.
  - Que las herramientas de observabilidad (Kafka UI, logs, trazas) no muestren los valores de los mensajes.
  - No exponer Kafka públicamente.

## Integración futura con Notification Service

1. Suscribirse a `company.invitation.delivery.v1` con un grupo propio y credenciales con permiso de solo lectura en ese topic.
2. Deduplicar por `eventId` (Inbox Pattern), porque la entrega es at-least-once.
3. Descartar los eventos con `expiresAt` vencido.
4. Obtener la clave con `protectedToken.keyId` y descifrar con `InvitationTokenCipher.decrypt` y `InvitationEncryptionContext.of(event)`. No registrar el token en logs.
5. Enviar el correo y no persistir el token en claro.

## Limitaciones y pendientes

- Falta el consumidor de Notification Service (hoy solo existe su infraestructura), la deduplicación del consumidor, la recuperación administrativa de eventos `FAILED` y la limpieza o retención de eventos.
- No hay renovación de leases. Si un `UPDATE` de resultado tarda más que el margen del lease, otro worker puede publicar el evento de nuevo (duplicado tolerado).
- El orden entre eventos de una misma invitación no está garantizado (ver "Orden de los eventos").
- Las métricas no se exportan todavía a ningún sistema (Prometheus u otro). Hay que configurar el registry y su exposición.
- Kafka de desarrollo: un nodo, PLAINTEXT y autocreación de topics activa. Si company-service publicara antes de que `kafka-init` cree el topic, Kafka lo autocrearía con la configuración por defecto.
- `db/outbox-publisher.sql` se ejecuta en cada arranque (`ALTER TABLE` con un bloqueo breve), igual que los scripts anteriores. Un sistema de migraciones lo evitaría.
