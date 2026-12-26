# Correo de recordatorio de cobro

Un usuario con `RECEIVABLES_MANAGE` lo envía desde la ficha de una cuenta por cobrar ("Enviar recordatorio"). Lleva esa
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

En Notification Service el consumidor usa el mismo grupo que los demás, con su propio nombre en el Inbox
(`notification-service:collection-reminder`).
