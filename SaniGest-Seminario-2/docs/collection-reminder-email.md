# Correo de recordatorio de cobro

Sale de dos formas: a mano o [automático](#automáticos). A mano, un usuario con `RECEIVABLES_MANAGE` lo envía desde la ficha de una cuenta por cobrar ("Enviar recordatorio"). Lleva esa
cuenta y, si lo pide, las demás vencidas del cliente. El endpoint y sus reglas están en
[receivable-api.md](receivable-api.md#recordatorios-de-cobro).

## Flujo

```
Billing (CollectionReminderFacade)
  ├─ InvoiceSenderClient    → GetInvoiceSender (Company Service): nombre, correo, RNC y si el plan lo incluye
  ├─ CustomerLookupClient   → correo del cliente
  └─ CollectionReminderService (tx) → collection_reminders + outbox_events (CollectionReminderOutbox)
        ↓ OutboxRelay
Kafka  billing.collection-reminders.v1   (clave = invoiceId, 3 particiones, 7 días)
        ↓
Notification (CollectionReminderEventValidator → Inbox → CollectionReminderEventHandler)
  └─ Notification COLLECTION_REMINDER / EMAIL, PENDING, sin vencimiento
        ↓ NotificationDeliveryWorker
  CollectionReminderEmailRenderer → plantilla collection-reminder v1 (es) → SMTP
```

## Automáticos

La empresa elige los días en Cuentas por cobrar → "Recordatorios automáticos" (`reminder_settings`). `AutomaticReminderScheduler`
revisa cada 5 minutos y, a partir de las 8:00 a. m. (hora dominicana), `AutomaticReminders` procesa cada empresa una vez al día:

- Un solo correo por cliente, con las cuentas a las que les toca ese día. Si son más de 25, van las más antiguas.
- No incluye las pagadas, ni las que ya se recordaron ese día o después de la fecha en que les tocaba.
- Un cliente sin correo se omite. También la empresa cuyo plan no los incluye o que está en solo lectura.
- Si algo falla, el día queda pendiente y se reintenta sin repetir los correos ya enviados. Tras una caída larga se recuperan como
  máximo los últimos 3 días.

No hay usuario, así que no se usan las consultas normales: `ReminderDirectoryClient` llama a `CompanyAutomationService` y
`CustomerAutomationService`, que solo aceptan a Billing Service y no se exponen en el gateway
([service-to-service-auth.md](service-to-service-auth.md#operaciones-sin-usuario)). En `collection_reminders`, `sent_by` vacío
significa automático.

## Contrato

`billing.collection.reminder` v1 (`libraries/billing-event-contract`, `CollectionReminderEvent`).

- El `eventId` se deriva de la cuenta y el día: una cuenta produce como máximo un recordatorio al día.
- Es un snapshot de los saldos al enviarlo. Si el cliente paga antes de leerlo, el correo no cambia: por eso pide avisar si ya pagó.
- `documents` lleva entre 1 y 25 cuentas (`number`, `dueDate`, `balance`) y `total`, su suma.
- Opcionales: `companyEmail` y `companyTaxId`. Con correo, las respuestas del cliente llegan a la empresa.

Lleva datos personales (nombre y correo del cliente): ningún log los registra.

## Configuración

| Variable | Servicio | Por defecto |
|---|---|---|
| `BILLING_COLLECTION_REMINDERS_TOPIC` | billing, notification, kafka-init | `billing.collection-reminders.v1` |
| `COLLECTION_REMINDERS_ENABLED` | billing | `true` |
| `COLLECTION_REMINDERS_CHECK_INTERVAL` | billing | `5m` |
| `COLLECTION_REMINDERS_SEND_FROM` | billing | `08:00` (hora dominicana) |

En Notification Service el consumidor usa el mismo grupo que los demás, con su propio nombre en el Inbox
(`notification-service:collection-reminder`).
