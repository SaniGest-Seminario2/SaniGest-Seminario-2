# Configuración de empresa

Preferencias de operación de una empresa: general, fiscal, finanzas (saldos de apertura), inventario y documentos.
Pantalla: `/team/settings?section=general|fiscal|finance|inventory|documents` del frontend.

## Endpoints (gateway)

| Método | Ruta | Permiso | Respuesta |
|---|---|---|---|
| GET | `/companies/{companyId}/settings` | `COMPANY_SETTINGS_READ` (OWNER, ADMIN, ACCOUNTANT) | 200 "Configuración obtenida" |
| PUT | `/companies/{companyId}/settings` | `COMPANY_SETTINGS_UPDATE` (OWNER, ADMIN) | 200 "Configuración actualizada" |

gRPC: `CompanyService.GetCompanySettings` / `UpdateCompanySettings` (`company.proto`). El gateway solo valida la forma
(tipos JSON, propiedades permitidas); las reglas de negocio las valida company-service.

## Cuerpo

```json
{
  "version": 0,
  "general":   { "language": "es-DO", "timezone": "America/Santo_Domingo", "fiscalYearStartMonth": 1,
                 "dateFormat": "DD/MM/YYYY", "quantityDecimals": 2 },
  "fiscal":    { "itbisRate": "18.00", "invoicingMode": "UNSET", "enabledReceiptTypes": ["B01", "B02"] },
  "finance":   { "openingDate": null, "openingCash": "0.00", "openingPettyCash": "0.00", "openingBank": "0.00",
                 "openingCardsReceivable": "0.00", "defaultCreditTermDays": 30 },
  "inventory": { "mainWarehouseName": "Almacén general", "valuationMethod": "UNSET",
                 "lowStockAlert": true, "blockSalesWithoutStock": true },
  "documents": { "invoiceDisplayName": "Mi Empresa", "invoiceFooter": "Gracias por su compra.",
                 "quotePrefix": "COT-", "receiptPrefix": "REC-", "showLogo": true, "showContact": true }
}
```

La respuesta añade `companyId`, `updatedAt` (ISO-8601 UTC o `null`) y `updatedBy` (UUID interno o `null`).

| Campo | Regla |
|---|---|
| `language` | Solo `es-DO` por ahora |
| `timezone` | Zona IANA válida |
| `fiscalYearStartMonth` | 1, 4, 7 o 10 (enero, abril, julio, octubre) |
| `dateFormat` | `DD/MM/YYYY` (defecto) o `YYYY-MM-DD` |
| `quantityDecimals` | 0–4 (defecto 2) |
| `itbisRate` | Texto decimal 0–100, hasta 2 decimales |
| `invoicingMode` | `UNSET` (por configurar), `ELECTRONIC` (e-NCF, ver [electronic-invoicing.md](electronic-invoicing.md)), `TRADITIONAL` |
| `enabledReceiptTypes` | `B01`, `B02`, `B04`, `B14`, `B15`, sin repetir (se guardan ordenados) |
| Montos de `finance` | Texto decimal ≥ 0, hasta 2 decimales (`BigDecimal` escala 2) |
| `openingDate` | `AAAA-MM-DD` o `null` |
| `defaultCreditTermDays` | Entero 1–365 |
| `valuationMethod` | `UNSET`, `WEIGHTED_AVERAGE` (promedio ponderado), `FIFO` (PEPS) |
| Prefijos | Mayúsculas, números y guion |

Los errores de validación devuelven 400 "Error de validación" con `details` `"finance.openingCash: No puede ser negativo; ..."`.

## Concurrencia y defaults

- Sin fila guardada, GET devuelve los valores por defecto con `version: 0` (el nombre en facturas es el de la empresa).
- PUT exige la `version` leída. Si otro usuario guardó antes: 409 "La configuración fue modificada por otro usuario;
  recárguela antes de guardar". Guardar valores idénticos no crea versión ni auditoría.
- Autorización (`requirePermissionLocked`) y escritura van en la misma transacción, con la fila bloqueada
  (`SELECT ... FOR UPDATE`). Cada cambio se audita como `COMPANY_SETTINGS_UPDATED` (solo `version=N`).
- Tabla `company_settings` (PK `company_id`, FK con `ON DELETE CASCADE`); restricciones en `db/company-settings.sql`.
