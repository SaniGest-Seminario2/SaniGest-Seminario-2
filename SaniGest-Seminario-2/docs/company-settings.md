# Configuración de empresa

Preferencias de operación de una empresa: general, fiscal, finanzas, inventario y documentos.
Pantalla: `/team/settings?section=general|fiscal|finance|inventory|documents` del frontend.

## Endpoints (gateway)

| Método | Ruta | Permiso | Respuesta |
|---|---|---|---|
| GET | `/companies/{companyId}/settings` | `COMPANY_READ` (cualquier miembro; la pantalla exige `COMPANY_SETTINGS_READ`) | 200 "Configuración obtenida" |
| PUT | `/companies/{companyId}/settings` | `COMPANY_SETTINGS_UPDATE` (OWNER, ADMIN) | 200 "Configuración actualizada" |

gRPC: `CompanyService.GetCompanySettings` / `UpdateCompanySettings` (`company.proto`). El gateway solo valida la forma
(tipos JSON, propiedades permitidas); las reglas de negocio las valida company-service.

## Cuerpo

```json
{
  "version": 0,
  "general":   { "language": "es-DO", "timezone": "America/Santo_Domingo", "fiscalYearStartMonth": 1, "quantityDecimals": 2 },
  "fiscal":    { "itbisRate": "18.00", "invoicingMode": "UNSET", "enabledReceiptTypes": ["B01", "B02"] },
  "finance":   { "defaultCreditTermDays": 30 },
  "inventory": { "lowStockAlert": true },
  "documents": { "invoiceDisplayName": "Mi Empresa", "invoiceFooter": "Gracias por su compra.",
                 "quotePrefix": "COT-", "receiptPrefix": "REC-", "showContact": true,
                 "emailInvoiceOnIssue": false }
}
```

La respuesta añade `companyId`, `updatedAt` (ISO-8601 UTC o `null`) y `updatedBy` (UUID interno o `null`).

| Campo | Regla |
|---|---|
| `language` | `es-DO` o `en-US`. Es el idioma de los correos de invitación y de la suscripción. No cambia la interfaz (la elige cada usuario en su perfil) ni las facturas y los recordatorios de cobro, que salen en español |
| `timezone` | Zona IANA válida |
| `fiscalYearStartMonth` | 1, 4, 7 o 10 (enero, abril, julio, octubre). Si no es enero, los reportes ofrecen el rango "Ejercicio fiscal" |
| `quantityDecimals` | 0–4 (defecto 2) |
| `itbisRate` | `18`, `16` o `0` (texto decimal) |
| `invoicingMode` | `UNSET` (por configurar), `ELECTRONIC` (e-NCF, ver [electronic-invoicing.md](electronic-invoicing.md)), `TRADITIONAL` |
| `enabledReceiptTypes` | `B01`, `B02`, `B14`, `B15`, sin repetir (se guardan ordenados). Los que se pueden emitir, también con su serie E; vacía = todos. La nota de crédito siempre está disponible |
| `defaultCreditTermDays` | Entero 1–365 |
| `lowStockAlert` | Muestra "Stock bajo" en el dashboard |
| `quotePrefix`, `receiptPrefix` | De 1 a 10 mayúsculas, números y guion. Numeran las cotizaciones y los cobros; cambiarlos no renumera lo anterior |
| `showContact` | Los documentos impresos llevan el correo de la empresa |
| `emailInvoiceOnIssue` | Ver [invoice-email.md](invoice-email.md) |

No son configuración: los saldos de partida se escriben en cada [cuenta de dinero](movement-api.md#cuentas-de-dinero), vender sin existencias
nunca se permite y el costo de lo vendido es por promedio ponderado ([report-api.md](report-api.md)).

Los errores de validación devuelven 400 "Error de validación" con `details` `"general.quantityDecimals: Debe estar entre 0 y 4; ..."`.

## Concurrencia y defaults

- Sin fila guardada, GET devuelve los valores por defecto con `version: 0` (el nombre en facturas es el de la empresa).
- PUT exige la `version` leída. Si otro usuario guardó antes: 409 "La configuración fue modificada por otro usuario;
  recárgala antes de guardar". Guardar valores idénticos no crea versión ni auditoría.
- Autorización (`requirePermissionLocked`) y escritura van en la misma transacción, con la fila bloqueada
  (`SELECT ... FOR UPDATE`). Cada cambio se audita como `COMPANY_SETTINGS_UPDATED` (solo `version=N`).
- Tabla `company_settings` (PK `company_id`, FK con `ON DELETE CASCADE`); restricciones en `db/company-settings.sql`.
