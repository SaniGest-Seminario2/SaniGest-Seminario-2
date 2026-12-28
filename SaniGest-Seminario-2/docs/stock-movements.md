# Movimientos de stock por Kafka

Billing Service y Purchasing Service publican los movimientos de existencias que provocan sus documentos. Catalog
Service los aplica a `products.current_stock`. La comunicación es asíncrona y no depende de que Kafka esté disponible.
Emitir una factura sí exige que Catalog Service responda: valida los productos y [reserva las existencias](#reserva-de-existencias-al-emitir).

```
Billing (factura emitida) ──┐                                   ┌─> Catalog: processed_stock_movements (inbox)
                            ├─> outbox_events ─> Kafka ─────────┤          + products.current_stock
Purchasing (compra recibida)┘   (misma tx)     inventory.stock-   └─> rejected_stock_messages (cuarentena)
                                               movements.v1
```

## Qué produce un movimiento

| Origen | Condición | Sentido |
|---|---|---|
| Factura (`SALES_INVOICE`) | Pasa a `ISSUED` (al crearla o desde un borrador). Solo cuentan las líneas `PRODUCT` | `OUT` |
| Nota de crédito (`SALES_INVOICE`) | Se emite con `restock`. Solo cuentan las líneas `PRODUCT` | `IN` |
| Compra (`PURCHASE`) | Tipo `PURCHASE`, pasa a `REGISTERED` y tiene `receptionStatus = COMPLETE` | `IN` |
| Recepción de una compra (`PURCHASE`) | Se registra una entrega (`RCP-…`). Solo cuentan las cantidades recibidas | `IN` |
| Nota de crédito de un proveedor (`PURCHASE`) | Se registra con mercancía devuelta ([supplier-note-api.md](supplier-note-api.md)) | `OUT` |

No producen movimiento los borradores, los gastos, los activos, las facturas con solo servicios ni las compras con
recepción `PENDING`: esas suman existencias a medida que se registran sus
[recepciones](purchase-api.md#recepciones).

## Historial por producto

Cada movimiento aplicado se guarda en `stock_movements`, en la misma transacción que cambia el stock, con la
cantidad del documento y las existencias resultantes. También se guarda la existencia inicial del alta. Los productos
que ya tenían existencias al activarse el historial parten de un movimiento `OPENING` (`db/stock-history.sql`). Se consulta
con `GET /products/{productId}/stock-movements` ([product-api.md](product-api.md)).

Los [ajustes y conteos físicos](product-api.md#ajustes-y-conteo-físico) (`ADJUSTMENT`) los registra Catalog Service directamente, sin
Kafka.

## Reserva de existencias al emitir

`InvoiceFacade` (Billing) rechaza con `INVALID_ARGUMENT` la emisión de una factura si un producto que controla
inventario no tiene existencias suficientes. Suma todas las líneas del mismo producto y reporta el error en
`lines[i].quantity` con el mensaje `Existencias insuficientes: disponibles N`.

```
Billing: ReserveStock ──> transacción (factura + outbox) ──> Kafka ──> Catalog: descuenta y borra la reserva
              │                      └─ si falla: ReleaseStock
              └─ sin existencias: 400, no se emite nada
```

- `ReserveStock` bloquea los productos (`FOR UPDATE`, en orden de id) y aparta la cantidad en `stock_reservations`, todo o
  nada. Disponible = `current_stock` − reservas vigentes de otras facturas, así que dos emisiones simultáneas no pueden
  vender las mismas unidades. Exige `INVOICES_CREATE`.
- El id de la reserva es el `eventId` del movimiento de la factura. Al aplicarlo, Catalog descuenta el stock y borra la
  reserva en la misma transacción. Reservar no cambia `current_stock` ni la ficha del producto.
- Es idempotente. El id de una factura nueva se deriva de la empresa y su `Idempotency-Key`, así que los reintentos comparten
  reserva, y uno que llega después del movimiento no aparta nada.
- Si la factura no se guarda, Billing libera la reserva. Si tampoco puede (caída a mitad), caduca a las 24 h; hasta
  entonces esas unidades no se pueden vender, salvo reintentando con la misma clave.

- Los borradores no se limitan. Se comprueba de nuevo al emitirlos.
- Los servicios y los productos sin control de inventario no se limitan.
- Si Catalog devuelve un valor de stock que no es numérico, la factura no se guarda (fail-closed).

## Contrato

`libraries/inventory-event-contract`: `StockMovementEvent` (`inventory.stock.movement` v1).

- Clave de partición: `companyId`, para que los movimientos de cada empresa lleguen en orden.
- `eventId`: lo deriva el documento (`StockMovementEvent.eventIdFor`). Cada documento produce como máximo un
  movimiento. Las recepciones usan `StockMovementEvent.ofPart`: el `eventId` sale de la compra y de la recepción, y
  `source` sigue siendo la compra. Las notas de crédito hacen lo mismo con la factura, y las de
  proveedores, con la compra.
- Las líneas se agrupan por producto. Cada cantidad es positiva, con hasta 4 decimales, y el sentido lo da `direction`.
- El evento lleva solo identificadores y cantidades. No incluye precios, clientes ni proveedores.

## Productor: `libraries/outbox`

Es un Transactional Outbox reutilizable (auto-configuración de Spring Boot). Para usarlo, un servicio:

1. Agrega `classpath:db/sanigest-outbox.sql` a `spring.sql.init.schema-locations`.
2. Llama a `OutboxWriter.append(...)` dentro de la transacción de negocio. Fuera de una transacción, la llamada falla.
3. Configura `sanigest.outbox.kafka.bootstrap-servers`.

`OutboxRelay` reclama lotes con `FOR UPDATE SKIP LOCKED`, lease y `claim_id`. Publica el JSON almacenado y registra el
resultado condicionado al `claim_id`. Los reintentos usan backoff exponencial con jitter y, cuando un evento agota sus
intentos, pasa a `FAILED`. La entrega es at-least-once. Sin broker, los eventos esperan en `PENDING` y el servicio sigue
operando, porque Kafka no forma parte de readiness.

Company Service mantiene por ahora su propio outbox, con métricas y concurrencia más elaboradas. Migrarlo a la
librería es un paso aparte.

## Consumidor: Catalog Service

`StockMovementConsumer` usa `kafka-messaging` (`subscribeRecords`) con el grupo `sanigest-catalog-service-v1`.

- **Idempotencia**: en una sola transacción inserta el `eventId` en `processed_stock_movements` y actualiza el stock.
  Una reentrega no cambia nada.
- **Alcance**: solo mueve productos de la empresa del evento que controlan inventario. Los demás se omiten y quedan
  contados en `skipped_lines`.
- **Sobreventa**: si una salida supera las existencias, el stock queda en 0 (la tabla exige `current_stock >= 0`) y el
  caso se cuenta en `clamped_lines`. Una factura ya reservó sus existencias: solo podría ocurrirle si
  Kafka se retrasa más de lo que dura la reserva. Una devolución a un proveedor no las comprueba: ocurre si se devuelve
  mercancía que el sistema ya dio por vendida.
- **Concurrencia**: bloquea las filas en orden de id e incrementa `version`. Una edición simultánea desde la ficha del
  producto falla por concurrencia optimista y no sobrescribe el stock.
- **Mensajes inválidos** (JSON roto, tipo o versión desconocidos, `eventId` distinto de la cabecera): se guardan en
  `rejected_stock_messages` y el offset avanza. Ante un error transitorio, el consumidor lanza la excepción y el
  registro se reintenta.

## Configuración

| Variable | Servicio | Por defecto |
|---|---|---|
| `KAFKA_BOOTSTRAP_SERVERS` | billing, purchasing, catalog | `localhost:9092` |
| `INVENTORY_STOCK_MOVEMENTS_TOPIC` | billing, purchasing, catalog | `inventory.stock-movements.v1` |
| `OUTBOX_PUBLISHER_ENABLED` | billing, purchasing | `true` |
| `CATALOG_STOCK_RESERVATION_TTL` | catalog | `24h` |
| `CATALOG_KAFKA_ENABLED` / `CATALOG_KAFKA_GROUP_ID` | catalog | `true` / `sanigest-catalog-service-v1` |

En Docker Compose, `kafka-init` crea el topic con 3 particiones y 7 días de retención.

## Operación

```sql
-- Productor (billing / purchasing): eventos atascados o fallidos
SELECT id, event_type, status, attempts, last_error FROM outbox_events WHERE status <> 'PUBLISHED';
-- Catalog: movimientos aplicados con omisiones o sobreventa, y mensajes en cuarentena
SELECT * FROM processed_stock_movements WHERE skipped_lines > 0 OR clamped_lines > 0;
SELECT * FROM rejected_stock_messages;
-- Catalog: existencias apartadas por facturas cuyo movimiento aún no llegó
SELECT * FROM stock_reservations;
```

Para reintentar un evento `FAILED`, ejecuta
`UPDATE outbox_events SET status = 'PENDING', attempts = 0, next_attempt_at = now() WHERE id = ...`. El inbox de
Catalog evita que se aplique dos veces.
