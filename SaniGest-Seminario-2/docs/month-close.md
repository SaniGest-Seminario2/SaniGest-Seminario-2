# Cierre de mes (Company, Billing y Purchasing Service)

La empresa cierra un mes y desde entonces nadie cambia lo que ya declaró. Pantalla: Reportes financieros → Cierre de mes
(`/reports/month-closing`).

## Reglas

- Los libros se cierran **hasta una fecha**. Cerrar un mes cierra también los anteriores; reabrirlo reabre los posteriores.
- Solo se cierra un mes ya terminado, en hora de Santo Domingo. Por eso lo que lleva la fecha de hoy nunca se bloquea.
- Reabrir exige un motivo (de 5 a 300 caracteres). Cada cierre y reapertura queda en el historial y en `audit_events`.
- Cierran OWNER, ADMIN y ACCOUNTANT (`MONTHS_CLOSE`). Reabren OWNER y ADMIN (`MONTHS_REOPEN`). Lo ve quien tiene
  `FINANCE_READ`. Con la suscripción vencida no se cierra ni se reabre.

## Qué se bloquea

Una fecha en un mes cerrado es 400 con `campo: El mes está cerrado: los libros están cerrados hasta el DD/MM/AAAA`.

| Operación | Fecha que cuenta |
|---|---|
| Emitir una factura (nueva o desde un borrador) | `issueDate` |
| Registrar una compra, un gasto o un activo (nuevo o desde un borrador) | `documentDate` |
| Registrar una recepción | `receptionDate` |
| Registrar un cobro o un pago a proveedor | `paymentDate` |
| Registrar un movimiento manual | `date` |
| Anular un movimiento manual | la del movimiento |
| Fijar el saldo de partida de una cuenta | la nueva y la que reemplaza |

No se bloquea:

- **Guardar un borrador**, con cualquier fecha: no cuenta hasta registrarlo.
- **Notas de crédito y cobros de caja**: llevan la fecha del día. En el estado de resultados la nota resta en su propia
  fecha, así que el mes de la factura no cambia ([report-api.md](report-api.md)).
- **Reenviar a la DGII** un comprobante rechazado: no cambia importes ni fecha.
- **Adjuntar un soporte** a un movimiento: no cambia importes.
- Los pagos que Purchasing publica y Billing convierte en movimientos: ya se validaron al registrarlos.
- Repetir una solicitud con una `idempotencyKey` ya usada: devuelve lo que se registró.

## Cómo llega a los servicios

`CheckPermissions` devuelve `closed_through` junto a los permisos, así que Billing y Purchasing no hacen otra llamada
(`ClosedMonths`, en `libraries/grpc-communication`). Como la autorización, no es atómico con la escritura: una operación que
ya pasó la comprobación cuando otro usuario cierra el mes se registra igual.

La tabla `month_closings` solo recibe filas nuevas; la última de cada empresa dice hasta qué día está cerrado.

## API

| Método | Ruta | Cuerpo | Permiso |
|---|---|---|---|
| GET | `/companies/{companyId}/month-closing` | | `FINANCE_READ` |
| POST | `/companies/{companyId}/month-closing/close` | `{ "month": "2026-11" }` | `MONTHS_CLOSE` |
| POST | `/companies/{companyId}/month-closing/reopen` | `{ "month": "2026-11", "reason": "Faltó una compra" }` | `MONTHS_REOPEN` |

Las tres responden el estado vigente:

```json
{
  "companyId": 10,
  "closedThrough": "2026-10-31",
  "lastClosableMonth": "2026-11",
  "events": [
    { "action": "REOPENED", "month": "2026-11", "reason": "Faltó una compra", "actorName": "Ana Pérez", "occurredAt": "2026-12-05T14:00:00Z" },
    { "action": "CLOSED", "month": "2026-11", "reason": null, "actorName": "Ana Pérez", "occurredAt": "2026-12-04T14:00:00Z" }
  ]
}
```

`closedThrough` es `null` si nada se ha cerrado. `events` trae los 24 más recientes; `actorName` es `null` si User Service no
responde. Cerrar un mes ya cerrado, o reabrir uno abierto, es 409. Las escrituras no se reintentan.

## Límites conocidos

- La factura de un proveedor que llega después de cerrar su mes no se puede registrar con su fecha: hay que reabrir el mes.
  Falta confirmar con un contador si debe declararse en el mes en que se recibe.
- Un producto vendido antes de su primera compra toma el costo de esa compra. Si la compra se registra después de cerrar, el
  costo de ventas del mes cerrado cambia.
- El dashboard y el módulo de ventas siguen restando la nota de crédito en la fecha de la factura.
