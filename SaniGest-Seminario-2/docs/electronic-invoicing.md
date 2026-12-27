# Facturación electrónica (e-CF)

Las empresas con modalidad electrónica emiten con e-NCF y cada factura se envía a la DGII a través de un proveedor. Hoy
solo existe un proveedor **simulado**: no se envía nada y las facturas dicen "Factura de prueba, sin validez fiscal".
Es una función fiscal: va en los dos planes ([subscriptions.md](subscriptions.md)).

## Cuándo una factura es electrónica

Hacen falta las dos cosas; si falta alguna, se emite con la serie B como siempre:

1. La empresa tiene `fiscal.invoicingMode = ELECTRONIC` ([company-settings.md](company-settings.md)).
2. El servicio tiene proveedor: `ECF_PROVIDER` (`billing.electronic.provider`).

| `ECF_PROVIDER` | |
|---|---|
| `none` | Defecto de `compose.yml`: sin facturación electrónica |
| `simulated` | Local (`compose.override.yml`) y dev (`compose.dev.yml`) |
| otro | El servicio no arranca |

| Comprobante | Tradicional | Electrónico |
|---|---|---|
| Crédito fiscal | `B01` + 8 dígitos | `E31` + 10 dígitos |
| Consumidor final | `B02` + 8 dígitos | `E32` + 10 dígitos |
| Regímenes especiales | `B14` + 8 dígitos | `E44` + 10 dígitos |
| Gubernamental | `B15` + 8 dígitos | `E45` + 10 dígitos |
| [Nota de crédito](credit-note-api.md) | `B04` + 8 dígitos | `E34` + 10 dígitos |

- Las series E exigen un rango autorizado cargado (400 en `receiptType` si falta, se agotó o venció).
- Desde RD$ 250,000 (total), el cliente debe tener RNC o cédula (400 en `customerId`). También en las tradicionales: sin él no
  pueden ir en el 607.

## Envío

Al emitir se guarda una fila en `electronic_invoices` en la misma transacción que la factura. `ElectronicInvoiceScheduler`
la envía en segundo plano, así que facturar no espera a la DGII ni falla si está caída.

| Estado | Significado | Qué sigue |
|---|---|---|
| `PENDING` | Sin enviar, o no hubo respuesta | Se reintenta sola: a los 15 s, doblando hasta 30 min |
| `IN_PROCESS` | Recibida, sin resultado | Se consulta cada 10 s |
| `ACCEPTED` | Válida | |
| `ACCEPTED_CONDITIONAL` | Válida, con una observación en `message` | |
| `REJECTED` | Sin validez fiscal, motivo en `message` | Corregir y reenviar |

- Cada intento reserva la fila 2 minutos: dos instancias no la envían a la vez, y si una muere otra la retoma.
- El correo de la factura (si la empresa lo tiene activo) sale cuando la DGII la acepta, no antes, con el
  QR, el código de seguridad y la fecha de firma ([invoice-email.md](invoice-email.md)).
- **Reenvío**: solo una rechazada (409 si no). Usa un e-NCF nuevo y los datos actuales del cliente; el anterior queda en
  `rejected_ncfs`. No vuelve a contar en las facturas del mes.
- **Suscripción vencida**: no se emiten facturas nuevas, pero las ya emitidas se siguen enviando, y una rechazada se puede
  corregir (`CUSTOMERS_UPDATE`) y reenviar (`INVOICES_RESEND`).

## API

| Método | Ruta | Permiso |
|---|---|---|
| `POST` | `/companies/{id}/invoices/{invoiceId}/electronic/resend` | `INVOICES_RESEND` (OWNER, ADMIN, BILLER) |
| `GET` | `/companies/{id}/fiscal-sequences` | `COMPANY_SETTINGS_READ` |
| `PUT` | `/companies/{id}/fiscal-sequences/{series}` | `COMPANY_SETTINGS_UPDATE` |
| `POST` | `/companies/{id}/fiscal-sequences/{series}/voids` | `COMPANY_SETTINGS_UPDATE` |
| `POST` | `/companies/{id}/fiscal-sequences/voids/{voidId}/resend` | `COMPANY_SETTINGS_UPDATE` |
| `PUT` | `/companies/{id}/fiscal-sequences/simulation` | `COMPANY_SETTINGS_UPDATE` |

- La ficha de la factura trae `electronic: { status, message, securityCode, qrUrl, signedAt, simulated } | null` y cada fila
  del listado, `electronicStatus | null`.
- Rangos: `{ sequences: [{ series, next, rangeEnd, expiresOn }], electronicAvailable, simulatedResult, voids }`.
- Cargar un rango: `{ from, to, expiresOn? }`, números sin la serie. `from` no puede repetir un número ya emitido, ni el
  rango incluir uno anulado.
- `simulation`: `{ result }`, solo con el proveedor simulado.

## Anular números sin usar

Para los que ya no se emitirán, por ejemplo porque el rango venció. `{ from, to, reason, dgiiType }`; **no se deshace**: esos números no se
emiten ni se vuelven a cargar.

- Solo del rango cargado y por uno de sus extremos: desde el próximo número o hasta el último. Así no quedan huecos.
- Si se va a cargar un rango nuevo, anular antes lo que sobró del anterior: después ya no se puede.
- Las series E se comunican a la DGII en segundo plano (`status` y `message`, con los mismos estados que una factura). Una
  rechazada se puede reenviar; sus números siguen sin poder usarse.
- Las series B tienen `status: null`: la empresa las reporta en el formato 608. `dgiiType`, el tipo de anulación de la DGII, es
  obligatorio en ellas y no se admite en las E. Valores y reporte: [tax-report-607-608.md](tax-report-607-608.md).

## Probar en local

1. **Empresa y equipo, Configuración, Fiscal**: modalidad de facturación electrónica.
2. **Comprobantes**: cargar un rango para E31, E32 y E34 (por ejemplo, 1 a 500).
3. En la misma pestaña, **Ambiente de pruebas de facturación electrónica** decide la respuesta para esa empresa: `ACCEPTED`, `ACCEPTED_CONDITIONAL`,
   `REJECTED`, `IN_PROCESS` (se queda así hasta elegir otra) o `UNAVAILABLE`.
4. Emitir una factura. Su ficha se actualiza sola con el resultado y el QR.

El QR apunta a `dgii-simulada.invalid`, una dirección que no existe a propósito.

## Conectar un proveedor real

Implementar `ElectronicInvoiceProvider` (`submit`, `status` y `voidRange`) y añadirlo a `ElectronicInvoicingConfig`. `submit` debe ser
idempotente por e-NCF: un envío se repite si se perdió la respuesta. Las credenciales van por variable de entorno.

## Facturas de proveedores

Ver [received-invoice-api.md](received-invoice-api.md).

## Pendientes

- Proveedor real, certificación ante la DGII y envío del XML al comprador.
