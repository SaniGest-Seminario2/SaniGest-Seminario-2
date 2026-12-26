# Correo de factura emitida

Cuando se emite una factura, el cliente puede recibir un correo con su resumen: número, NCF, fecha, condición de
pago y totales. Es opcional por empresa: **Configuración → Documentos → "Enviar factura por correo al emitir"**
(`documents.emailInvoiceOnIssue`). Viene desactivado.

## Cuándo se envía

Al emitir una factura (al crearla emitida o al emitir un borrador), y solo si se cumplen las cuatro condiciones:

1. La empresa activó la opción.
2. El cliente tiene correo en Customer Service.
3. El plan de la empresa es Pro o está en prueba. Con el Básico la opción se conserva, pero no envía nada.
4. La emisión se confirma. El correo se registra en el outbox en la misma transacción, así que una emisión
   revertida no envía nada.

Una factura electrónica envía el correo cuando la DGII la acepta. Si Company Service no responde al emitir, la
emisión falla (fail-closed) en lugar de omitir el correo sin avisar.

## Flujo

```
Billing (InvoiceFacade)
  ├─ CustomerLookupClient   → correo del cliente
  ├─ InvoiceSenderClient    → GetInvoiceSender (Company Service, COMPANY_READ): nombre, correo, pie, opción
  └─ InvoiceService (tx)    → factura + outbox_events (InvoiceMailOutbox)
        ↓ OutboxRelay
Kafka  billing.invoice-notifications.v1   (clave = invoiceId, 3 particiones, 7 días)
        ↓
Notification (InvoiceIssuedEventValidator → Inbox → InvoiceIssuedEventHandler)
  └─ Notification INVOICE_ISSUED / EMAIL, PENDING, sin vencimiento
        ↓ NotificationDeliveryWorker
  InvoiceIssuedEmailRenderer → plantilla invoice-issued v1 (es) → SMTP
```

## Contrato

`billing.invoice.issued` v1 (`libraries/billing-event-contract`, `InvoiceIssuedEvent`).

- El `eventId` se deriva de la factura, así que una factura produce como máximo un correo, aunque haya reintentos
  o reentregas.
- Es un snapshot tomado al emitir: el correo no cambia si después cambian el cliente o la empresa.
- Fechas en `yyyy-MM-dd`; importes como texto con dos decimales. El pie se envía en una sola línea.
- Opcionales: `ncf`, `dueDate`, `companyEmail`, `invoiceFooter`, `companyTaxId`, `addedTaxes` y `electronic`. Sin NCF, el correo dice "Sin comprobante
  fiscal"; sin pie, dice "Gracias por su preferencia.".
- `addedTaxes` es la suma de la propina legal y los otros impuestos, ya dentro de `total`. Solo viene si la factura los tiene.
- `electronic` (`securityCode`, `qrUrl`, `signedAt`, `simulated`) solo viene en una electrónica aceptada. La dirección
  del QR debe ser `https`. Los eventos anteriores a estos dos campos se siguen aceptando igual.

## Sello de la DGII

El correo de una electrónica muestra el e-NCF, el código de seguridad, la fecha de firma y el QR. El QR lo genera
Notification Service (`QrCode`) y viaja dentro del mensaje como imagen incluida (`cid:qr-dgii`,
`multipart/related`), así que se ve sin descargar nada de fuera; la versión de texto lleva la dirección. Con la DGII
simulada, el correo avisa "Factura de prueba, sin validez fiscal".

Lleva datos personales (nombre y correo del cliente): ningún log los registra.

## Configuración

| Variable | Servicio | Por defecto |
|---|---|---|
| `BILLING_INVOICE_NOTIFICATIONS_TOPIC` | billing, notification, kafka-init | `billing.invoice-notifications.v1` |

En Notification Service el consumidor usa el mismo grupo que el de invitaciones, con su propio nombre de
consumidor en el Inbox (`notification-service:invoice-issued`).
